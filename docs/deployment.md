# 部署与发布

最后核对：2026-12-30

本文件是部署、升级、备份与回滚的现行操作说明；主机地址、账号、密钥、内部 token 不写入仓库。Linux 生产环境使用 HTTPS Nginx → 外部 Tomcat → MySQL，AI 为独立 systemd 服务；本机启动支持 Linux/Windows（源码或发布包，见 §4）；Windows 不支持服务器安装。

> **先看最短路径**：本地用 `.\start.ps1`（Windows）或 `./start.sh`（Unix/macOS/Git Bash）一条命令启动；发布包内也带本机启动脚本（§4.4）；Linux 远程部署在本地填好 `deploy/deploy.env` 后运行 `./deploy/deploy.sh` 或 `.\deploy\deploy.ps1` 一条命令完成“构建 → 上传 → 备份 → 迁移 → 安装 → 健康检查/失败回滚”。脚本参数速查见 [deploy/README.md](../deploy/README.md)，SQL 与迁移见 [database/README.md](../database/README.md)。

## 1. 运行组成与端口

```text
浏览器
  → Nginx（HTTPS 终止、反向代理、可选自有本地静态目录）                   :80 / :443
  → Tomcat 10.1（线上外部 Tomcat，ROOT 上下文；本地为嵌入式 Tomcat）    :8080（仅 127.0.0.1）
  → Java 应用（WAR；jakarta.servlet / JSP / JDBC HikariCP）
  → MySQL 8.0.16+（应用账号仅 DML；迁移账号独立）                        :3306（不对外）
浏览器
  → Tomcat AgentServlet
  → qingxiu-ai（Node/Pi 1.8.0，只监听回环）                              :8787（本地可用 8877）
  → DeepSeek API（文本模型；不直连 MySQL）
```

| 组件 | 本地开发 | 生产（Linux） | 说明 |
| --- | --- | --- | --- |
| Java 应用 | `start.ps1` / `start.sh` 启动嵌入式 Tomcat，默认 `http://localhost:8080/` | 外部 Tomcat 10.1 + WAR（`/opt/tomcat/webapps/ROOT.war`），systemd 服务 `qingxiu` | 同一套业务代码；嵌入式 Tomcat 仅监听 `127.0.0.1` |
| AI 服务 | `ai-service/start.ps1` / `ai-service/start.sh`，`127.0.0.1:8787`；若 8787 被系统保留可改 `8877` | systemd 服务 `qingxiu-ai`，`127.0.0.1:8787` | Java 通过 `PI_SERVICE_URL` 访问；Node 不持有数据库凭据 |
| MySQL | 本机 3306；可不配置（curated DEMO 模式） | 本机 3306，不向公网开放 | 未配置 `DB_URL` 为 DEMO；已配置但连接失败时明确报 503，不静默切内存 |
| Nginx | 不需要 | 80/443 终止 TLS、反代、可选静态目录 `/var/www/qingxiu-assets` | SSE 需 `proxy_buffering off` |
| 静态资源 | 随 WAR 发布，由 Tomcat 直接提供 `assets/`（本地文件） | 同样随 WAR 发布，默认由 Tomcat 提供；可选自有 Nginx 本地静态目录或 HTTPS 图床 | 默认本地；设置 `ASSET_CDN_ORIGIN` 后浏览器显示图可走 `imagebed-map.json` + Nginx `sub_filter`，画布/识别仍用同源副本 |

发布包本机启动使用包内 WAR 与 `runtime/lib` 内嵌 Tomcat，不需要外部 Tomcat；Windows 仅支持这种本机启动，不提供 Windows 服务器安装器。详见 §4.4。

本地状态文件、日志、验证脚本都在 `.runtime/`（已 Git 忽略）：`app.json`、`ai.pid`、`app.out.log`、`app.err.log`、`ai.out.log`、`ai.err.log`、发布包等。

> **资源约定**：默认直接使用仓库内 `src/main/webapp/assets/` 的本地图片（已随 WAR 打包）。需要自有图床时设置 `ASSET_CDN_ORIGIN=https://你的图床域名`，浏览器 JS 使用 `assets/data/imagebed-map.json`，Nginx 可用 `sub_filter` 重写 HTML 图片路径；CSP 只放行该 HTTPS origin，画布/识别仍读取同源副本。部署脚本默认 `QINGXIU_SYNC_ASSETS_CMD` 为空；只有部署者自己维护本地静态目录时才需要设置。`bootstrap.py` 仅在 `.tools/lib` 缺失时下载构建依赖（Maven 依赖 jar），与图片/运行时资源无关；启用 AI 时才访问 DeepSeek API。

## 2. 前置条件与版本要求

| 依赖 | 要求 | 用途 / 备注 |
| --- | --- | --- |
| JDK | **17+**（含 `javac`、`jar`） | Java 17 语言基线；`scripts/bootstrap.py` 用 `javac --release 17` 编译 |
| Python | **3.8+**（标准库） | `scripts/bootstrap.py` 与部署打包辅助；无需 pip 第三方包 |
| Node.js / npm | **>= 22.19.0**（`ai-service/package.json` engines） | 仅 AI 服务需要；依赖用 `cd ai-service && npm ci` 锁定安装（Pi 1.8.0） |
| MySQL | **8.0.16+**，推荐 8.4 LTS | 客户端 `mysql`、`mysqldump` 用于迁移/备份；服务端见 [database/README.md](../database/README.md) |
| Tomcat | **10.1.x**（外部部署） | 线上与本地共用同一 WAR 构建；本地嵌入式 Tomcat 由 `.tools/lib` 提供 |
| Maven | 可选 | 只用于 `mvn clean package` 标准 WAR 构建；`start.*` 与 `deploy.*` 不依赖 Maven |
| Bash / PowerShell | bash 3.2+ / PowerShell 5.1+ | 部署、迁移、本地脚本 |
| 其他 | `curl`、`tar`、`ssh`/`scp`（远程部署客户端）、systemd（服务器） | 运行脚本时会校验 |
| 发布包本机启动 | Linux 或 Windows 10/11/Server 2016+、JDK 17+、PowerShell 5.1+/bash | 解压后运行 `start.sh` / `start.ps1`；使用包内 WAR 与嵌入式 Tomcat；AI 可选 Node 22.19+ |

- 依赖下载：`python -S scripts/bootstrap.py` 会把 `pom.xml` 中锁定版本的依赖下载到 `.tools/lib/`（已存在则复用，无网络也可编译）；版本唯一来源是 [pom.xml](../pom.xml)。
- 标准 WAR 构建（可选）：`mvn clean package` 输出 `target/qingxiu.war`，按 `pom.xml` 的 `packagingExcludes` 排除 Tomcat 嵌入式依赖；`deploy` 脚本构建的 WAR 与当前线上 bootstrap 结构一致（`src/main/webapp` + `WEB-INF/classes` + `.tools/lib/*.jar` 到 `WEB-INF/lib`）。
## 3. 配置与环境变量

配置优先级：**环境变量 > `config/local.properties`**（Java `AppConfig`）；`config/local.properties` 被 Git 忽略，模板为 [config/application.example.properties](../config/application.example.properties) 和 [config/local.properties.example](../config/local.properties.example)。Linux 服务器不使用 `local.properties`，而是通过 systemd `EnvironmentFile` 注入环境变量（模板见 [deploy/env/app.env.example](../deploy/env/app.env.example)、[deploy/env/ai.env.example](../deploy/env/ai.env.example)、[deploy/env/db-migrate.env.example](../deploy/env/db-migrate.env.example)）。

### 3.1 Java 应用（`app.env`）

| 变量 | 默认/示例 | 说明 |
| --- | --- | --- |
| `DB_URL` | 空 = DEMO 模式 | MySQL JDBC 连接串，如 `jdbc:mysql://127.0.0.1:3306/qingxiu_dna?connectionTimeZone=UTC&characterEncoding=UTF-8`；配置后连接失败返回 503，不静默切内存 |
| `DB_USER` / `DB_PASSWORD` | `qingxiu` / 空 | 应用账号只授予 `SELECT/INSERT/UPDATE/DELETE`；DDL 由迁移账号执行 |
| `PORT` | `8080` | 嵌入式 Tomcat 端口（外部 Tomcat 忽略，改 `server.xml`/systemd 环境） |
| `HTTP_MAX_THREADS` | `64` | 嵌入式 Tomcat 最大线程数（16–256） |
| `HTTP_MAX_CONNECTIONS` | `256` | 最大连接数（32–2048） |
| `HTTP_ACCEPT_COUNT` | `64` | 连接排队长度（8–512） |
| `API_MAX_CONCURRENT` | `48` | API 并发保护上限 |
| `AGENT_ENABLED` | `false` | 设为 `true` 才开放 `/api/agent/*`；还需 `AGENT_INTERNAL_TOKEN` 与 `PI_SERVICE_URL` 非空 |
| `AGENT_INTERNAL_TOKEN` | 空 | Java 与 `ai-service` 共用随机 64 位十六进制串（`openssl rand -hex 32`）；不进入浏览器/日志 |
| `PI_SERVICE_URL` | `http://127.0.0.1:8787` | Java 访问 Node 服务的地址，端口必须与 `AI_PORT`/`AGENT_PORT` 一致 |
| `AI_PORT` | `8787` | **本地启动脚本**读取的 AI 监听端口（`start.ps1`/`start.sh`/`ai-service/start.sh`）；与 `PI_SERVICE_URL` 配套修改 |
| `DEEPSEEK_API_KEY` | 空 | 仅后端读取；Java 侧只用于 `/api/health` 配置状态显示，模型调用只在 Node/Pi 服务侧。旧 `/api/ai/explain` 已下线（410） |
| `DEEPSEEK_BASE_URL` | `https://api.deepseek.com` | DeepSeek 兼容接口地址 |
| `DEEPSEEK_MODEL` | `deepseek-flash` | 当前默认模型 |
| `CHAT_ENCRYPTION_KEY` | 空 | 登录用户 AI 会话落库 AES-GCM 密钥：32 字节随机数 Base64（`openssl rand -base64 32`）；本地与生产都建议配置，游客不落库仍可用 |
| `AVATAR_DIR` | `avatars`；生产 `/opt/qingxiu/avatars` | 头像存储目录，必须位于 webroot 之外且对运行用户可写 |
| `TRUSTED_PROXIES` | `127.0.0.1/32,::1/128` | 逗号分隔的受控代理 IP/CIDR。只有 TCP 对端属于该列表时才读取 `X-Real-IP`/`X-Forwarded-For`；默认仅本机 Nginx。若 Nginx/负载均衡在另一台主机，填其内网地址；不要把公网地址直接放入或绕过代理暴露 Tomcat |

> 图片资源默认随 WAR 本地提供；`ASSET_CDN_ORIGIN` 是可选 HTTPS 图床开关，留空时完全使用同源本地资源。

### 3.2 AI 服务（`ai.env`）

| 变量 | 默认 | 说明 |
| --- | --- | --- |
| `DEEPSEEK_API_KEY` | 必填 | 仅 Node 进程可读；不写入日志 |
| `DEEPSEEK_BASE_URL` | `https://api.deepseek.com` | 可指向兼容服务 |
| `DEEPSEEK_MODEL` | `deepseek-flash` | 模型名 |
| `AGENT_INTERNAL_TOKEN` | 必填 | 必须与 Java `AGENT_INTERNAL_TOKEN` 完全一致（内部回环 HMAC） |
| `AGENT_PORT` | `8787` | Node 监听端口（仅回环）；Java 的 `PI_SERVICE_URL` 必须指向同一端口 |
| `AGENT_JAVA_URL` | `http://127.0.0.1:8080` | Node 访问 Java 内部工具接口的地址（`systemd` 模板 `ai.env` 中显式设置） |

- 本地 `ai-service/start.ps1` 与 `ai-service/start.sh` 会自动从 `config/local.properties` 读取 `DEEPSEEK_API_KEY`、`AGENT_INTERNAL_TOKEN`、`DEEPSEEK_MODEL`、`AI_PORT`、`PORT` 等并注入 Node（`AI_PORT` → `AGENT_PORT`），**不在命令行暴露密钥**。
- 若本机 8787 被系统保留（Windows 常见），把 `config/local.properties` 中 `AI_PORT=8877` 与 `PI_SERVICE_URL=http://127.0.0.1:8877` 成对修改，并重启 Java 与 AI。
- AI 未启用（`AGENT_ENABLED=false` 或缺 token/密钥/服务）时，前端显示 AI 不可用，普通看展、工坊编辑与保存不受影响；`ai-service` 不可用不应阻塞主站启动。

### 3.3 密钥与初始管理员

- 生成示例：`openssl rand -hex 32`（`AGENT_INTERNAL_TOKEN`）、`openssl rand -base64 32`（`CHAT_ENCRYPTION_KEY`）。
- 密钥只放在被忽略的 `config/local.properties`、服务器 `/etc/qingxiu/*.env`（建议 `chmod 600`、属主 root 或运行用户）或本地 `deploy/deploy.env`；不要写进 README、源码、文档、URL、日志、截图或提交记录。
- **没有默认管理员账号或默认密码**：第一个通过站点注册的账号会成为 `ADMIN`（`AuthService` 在同一事务内用 `GET_LOCK('qingxiu_first_admin')` 串行化“空库判断 + 插入”，并发注册只会产生一个管理员；`database/012_guest_interactions.sql`、`013_first_admin.sql` 会把既有安装中的首个账号提升一次）。部署后请在站点正常注册首位站长账号并妥善保管密码。
- 模板里的 `REPLACE_WITH_...` 只是占位符，必须替换。

## 4. 本地运行

### 4.1 Windows（PowerShell）

```powershell
# 首次：如需要 AI
cd ai-service; npm ci; cd ..
# 可选：复制配置（不配置也可用 curated DEMO 模式启动）
Copy-Item config\application.example.properties config\local.properties
# 编辑 config\local.properties（数据库 / DeepSeek / AGENT_* 等）

.\start.ps1                       # 编译 + 后台启动；就绪后自动尝试拉起 AI；打开浏览器
.\start.ps1 -NoBrowser            # 不打开浏览器
.\start.ps1 -Port 18080           # 换端口（Windows 可能有保留端口段）
.\start.ps1 -CompileOnly          # 只编译（不启动）
.\start.ps1 -SkipBuild            # 跳过编译，直接启动（start.sh 支持；start.ps1 始终会执行 bootstrap）
.\start.ps1 -Foreground           # 前台运行（Ctrl+C 停止）
.\status.ps1
.\stop.ps1
```

- 状态：`.runtime/app.json`（pid、instanceId、port、url）；日志：`.runtime/app.out.log` / `app.err.log`、`.runtime/ai.out.log` / `ai.err.log`；AI pid：`.runtime/ai.pid`。
- 重复启动会复用本项目已启动的实例（校验进程与 instanceId）；端口被其他程序占用时脚本会提示换端口。
- `start.ps1` 通过 PowerShell 启动 Java（`@.runtime/launch.args`）；AI 由 `ai-service/start.ps1` 拉起（检查 `AI_PORT` 健康后复用/启动）。
- 双击 `启动演示.cmd` / `关闭演示.cmd` 等价于 `start.ps1` / `stop.ps1`。

### 4.2 Unix / macOS / Git Bash

```bash
./start.sh                        # 编译 + 后台启动嵌入式 Tomcat（默认 8080），自动尝试拉起 AI
./start.sh --no-browser           # 不打开浏览器
./start.sh --port 18080           # 换端口（1024–65535）
./start.sh --heap-mb 512          # JVM 最大堆
./start.sh --compile-only         # 只编译
./start.sh --skip-build           # 使用已有 target/classes 直接启动
./start.sh --foreground           # 前台运行（Ctrl+C 停止）
./status.sh                       # 查看预览进度、/api/health 摘要、AI 健康状态
./stop.sh                         # 停止 ./start.sh 启动的实例；若是 unix 启动的 AI 一并停止
./ai-service/start.sh             # 单独启动/复用 AI 服务；--help 查看说明
```

- 依赖：`java`、`javac`、`python3`（或 `python`）；AI 另需 `node`、`npm` 与 `ai-service/node_modules`。
- 状态/日志同样位于 `.runtime/`；可通过环境变量 `QINGXIU_RUNTIME_DIR` 覆盖（测试或多实例隔离用）。
- **安全边界**：`stop.sh` 只停止 `start.sh` 记录且进程命令行与 `instanceId` 匹配的实例；对于 `start.ps1` 创建的 `.runtime/app.json`（无 `"launcher":"unix"`）或非 Unix 启动器写的 `ai.pid`，它会明确拒绝并保持原进程不动，避免跨启动器误杀。`status.sh` 纯只读。
- `start.sh` 在 Git Bash（Windows）也可用；Windows 日常仍建议用 `.ps1`。

### 4.3 本地 MySQL 配置（可选）

```bash
# 1) 初始化数据库（在仓库根目录；隔离/测试库请自定 DB 名）
MYSQL_PWD='<migrate-password>' ./database/migrate.sh \
  --database qingxiu_dna --host 127.0.0.1 --user qingxiu_migrate --create-database

# 2) config/local.properties（或环境变量）
# DB_URL=jdbc:mysql://127.0.0.1:3306/qingxiu_dna?connectionTimeZone=UTC&characterEncoding=UTF-8
# DB_USER=qingxiu
# DB_PASSWORD=<app-password>

# 3) 重启并验证
./stop.sh && ./start.sh --no-browser
curl -fsS http://127.0.0.1:8080/api/health
```

- 详细 SQL 顺序、账号授权、baseline、备份恢复见 [database/README.md](../database/README.md)。
- 本地不配置数据库时：`storage` 为 `DEMO`，公开页面读 curated JSON 的 50 枚素材，登录与作品不落库（浏览器本地）；这是**明确标注的演示存储**，不是 MySQL 保存成功。
- 本地 MySQL 已有数据时不要随便重跑 `001`/`002`；使用 `migrate` 的 `--dry-run` 先看计划。

### 4.4 发布包本机启动（Linux/Windows）

发布包（`qingxiu-loom-<version>-deploy.zip`）除了 Linux 服务器安装入口外，还带本机启动脚本。它使用包内 `app/qingxiu.war` 和 `runtime/lib` 的内嵌 Tomcat，不需要 Maven、Python、外部 Tomcat 或源码编译；**没有 Windows 服务器安装器**。

```bash
# Linux（JDK 17+，curl 或 wget）
unzip -q qingxiu-loom-<version>-deploy.zip -d qingxiu
cd qingxiu
bash start.sh
```

```powershell
# Windows（PowerShell 5.1+、JDK 17+）
Expand-Archive -LiteralPath .\qingxiu-loom-<version>-deploy.zip -DestinationPath .\qingxiu
cd .\qingxiu
powershell -NoProfile -ExecutionPolicy Bypass -File .\start.ps1
```

首次启动按 WAR 哈希解压到 `runtime/app`，绑定 `127.0.0.1:8080`；8080 被占用或被 Windows 保留时使用 `-Port 18080` / `--port 18080`。默认 DEMO；复制 `config/local.properties.example` 为 `config/local.properties` 后配置数据库/AI。AI 需要 Node 22.19+、`ai-service/node_modules`（`npm ci`）和 `AGENT_ENABLED=true`；否则只启动 Java。停止/状态分别用 `stop.*` / `status.*`。本机启动不注册 systemd/Windows 服务，和 Linux 服务器部署不要同时占用同一端口。

#### 4.4.1 最短本机复刻（MySQL）

`start.ps1` / `start.sh` 不创建数据库账号，也不自动执行迁移。数据库完整复刻按下面四步：

1. 安装并启动 MySQL 8.0.16+，确认 `mysql`、`mysqldump` 在 PATH 中。
2. 解压发布包，复制 `config/local.properties.example` 为 `config/local.properties`，填写 `DB_URL`；本机课程演示可以让 `DB_USER=root`、`DB_PASSWORD` 为 MySQL root 密码。
3. 执行 SQL 迁移：
   ```powershell
   $env:MYSQL_PWD='你的MySQL root密码'
   .\database\migrate.ps1 -CreateDatabase -Database qingxiu_dna -User root
   Remove-Item Env:MYSQL_PWD
   ```
   `migrate.ps1` 会执行 `database/NNN_*.sql` 并记录到 `schema_migrations`；`002_demo_seed.sql` 是手动演示种子。Linux 使用 `MYSQL_PWD='...' ./database/migrate.sh --create-database --database qingxiu_dna --user root`。
4. 运行 `.\start.ps1 -Port 18080`（Linux：`bash start.sh --port 18080`），健康检查应返回 `storage=MYSQL`。

正式环境不要长期让应用使用 root；用独立应用账号并仅授予业务库 DML，迁移账号单独保留 DDL 权限。数据库账号和迁移细节见 [database/README.md](../database/README.md)。

### 4.5 Docker Compose

从源码仓库根目录运行，使用 Docker（Linux 容器、BuildKit）与 Compose v2 或更高版本。首次构建需访问 Docker Hub 与 Maven Central，启用 AI 时还需访问 npm 依赖源。宿主机无需安装 Java、MySQL 或 Node.js。2026-12-30 已在本机验证：`./start-docker.sh` 与 `.\start-docker.ps1` 均可用一条命令启动 MySQL、迁移和 Web；追加 AI 后 `/api/health` 返回 `storage=MYSQL`、`agentEnabled=true`。

**一键启动（推荐）**。在仓库根目录执行：

```powershell
.\start-docker.ps1            # Windows（PowerShell 5.1+）；也可双击 启动Docker.cmd
```

```bash
./start-docker.sh             # Linux / macOS / Git Bash
```

脚本首次运行会自动生成被 Git 忽略的 `.env`（随机口令），等数据库迁移与健康检查通过后打印访问地址，并尝试打开浏览器。Windows 上 Docker 引擎未运行时脚本会尝试启动 Docker Desktop；生成 `.env` 不需要 Bash/OpenSSL。常用参数：`-Port 18080` / `--port 18080`、`-WithAI` / `--with-ai`（需先在 `.env` 填 `DEEPSEEK_API_KEY`）、`-NoBrowser` / `--no-browser`。停止用 `.\stop-docker.ps1` / `./stop-docker.sh`，会保留 MySQL 与头像数据卷。

手动等价命令（排障或脚本化时使用）：

```bash
bash deploy/docker/init-env.sh          # 仅首次运行，已有 .env 时拒绝覆盖
docker compose up -d --build --wait
docker compose ps -a
```

打开 <http://127.0.0.1:8080/>，通过 `/api/health` 确认 `storage` 为 `MYSQL`。端口冲突时修改 `.env` 中的 `WEB_PORT`（或使用一键脚本的 `-Port` / `--port`）后重新启动。只有 Web 端口映射到宿主机回环地址。**全新库的首位注册用户会成为管理员**，请先在本机完成注册。

- [compose.yaml](../compose.yaml) 启动 MySQL 8.4。空卷首次初始化时创建迁移账号和仅有业务库增删改查权限的应用账号。数据库就绪后，`migrate` 运行 [迁移器](../database/README.md)，跳过 `002_demo_seed.sql`。`migrate` 显示 `Exited (0)` 表示迁移成功，之后才启动 Tomcat。失败时检查 `docker compose logs db migrate web`。
- [Dockerfile](../Dockerfile) 用 Maven 构建 WAR 并解压到外部 Tomcat 的 ROOT 上下文。单独运行 Web 镜像且未配置 `DB_URL` 时为 DEMO 模式。Compose 不读取 `config/local.properties`。
- 保管好被 Git 忽略的 `.env`。同名 Shell 环境变量优先，避免意外覆盖。请勿分享完整的 `docker compose config` 或容器环境输出。已有卷不会随 `.env` 自动更新密码，丢失 `CHAT_ENCRYPTION_KEY` 会导致历史会话无法解密。

**可选 AI 服务**。先在 `.env` 填入 `DEEPSEEK_API_KEY`，再运行 `./start-docker.sh --with-ai`（Windows：`.\start-docker.ps1 -WithAI`）。手动等价命令与健康检查：

```bash
docker compose -f compose.yaml -f compose.ai.yaml up -d --build --wait
docker compose -f compose.yaml -f compose.ai.yaml exec web curl -fsS http://127.0.0.1:8787/health
```

[AI 配置](../compose.ai.yaml) 让 Node 与 Web 共享网络命名空间，两端通过回环地址调用，Node 不接收数据库凭据。健康检查只验证本地服务，未验证模型调用或额度。停用时用一键脚本的 `stop-docker`（自动带两个配置文件），或手动 `docker compose -f compose.yaml -f compose.ai.yaml down`。

**停止与升级**。用 `./stop-docker.sh` / `.\stop-docker.ps1`（或手动 `docker compose down`）停止，保留 MySQL 和头像命名卷。不要添加 `-v`，该选项会删除卷。升级前停止写入，备份数据库、头像和 `.env`，保留原项目目录名或固定 Compose 项目名。用新版本启动前可先检查迁移计划：

```bash
docker compose up -d --wait db
docker compose run --rm --no-deps migrate --dry-run
```

确认后再次执行 `docker compose up -d --build --wait`。若需回退，停止新版本，切回旧代码并重新构建。已执行的 SQL 不会随镜像回退，结构不兼容时按 [备份与回滚](#7-备份与回滚) 恢复对应备份。

## 5. Linux 生产部署

以下 Linux 部分以 Ubuntu/Debian 为例（其他发行版替换包管理器）。路径与 [deploy/systemd](../deploy/systemd)、[deploy/deploy.env.example](../deploy/deploy.env.example) 的默认值一致，改动时成对修改。

### 5.1 服务器准备与目录布局

```text
/opt/qingxiu/                应用主目录（属主 qingxiu）
  ├─ ai-service/             Node/Pi 服务（src/server.mjs、package.json、node_modules）
  ├─ avatars/                头像上传目录（webroot 外，750）
  └─ backups/                部署备份 pre-<UTC时间>/（含 MANIFEST 与数据库 dump）
/etc/qingxiu/                环境文件（属主 root，600）：app.env、ai.env、db-migrate.env（可选）
/opt/tomcat/                 外部 Tomcat 10.1（属主 qingxiu）
  └─ webapps/ROOT.war        由部署脚本原子替换
/var/www/qingxiu-assets/     可选：仅当你用自己的 Nginx 提供本地静态目录时使用（默认不需要）
```

准备步骤（一次性）：

1. 安装 JDK 17+、Python 3、MySQL 8.0.16+、Nginx、`curl`、`tar`、`gzip`、`openssh-server`；MySQL 只监听 `127.0.0.1` 或仅内网，防火墙只放行 `22/80/443`。
2. 安装 Node.js >= 22.19（或放置到 `/usr/bin/node`，与 `qingxiu-ai.service` 的 `ExecStart` 对应）；安装外部 Tomcat 10.1 到 `/opt/tomcat`。
3. 创建运行用户与目录：

   ```bash
   sudo useradd --system --home /opt/qingxiu --shell /usr/sbin/nologin qingxiu
   sudo mkdir -p /opt/qingxiu/ai-service /opt/qingxiu/backups /opt/qingxiu/avatars /etc/qingxiu /var/www/qingxiu-assets
   sudo chown -R qingxiu:qingxiu /opt/qingxiu /opt/tomcat
   sudo chmod 750 /opt/qingxiu/avatars
   ```

4. Tomcat 的 HTTP Connector 只绑定回环（`conf/server.xml` 中 `<Connector port="8080" ... address="127.0.0.1" />`）；确认 `8080`、`8787`、`3306` 不对外暴露。
5. 创建数据库账号与库（或让首次 `deploy` 自动建库）：应用账号只给 DML；迁移账号给 `qingxiu_dna.*` 的 DDL 权限（示例见 [database/README.md §1](../database/README.md#1-环境要求)）。
6. 安装 systemd 模板：[deploy/systemd/qingxiu.service](../deploy/systemd/qingxiu.service)、[deploy/systemd/qingxiu-ai.service](../deploy/systemd/qingxiu-ai.service) 复制到 `/etc/systemd/system/`，按实际路径/用户调整后 `systemctl daemon-reload`、`systemctl enable qingxiu qingxiu-ai`（首次可在环境文件就绪后再 `start`）。
7. 安装 Nginx 站点：[deploy/nginx/qingxiu.conf.example](../deploy/nginx/qingxiu.conf.example) 复制并按域名/证书调整；`nginx -t` 通过后 reload；HTTPS 证书可用 certbot/已有证书，注意续期提醒。
8. 静态资源默认随 WAR 发布并由 Tomcat 本地提供。若使用自有图床，设置 `ASSET_CDN_ORIGIN` 并用 `assets/data/imagebed-map.json` 生成 Nginx `sub_filter`；若用 Nginx 本地静态目录 `/var/www/qingxiu-assets`，另设幂等同步脚本 `QINGXIU_SYNC_ASSETS_CMD`。

### 5.2 环境文件、数据库账号与首次启动

```bash
# 1) 环境文件（模板在 deploy/env/）
sudo install -d -m 750 /etc/qingxiu
sudo cp deploy/env/app.env.example /etc/qingxiu/app.env
sudo cp deploy/env/ai.env.example /etc/qingxiu/ai.env
sudo chmod 600 /etc/qingxiu/app.env /etc/qingxiu/ai.env
sudo nano /etc/qingxiu/app.env   # 填 DB_URL/DB_USER/DB_PASSWORD/DEEPSEEK_API_KEY/AGENT_INTERNAL_TOKEN/CHAT_ENCRYPTION_KEY/AVATAR_DIR 等
sudo nano /etc/qingxiu/ai.env    # 填 DEEPSEEK_API_KEY/AGENT_INTERNAL_TOKEN/AGENT_PORT/AGENT_JAVA_URL；token 与 app.env 完全一致

# 2) 可选：迁移凭据只放服务器（避免写在客户端 deploy.env / 上传）
sudo cp deploy/env/db-migrate.env.example /etc/qingxiu/db-migrate.env
sudo chmod 600 /etc/qingxiu/db-migrate.env
sudo nano /etc/qingxiu/db-migrate.env

# 3) 首次安装 AI 依赖（或让 remote-install 在缺少 node_modules 时自动 npm ci）
cd /opt/qingxiu/ai-service && sudo -u qingxiu npm ci --omit=dev --no-audit --no-fund
```

- 两处 `AGENT_INTERNAL_TOKEN` 必须相同；`app.env` 的 `PI_SERVICE_URL` 端口与 `ai.env` 的 `AGENT_PORT` 必须一致；`app.env` 的 `DB_*` 为应用 DML 账号，`db-migrate.env`/`deploy.env` 的 `QINGXIU_DB_*` 为迁移管理员账号。
- `DEEPSEEK_API_KEY` 同时出现在 Java 侧（用于 `/api/health` 的 `deepseekConfigured`/旧接口）与 AI 侧（实际调用模型）；不配置则 AI 不可用，主站仍可运行。
- 环境文件权限建议 `600`（属主 root 或运行用户）；`remote-install` 会拒绝组/其他用户可写的 env 文件。

### 5.3 Nginx、HTTPS 与静态资源

- 反向代理到 `127.0.0.1:8080`；SSE（`/api/agent/runs/*/stream`）必须 `proxy_buffering off;` 并适当放宽 `proxy_read_timeout`；`client_max_body_size 6m` 与应用上传限制匹配。
- 静态资源默认由 Tomcat 从 WAR 本地提供。若启用自有图床，在 Nginx `server`/`location` 中用 `sub_filter_once off` 与映射规则把 HTML 中的 `/assets/images/...` 重写到 `ASSET_CDN_ORIGIN`；JS 通过 `imagebed-map.json` 解析显示图，画布/识别仍使用同源本地文件。
- **图床是显式选择**：`ASSET_CDN_ORIGIN` 必须是单个 HTTPS origin，CSP 的 `img-src`/`connect-src` 会放行它；`imagebed-map.json` 只允许映射到同一 origin。留空时不会读取图床映射，也不会请求外部图片。
- 图片审核、来源标注与展示口径不因部署方式改变：只能展示已核验/审核通过的本地素材；不要用外链图片绕过审核。
- 证书续期：设置提醒或自动续期（certbot timer）；`nginx -t` 通过后再 reload。
- 若使用自己的图床或本地静态目录，升级后确认映射/Host 已同步，并在浏览器网络面板检查图片实际来源与 404。

### 5.4 首次部署

推荐从本地/CI 用部署脚本完成（需服务器已按 5.1–5.3 准备好环境与 systemd；脚本不负责安装 Tomcat/MySQL/Nginx）：

```bash
# 本地：只填主机/用户/密钥；全新库保持 QINGXIU_DB_CREATE=1、QINGXIU_DB_BASELINE=0
cp deploy/deploy.env.example deploy/deploy.env
./deploy/deploy.sh --dry-run    # 预演
./deploy/deploy.sh              # 构建 + 上传 + 备份 + 建库/迁移 + 安装 + 健康检查
```

- 首次部署前建议在服务器先配置并启动一次 MySQL 和 systemd 服务；`remote-install` 在库不存在时会自动创建 `qingxiu_dna` 并执行 19 个受管迁移（含 50 枚素材）。
- 部署完成后验证：

  ```text
  curl -fsS http://127.0.0.1:8080/api/health        → storage=MYSQL，agentEnabled=true（若启用 AI）
  curl -fsS http://127.0.0.1:8787/health            → {"ok":true,...}
  https://<域名>/                                    → 200
  https://<域名>/catalog /patterns/<assetId> /assistant /studio /community /insights /account
  ```

  真实浏览器再检查首页、`/assistant` 的控制台、图片、AI 悬浮框与 `/api/agent/runs/{id}/stream` 的 `text/event-stream` 响应。
- 首次访问站点后注册的第一个账号自动成为管理员（站长）；请勿在公开环境留下测试账号/测试作品。
- 如服务器没有可用的本地构建环境，也可手工部署：上传 WAR 到 `/opt/tomcat/webapps/ROOT.war`、上传 `ai-service` 并 `npm ci`、在服务器执行 `database/migrate.sh`、写入环境文件、重启服务并同步静态资源（手工步骤与脚本所做的事一致；优先使用脚本以免遗漏备份/校验/回滚）。

### 5.5 升级与回滚

- 常规升级：本地改代码并验证 → `./deploy/deploy.sh`（或 `.\deploy\deploy.ps1`）。脚本会自动备份当前 WAR、`server.mjs` 与数据库到 `/opt/qingxiu/backups/pre-<UTC时间>/`，应用待执行迁移（如 `020_*.sql`），替换文件，重启并做健康检查；任何一步失败会自动回滚**文件**。
- 仅修改 `ai-service/src/server.mjs` 时仍走同一流程（或 `--skip-db`）；避免在未验证时同时重启 Java 与 AI 导致问题定位困难。
- 仅修改静态资源：重新构建发布 WAR（资源随 WAR 打包）；若另用了自己的本地静态目录，按 5.3 更新并执行你自己的同步命令，保持与 WAR 版本一致；Nginx 规则改动先 `nginx -t` 再 reload。
- 数据库迁移与代码发布分离记录：迁移只向前（不自动回滚）；发布失败时文件可自动回滚，数据库恢复需人工按备份执行。
- 回滚命令见 §7。

### 5.6 静态资源：默认本地文件，可选自有静态目录

- **默认（推荐，开源复刻）**：所有图片、样式、脚本都在仓库/`ROOT.war` 内，由 Tomcat 从本机提供；`QINGXIU_SYNC_ASSETS_CMD` 留空即可，部署脚本跳过同步，不请求任何外部图片服务。
- **可选（部署者自有本地目录）**：如果你希望 Nginx 直接提供本地 `/var/www/qingxiu-assets/`（例如为缓存/解包窗口兜底），启用 Nginx 模板中的 `/assets/` 块，并设置 `QINGXIU_SYNC_ASSETS_CMD` 为你自己的本地同步命令（把当前 `webapps/ROOT/assets` 复制/同步到该目录，幂等、失败返回非零）。`remote-install.sh` 会在 Java 健康检查通过后执行该命令，失败时自动回滚文件并重新同步旧版本；手动回滚脚本也会重新执行它。
- **资源自检**：部署后在浏览器网络面板确认图片请求来自你配置的图床或本机；`ASSET_CDN_ORIGIN` 留空时不应出现外部图片域名。
- **完全离线复刻提示**：若部署环境不能访问外网，除本地图片外请检查模板/清单中可能残留的原站引用（`layout.jsp` 的预连接、`site.webmanifest` 的图标 URL、CSP 白名单等），改为本地路径或移除；这些属于业务源码/模板清理，部署脚本不会自动改写页面内容。

## 6. SQL 初始化与迁移

完整说明、文件清单、账号授权、baseline 策略与故障恢复见 [database/README.md](../database/README.md)，这里只列部署相关的要点：

- 受管迁移（`migrate.sh`/`migrate.ps1` 自动按序执行并记入 `schema_migrations`）：`001`、`003`、`004`、`005`、`007`–`021`，共 19 个；`002_demo_seed.sql` 是手工、隔离的 SIMULATED 演示种子，**永不自动执行**，不要导入项目库/生产库。
- 全新库：`migrate --create-database` 或 `remote-install`（`QINGXIU_DB_CREATE=1` 默认）→ 27 张表（26 业务表 + `schema_migrations`）、50 枚素材及 DNA、1 来源/1 项目/2 地域。
- 已有库首次接入（无 `schema_migrations`）：先备份并确认结构状态，`--baseline --yes`（或 `QINGXIU_DB_BASELINE=1`；只到某文件时加 `--through`）登记而不执行 SQL；随后 `--dry-run` 应全部 `SKIP`。**不要对空库/结构未到位的库 baseline。**
- 校验和：SHA-256（去 CR 归一化），已登记文件被改动时默认拒绝继续；审阅后可用 `--allow-checksum-mismatch` 接受并更新记录。后续变更请新增编号文件（`020_*.sql` 起），不要改已投产迁移。
- 迁移脚本的 `--dry-run` 只读（不建库、不建表、不备份）；`--backup-dir` 会在应用待执行迁移前 `mysqldump`；密码只经 `MYSQL_PWD`、`--defaults-file` 或交互输入，不出现在命令行与日志。
- 2026-12-20 为打通全新部署对 `004`/`005`/`017` 做了最小兼容修复（不改变业务语义，对已有库无影响），细节与验证记录见 [database/README.md §7](../database/README.md#7-2026-12-20-兼容修复与验证记录)。

## 7. 备份与回滚

### 7.1 备份内容与布局

| 对象 | 位置 / 方式 | 说明 |
| --- | --- | --- |
| WAR | `pre-<ts>/ROOT.war` | 部署脚本自动备份；首次安装无旧 WAR 时仅记录 |
| AI 入口 | `pre-<ts>/server.mjs` | 同上 |
| 数据库 | `pre-<ts>/<db>-before-migrate-<ts>.sql.gz`（有 gzip 时） | `remote-install` 在迁移前自动 `mysqldump --single-transaction --quick --set-gtid-purged=OFF [--no-tablespaces]`；库不存在时 `MANIFEST` 记 `db_dump=none` |
| 清单 | `pre-<ts>/MANIFEST` | 时间、包名、路径、`skip_db`/`skip_ai`、`db_dump=` |
| 环境/Nginx/证书 | `/etc/qingxiu/`、`/etc/nginx/`、`/etc/letsencrypt/` | 不与代码一起自动备份；请单独备份并限制权限 |
| 静态资源 | WAR 内本地文件（默认）；可选的 `/var/www/qingxiu-assets`（你自有的本地目录） | 随 WAR 打包；若启用自有同步命令，保留上一版本或可由旧 WAR 重新同步 |

- 手动备份示例：

  ```bash
  mysqldump -h 127.0.0.1 -P 3306 -u qingxiu_migrate \
    --single-transaction --quick --set-gtid-purged=OFF --no-tablespaces \
    --default-character-set=utf8mb4 qingxiu_dna | gzip > /opt/qingxiu/backups/manual-$(date -u +%Y%m%d-%H%M%S).sql.gz
  cp -p /opt/tomcat/webapps/ROOT.war /opt/qingxiu/backups/ROOT-$(date -u +%Y%m%d-%H%M%S).war
  cp -p /opt/qingxiu/ai-service/src/server.mjs /opt/qingxiu/backups/server-$(date -u +%Y%m%d-%H%M%S).mjs
  ```

- 保留策略：`QINGXIU_BACKUP_KEEP`（默认 `0`=不自动清理）；开启后只清理带 `.qingxiu-backup` 标记的旧 `pre-*` 目录。备份含用户数据与（密文）AI 会话，按敏感数据保管并异地留存。
- 本地发布备份：`.runtime/deploy/releases/` 保留最近 `QINGXIU_LOCAL_KEEP`（默认 5）个包及 `.sha256`，便于本地回传旧包。

### 7.2 回滚步骤

1. **文件回滚（自动或手动）**：
   - 部署失败时 `remote-install.sh` 自动恢复备份中的 WAR / `server.mjs`、重启、校验健康并重新同步静态资源；数据库不自动回滚。
   - 手动回滚（在本地客户端）：

     ```bash
     ./deploy/deploy.sh --rollback pre-<UTC时间>            # 也接受绝对路径
     .\deploy\deploy.ps1 -Rollback pre-<UTC时间>
     # 服务器本机：
     sudo bash deploy/remote-rollback.sh --backup /opt/qingxiu/backups/pre-<UTC时间> --env <env文件>
     ```

     回滚会删除旧的解包 `ROOT` 目录（下次启动由 Tomcat 重新解包）、重启 Java/AI、等待健康并执行静态同步；**只恢复文件**。
2. **数据库恢复（人工、维护窗口）**：确认需要回滚数据时，先备份当前库，停 `qingxiu`/`qingxiu-ai`，用对应 dump 恢复（`gunzip -c dump | mysql ...` 或 `mysql ... < dump`），再启动服务并验证；恢复会覆盖 `schema_migrations`。具体命令与注意事项见 [database/README.md §6](../database/README.md#6-备份恢复与失败处理)。
3. **验证**：`/api/health`（`storage`、`agentEnabled`）、`/health`、首页、`/assistant`、关键素材页与静态资源；查看 `journalctl -u qingxiu -u qingxiu-ai`。若回滚后健康仍失败，保留现场并检查环境文件、权限与数据库状态。
4. **限制**：图像目录、数据库迁移与 AI 会话数据不做未经确认的破坏性回滚；Nginx 规则/证书与可选的本地静态目录需按 5.3/5.6 单独恢复（默认本地资源随 WAR 回滚即可）；AI 服务可单独回滚（`--skip-ai` 不触碰 AI，或在服务器只替换旧 `server.mjs` 后重启 `qingxiu-ai`）。

## 8. 健康检查与排障

### 8.1 检查清单

```bash
curl -fsS http://127.0.0.1:8080/api/health      # Java：storage=DEMO|MYSQL|MYSQL_UNAVAILABLE、agentEnabled、deepseekConfigured、instanceId
curl -fsS http://127.0.0.1:8787/health          # AI：{"ok":true,"configured":true,"pi":"1.8.0"}
curl -fsS http://127.0.0.1:8080/api/presence    # 在线人数（最近窗口浏览器 Session）
systemctl --no-pager --full status qingxiu qingxiu-ai
journalctl -u qingxiu -n 100 --no-pager
journalctl -u qingxiu-ai -n 100 --no-pager
```

发布包本机启动检查：

```powershell
.\status.ps1
Invoke-RestMethod http://127.0.0.1:8080/api/health
Get-Content .runtime\app.err.log -Tail 80
```

```bash
bash status.sh
curl -fsS http://127.0.0.1:8080/api/health
tail -n 80 .runtime/app.err.log
```

- `/api/health` 返回 200 但 `storage=MYSQL_UNAVAILABLE` 表示数据库配置存在但连接/建表失败，应用不会静默切内存；`remote-install` 会把它视为部署健康失败并回滚文件。
- AI 失败（`/health` 不通或 `agentEnabled=false`）不影响看展与工坊编辑；先确认 `ai.env` 的密钥/token/端口与 `PI_SERVICE_URL` 一致、`node_modules` 已安装、Node >= 22.19。

### 8.2 常见问题

| 现象 | 排查与处理 |
| --- | --- |
| 启动脚本报缺少依赖 | 仓库源码启动需 JDK 17+、Python 3；发布包本机启动只需 JDK 17+；AI 需要 Node >= 22.19 + `npm ci` |
| 端口 8080/8095 等无法绑定 | 换端口（`--port 18080` / `-Port 18080`）；Windows 可能有保留端口段，换一个空闲高位端口 |
| 本地 `start.ps1` 未拉起 AI | 检查 `config/local.properties` 的 `DEEPSEEK_API_KEY`、`AGENT_INTERNAL_TOKEN`、`AI_PORT`，以及 `.runtime/ai.err.log`；Node 版本过低也会失败 |
| 8787 被系统保留（Windows） | `AI_PORT=8877` 且 `PI_SERVICE_URL=http://127.0.0.1:8877`，重启 Java 与 AI；`ai-service/start.sh` 会复用 `AI_PORT` 上已有健康实例 |
| AI 报 401/403 或内部鉴权失败 | `AGENT_INTERNAL_TOKEN` 在 `app.env`/`ai.env` 不一致，或 `AGENT_ENABLED` 未开启；改后重启 Java 与 AI |
| `/api/health` 显示 `MYSQL_UNAVAILABLE` | 检查 `DB_URL/DB_USER/DB_PASSWORD`、MySQL 是否运行、库/表是否完成迁移、账号授权与网络回环 |
| 首次迁移报 `Table ... already exists` | 已有库未 baseline：先备份并按 [database/README.md §5](../database/README.md#5-已有数据库--生产库的-baseline-策略) 处理；不要对空库 baseline 或对已有库直接跑普通迁移 |
| `applied migration differs from the file on disk` | 已登记迁移被修改；恢复原文件，或审核后使用 `--allow-checksum-mismatch`；未来变更新增 `020_*.sql` |
| 迁移中途失败 | 该文件不会记入 `schema_migrations`。按备份恢复或人工补齐剩余 DDL；MySQL DDL 无事务，详见 [database/README.md §6.3](../database/README.md#63-迁移中途失败) |
| 502/503（Nginx 后） | Tomcat 未启动/启动失败：看 `journalctl -u qingxiu`、`/opt/tomcat/logs/`；确认 `server.xml` 端口与 Nginx upstream 一致（默认 `127.0.0.1:8080`） |
| 静态资源 404 / 样式丢失 | 确认 WAR 已解包、`/assets/...` 本地文件存在；若启用了自有 Nginx 静态目录，确认 `QINGXIU_SYNC_ASSETS_CMD` 成功且目录权限正确；不要残留指向外部域名的 `sub_filter`/`rewrite` |
| 图片请求到了错误域名 / 404 | 检查 `ASSET_CDN_ORIGIN`、`imagebed-map.json`、Nginx `sub_filter` 和静态文件同步；确认映射 URL 属于配置的 origin 且返回 200 |
| SSE 回答不是流式/超时 | Nginx 需 `proxy_buffering off;`、足够 `proxy_read_timeout`；检查浏览器网络面板与 `/api/agent/runs/{id}/stream` 响应类型 |
| 上传图片 413 | Nginx `client_max_body_size` 与浏览器压缩后大小匹配（模板 6m）；应用侧还有体积/类型校验（只收 JPEG/PNG/WebP） |
| 部署健康检查失败并自动回滚 | 按输出查看是 Java 健康、静态同步还是 AI 健康失败；查看 `journalctl`、`/etc/qingxiu/*.env` 与 `/api/health`；备份位于 `/opt/qingxiu/backups/pre-*` |
| `deploy.sh` 提示 `no DB migration credentials` | 在 `deploy.env` 填 `QINGXIU_DB_USER/PASSWORD`，或在服务器 `/etc/qingxiu/db-migrate.env` 配置，或加 `--skip-db` |
| SSH/上传失败 | 检查 `DEPLOY_HOST/USER/PORT/KEY`、`ssh -i <key> user@host true`、known_hosts 策略、`DEPLOY_REMOTE_STAGING` 可写；失败时暂存在服务器 staging 便于排查 |
| `npm ci` 失败或网络受限 | Linux 服务器：在服务器以 `qingxiu` 用户执行 `cd /opt/qingxiu/ai-service && npm ci --omit=dev`；本机：在发布包 `ai-service` 执行 `npm ci --omit=dev`；或提前准备 `node_modules` 并设 `QINGXIU_NPM_CI=0`（Linux） |
| 证书到期 / HTTPS 异常 | 续期证书后 `nginx -t` 并 reload；检查系统时间；线上证书到期前提前重签 |
| 磁盘/内存不足 | 清理旧备份与本地 `.runtime/deploy`（按保留策略）；AI systemd 模板限制 `MemoryMax=384M`，Java 堆按服务器调整 `JAVA_OPTS` |
| Unix `stop.sh` 拒绝停止 | 该实例不是 `./start.sh` 启动的（例如 Windows `start.ps1` 或设计代理预览）；用对应启动器的停止方式；`stop.sh` 只管理自己记录的进程 |

## 9. 安全注意事项

- **不把真实密钥、密码、token、私钥、生产主机/账号写进仓库、文档、脚本、命令行或日志**；`config/local.properties`、`deploy/deploy.env`、`deploy/env/*.env` 均已被忽略，提交前检查 `git status`。`deploy.env.example` 只含占位符。
- `AGENT_INTERNAL_TOKEN`、`DEEPSEEK_API_KEY`、`CHAT_ENCRYPTION_KEY`、数据库口令互相独立；不要复用。`CHAT_ENCRYPTION_KEY` 丢失会导致已落库的 AI 会话无法解密，请随密钥备份。
- 服务器环境文件 `chmod 600`；`remote-install` 拒绝组/其他用户可写的 env 文件；`/opt/qingxiu/backups` 含用户数据与 dump，权限限制为运行/管理员可读。
- 数据库应用账号只给 DML；迁移账号仅在需要 DDL 时使用，不放进 `app.env` 或 AI 服务。MySQL 不对公网开放。
- 8080（Tomcat）、8787（AI）、3306（MySQL）只监听回环/内网；公网只开 22/80/443；云安全组与主机防火墙同时配置。
- **图片默认为仓库内本地资源**；启用 `ASSET_CDN_ORIGIN` 时可使用自有 HTTPS 图床。运行时除图片图床外，外部网络调用仍主要是启用 AI 时的 DeepSeek API（以及可选的上游模型兼容服务）。
- Nginx 终止 HTTPS；确保 `Secure` Cookie 生效（应用在 HTTPS 下设置）并配置 HSTS/安全头（应用已发送基础安全头，按需在 Nginx 补充）。
- 不要依赖默认凭据：项目没有默认管理员密码，首位注册账号自动成为站长；部署后尽快完成初始注册与账号安全设置。公共演示环境应清理测试账号/测试数据。
- 部署前可校验发布包：`sha256sum -c .runtime/deploy/releases/<release>.tar.gz.sha256`（Windows `certutil -hashfile` 或 `Get-FileHash`），并核对包内 `SHA256SUMS`；SSH 使用密钥与 `BatchMode=yes`，避免脚本中交互输入密码。
- 旧版 Java 会话 Cookie 会在退出时失效，密码使用慢哈希；AI 输出按受控结构校验，不能作为 HTML 执行；上传目录位于 webroot 之外，文件名由服务端生成——部署时不要为了“方便”把 `AVATAR_DIR`/上传目录放进 webapp。

## 10. GitHub Release（手动触发）

仓库提供 [.github/workflows/release.yml](../.github/workflows/release.yml)，在 GitHub Actions 手动触发：

1. 先把 `pom.xml` 的 `<version>` 改为目标版本并推送到默认分支；工作流会校验输入版本与 `pom.xml` 一致。
2. Actions → **Release** → Run workflow，填写：
   - `version`：如 `1.0.15`（不要带 `v`）；
   - `release_notes`：Markdown 发布说明。网页表单是单行输入，多行说明请用本地文件：`gh workflow run release.yml -f version=1.0.15 -f release_notes="$(cat release-notes.md)"`；
   - `prerelease`：是否标记为预发布。
3. 工作流先校验 Compose 配置并构建 Docker `web` / `ai` 目标，再用 `deploy/deploy.sh --build-only` 构建部署包；随后在临时 MySQL 8.4 中执行全部受管迁移并导出数据库。发布附件固定为三个文件：
   - `qingxiu-loom-<version>-deploy.zip`（网站部署包）：构建后移除 `database/`、`deploy/env/db-migrate.env.example` 和 `SHA256SUMS` 中的数据库条目，README 替换为网站说明（含 `database.sql` 用法与 Docker 启动）；包内 `install.sh` 检测到没有 `database/` 会自动跳过数据库操作。包内还包含 `Dockerfile`、`compose.yaml`、`start-docker.*`、`stop-docker.*` 与 `deploy/docker/init-*.sh`；把 `qingxiu-loom-<version>-database.sql` 放到包根目录后，执行 `start-docker.ps1` / `start-docker.sh` 可一键启动 MySQL 并导入快照，再启动网站。
   - `qingxiu-loom-<version>-database.sql`（数据库快照）：全新部署用的完整数据库导出，含 `qingxiu_dna` 建库/USE 语句、表结构、初始数据与 `schema_migrations`；导入会覆盖同名表，不用于升级已有库。
   - `qingxiu-loom-<version>-database-migrations.zip`（数据库迁移包）：`database/` 下全部 20 个 SQL 文件（含 `002_demo_seed.sql`）、`migrate.sh`/`migrate.ps1`/`README.md`、`docs/database.md`、`deploy/env/db-migrate.env.example`，用于升级、baseline、演示种子与服务器迁移。

构建部署包前，工作流会用 oxipng 10.2.1 无损压缩 `src/main/webapp/assets` 下全部 PNG（`-r -q -o 4 --strip safe`，保持像素与尺寸不变，保留影响显示的元数据）。仓库现有 143 个 PNG 已按同一算法压缩：84.47 MB → 74.18 MB（减少 12.18%，其中网站资源 71.65 MB → 62.86 MB）；后续新增 PNG 在发布时自动补压。

三个文件的 SHA-256 自动追加到 Release 说明末尾。

全新部署直接把数据库快照导入 MySQL 8.0.16+：`mysql -u root -p < qingxiu-loom-<version>-database.sql`；或者把快照放到网站包根目录后用包内 `start-docker.ps1` / `start-docker.sh` 启动 MySQL 与网站。应用账号创建、已有库升级与演示种子说明在 `qingxiu-loom-<version>-database-migrations.zip` 内 `README.md` 与 `database/README.md`。网站部署包不包含 SQL 文件与数据库文档；数据库升级使用迁移包。

标签和 Release 由工作流创建；同名标签或 Release 已存在时直接失败。Release 说明只写入 Release，不提交回仓库。

## 11. 相关文件与维护

| 主题 | 位置 |
| --- | --- |
| 部署脚本用法与 FAQ | [deploy/README.md](../deploy/README.md) |
| 部署配置模板 | [deploy/deploy.env.example](../deploy/deploy.env.example) |
| 服务器环境模板 | [deploy/env/app.env.example](../deploy/env/app.env.example)、[deploy/env/ai.env.example](../deploy/env/ai.env.example)、[deploy/env/db-migrate.env.example](../deploy/env/db-migrate.env.example) |
| 发布包本机启动 | [deploy/local/start.sh](../deploy/local/start.sh)、[deploy/local/start.ps1](../deploy/local/start.ps1)、[config/local.properties.example](../config/local.properties.example) |
| systemd / Nginx 模板 | [deploy/systemd/qingxiu.service](../deploy/systemd/qingxiu.service)、[deploy/systemd/qingxiu-ai.service](../deploy/systemd/qingxiu-ai.service)、[deploy/nginx/qingxiu.conf.example](../deploy/nginx/qingxiu.conf.example) |
| SQL 与迁移 | [database/README.md](../database/README.md)、[database/migrate.sh](../database/migrate.sh)、[database/migrate.ps1](../database/migrate.ps1) |
| 应用配置示例 | [config/application.example.properties](../config/application.example.properties) |
| AI 运行时依赖 | [ai-service/package.json](../ai-service/package.json) |
| 本地启动脚本 | [start.sh](../start.sh)、[stop.sh](../stop.sh)、[status.sh](../status.sh)、[ai-service/start.sh](../ai-service/start.sh)；Windows 用根目录 `start.ps1`/`stop.ps1`/`status.ps1`；发布包使用包内 `runtime/lib` 与 `app/qingxiu.war` |
| 文档索引 | [docs/README.md](README.md) |
| GitHub Release 工作流 | [.github/workflows/release.yml](../.github/workflows/release.yml) |

维护约定：主机地址、账号、密钥、内部 token 不进入本文件；部署相关数字/路径与脚本默认值保持一致；新增部署脚本、模板或工作流时同步本文件与 [docs/README.md](README.md)。
