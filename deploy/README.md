# 部署脚本说明

这里只讲“怎么用脚本”。完整架构、环境变量、服务器安装（Tomcat/Nginx/HTTPS/systemd）、备份回滚与排障见 [部署与发布文档](../docs/deployment.md)；SQL 迁移细节见 [数据库与 SQL 迁移](../database/README.md)。

> 设计目标：**让复刻本站尽量简单**——本地一条命令启动，远程部署只填一份 `deploy.env` 再跑一条命令；其余有合理默认值，高级选项才需要改。

> **资源全部本地化**：图片、样式、脚本都在仓库里并随 WAR 发布，默认由 Tomcat 直接提供；复刻部署**不需要图床、CDN 或任何远程图片下载**，也不要配置任何外部图床/CDN。`deploy.env` 里的 `QINGXIU_SYNC_ASSETS_CMD` 默认为空，只有你自己维护本地静态目录时才需要设置。

## 1. 最短路径

### 1.1 本地运行（开发 / 演示）

```powershell
# Windows（仓库根目录）
.\start.ps1            # 编译 + 启动（默认 http://localhost:8080/），已启用 AI 时自动拉起 AI 服务
.\status.ps1
.\stop.ps1
```

```bash
# Unix / macOS / Git Bash（仓库根目录）
./start.sh             # 编译 + 启动；首次可能需要先按 README 配置 config/local.properties
./status.sh
./stop.sh
```

- 只需要 **JDK 17+ 与 Python 3** 就能启动（脚本用 `scripts/bootstrap.py` 下载锁定依赖并编译，不需要 Maven）；AI 服务另需 **Node >= 22.19** 与 `cd ai-service && npm ci`。
- 不配置 `DB_URL` 也能运行：默认是 curated DEMO 模式（公开页面读静态 JSON，登录作品存浏览器本地）。完整功能请复制 `config/application.example.properties` 为 `config/local.properties` 并填写数据库与 AI 配置。
- 更细的配置项与初始管理员说明见 [部署文档 §3](../docs/deployment.md#3-配置与环境变量) 和 [§4 本地运行](../docs/deployment.md#4-本地运行)。

### 1.2 远程部署（Linux 服务器，一条命令）

前提：服务器已按 [部署文档 §5](../docs/deployment.md#5-linux-生产部署) 装好 JDK 17+、Tomcat 10.1、MySQL、Node 22.19+、systemd、Nginx，并已配置应用与 AI 的环境文件、systemd 服务、静态同步命令（如有）。服务器目录/服务名与模板一致时，客户端**只需要**：

```bash
# 1) 配置（本地执行，只填主机/用户/密钥；deploy.env 已被 git 忽略）
cp deploy/deploy.env.example deploy/deploy.env
#    编辑 DEPLOY_HOST / DEPLOY_USER / DEPLOY_SSH_KEY；数据库迁移账号见下方说明

# 2) 预演（不构建、不上传、不改服务器）
./deploy/deploy.sh --dry-run

# 3) 构建 + 上传 + 备份 + 迁移 + 安装 + 健康检查（失败自动回滚文件）
./deploy/deploy.sh
```

```powershell
# Windows 客户端同等流程（原生 PowerShell + OpenSSH + tar，无需 WSL）
Copy-Item deploy\deploy.env.example deploy\deploy.env
.\deploy\deploy.ps1 -DryRun
.\deploy\deploy.ps1
```

- **数据库迁移凭据**：`deploy.env` 里的 `QINGXIU_DB_USER` / `QINGXIU_DB_PASSWORD`（只留本地、不上传仓库），或在服务器放 `/etc/qingxiu/db-migrate.env`（600 权限，模板 `deploy/env/db-migrate.env.example`）；也可以加 `--skip-db` / `-SkipDb` 只发布 WAR 与 AI 入口。
- **全新服务器**：保持 `QINGXIU_DB_CREATE=1`，`remote-install` 会自动建库并完成 19 个受管迁移（`001`–`021`，缺 `006`；含 50 枚素材），无需手工导入 SQL。
- **已有数据库首次接入**（没有 `schema_migrations` 表，例如当前线上库）：先备份并确认结构已是最新，再临时设置 `QINGXIU_DB_BASELINE=1` 跑一次（只登记不执行 SQL），完成后改回 `0`。详见 [database/README.md §5](../database/README.md#5-已有数据库--生产库的-baseline-策略)。
- 预演/构建也支持分步：`--build-only`（只在本地产出包）、`--skip-build`（复用本地上一个包）、`--package FILE`（用指定包）。

### 1.3 Windows 原生部署（部署包）

发布包同时提供 Linux 与 Windows 安装入口；`tar.gz` 与 `windows.zip` 内容相同。Windows 不要求 WSL，也不依赖 systemd：

前提：Windows 10/11 或 Server 2016+、管理员 PowerShell 5.1+、JDK 17+、Tomcat 10.1（建议注册为 Windows 服务）、MySQL 8.0.16+、Node.js 22.19+（使用 AI 时）。环境文件模板在 `deploy/env/windows-*.env.example`，安装器会校验 `REPLACE_WITH_*` 占位值。

```powershell
Expand-Archive .\qingxiu-loom-<version>-windows.zip -DestinationPath .\qingxiu
cd .\qingxiu
Copy-Item .\deploy\env\windows-app.env.example .\deploy\env\windows-app.env
Copy-Item .\deploy\env\windows-ai.env.example  .\deploy\env\windows-ai.env
Copy-Item .\deploy\env\windows-db.env.example  .\deploy\env\windows-db.env
# 编辑三份 env 文件后：
Set-ExecutionPolicy -Scope Process Bypass
.\install.ps1 -TomcatHome C:\tomcat `
  -AppEnvFile .\deploy\env\windows-app.env `
  -AiEnvFile .\deploy\env\windows-ai.env `
  -DbEnvFile .\deploy\env\windows-db.env
```

`install.ps1 -DryRun` 只做环境预检；支持 `-SkipDb`（DEMO）、`-SkipAi`、`-Baseline`、`-NoRestart`、`-SkipHealthCheck`、`-HttpPort`、`-AiPort`。安装器会备份旧 WAR/配置到 `<AppHome>\backups\pre-<UTC时间>\`，使用机器级环境变量（Tomcat 服务从机器环境继承配置），注册 `QingxiuAI` 开机计划任务，并做 `/api/health` 与 AI `/health` 检查。数据库迁移不自动回滚；不修改 Windows 防火墙与 TLS，Tomcat 回环绑定/Nginx/IIS 方案由部署者按 [`docs/deployment.md`](../docs/deployment.md) 配置。

## 2. 脚本清单

| 脚本 | 运行位置 | 作用 |
| --- | --- | --- |
| `deploy/deploy.sh` / `deploy.ps1` | 本地客户端 | 构建 WAR + 打包（WAR、AI 入口、SQL、远程脚本）→ 上传 → 通过 SSH 调 `remote-install.sh`；支持 dry-run/build-only/skip-build/skip-db/rollback |
| `deploy/remote-install.sh` | 服务器（root） | 备份当前 WAR/server.mjs/数据库 → 可选迁移 → 安装 WAR + `server.mjs` → 重启服务 → 健康检查 → 静态资源同步 → 失败自动回滚文件 |
| `deploy/remote-rollback.sh` | 服务器（root） | 从 `pre-*` 备份目录恢复 WAR + `server.mjs`，重启并校验健康；**不自动恢复数据库** |
| `install.ps1`（包根目录，源 `deploy/install.ps1`） | Windows 服务器（管理员） | 原生 Windows 安装：校验环境、迁移 DB、安装 WAR/AI、机器级环境变量、计划任务、健康检查与文件回滚 |
| `deploy/windows/run-ai.ps1` / `stop-ai.ps1` | Windows | 读取 `config\ai.env` 启动/停止 Node AI 服务；安装器注册为 `QingxiuAI` 计划任务 |
| `start.sh` / `stop.sh` / `status.sh` | 本地 Unix / Git Bash | Unix 版本地启动、停止、状态；只管理自己记录的进程，不误杀 `start.ps1` 启动的实例 |
| `ai-service/start.sh` | 本地 Unix | 启动/复用 AI 服务（读取 `config/local.properties`，校验 Node 版本与依赖） |
| `database/migrate.sh` / `migrate.ps1` | 本地/服务器 | 顺序应用 SQL；记录 `schema_migrations`；支持 dry-run、baseline、`--through`、建库、备份、校验和检测 |

## 3. `deploy.env` 配置

完整模板见 [deploy.env.example](deploy.env.example)（已由 [.gitignore](.gitignore) 忽略真实 `deploy.env`）。**必填只有 `DEPLOY_HOST` 与 `DEPLOY_USER`**，`DEPLOY_SSH_KEY` 强烈建议填写。

| 键 | 默认值 | 说明 |
| --- | --- | --- |
| `DEPLOY_HOST` | 必填 | 服务器主机名/IP |
| `DEPLOY_USER` | 必填 | SSH 登录用户（建议有 `sudo -n` 权限的部署账号） |
| `DEPLOY_SSH_KEY` | 空（用 ssh-agent/默认密钥） | 本地私钥路径；**不要粘贴私钥内容** |
| `DEPLOY_PORT` | `22` | SSH 端口 |
| `DEPLOY_REMOTE_STAGING` | `/tmp/qingxiu-deploy` | 上传暂存目录；成功后自动清理，失败时保留便于排查 |
| `DEPLOY_USE_SUDO` | `1` | 远程用 `sudo -n bash ...`；`DEPLOY_USER=root` 时设 `0` |
| `DEPLOY_SSH_STRICT_HOST_KEY_CHECKING` | `accept-new` | 首次连接自动接受主机键；高安全环境可设为 `yes` 并预置 known_hosts |
| `QINGXIU_DB_NAME` / `_HOST` / `_PORT` | `qingxiu_dna` / `127.0.0.1` / `3306` | 迁移目标库 |
| `QINGXIU_DB_USER` / `QINGXIU_DB_PASSWORD` | 空 | 迁移管理员账号；留空则仅使用服务器 `/etc/qingxiu/db-migrate.env`，两者都没有时需 `--skip-db` |
| `QINGXIU_DB_CREATE` | `1` | 目标库不存在时自动创建（全新安装） |
| `QINGXIU_DB_BASELINE` | `0` | `1` 时本次迁移只做 baseline（已有库首次接入用，之后改回 `0`） |
| `QINGXIU_SYNC_ASSETS_CMD` | 空（不执行） | 可选：仅当你用 Nginx 从自己的本地静态目录（如 `/var/www/qingxiu-assets`）提供 `/assets/` 时，填你自己的同步命令（幂等、失败非零）。默认资源随 WAR 本地提供，无需同步/图床 |

> **Nginx 静态目录务必配置同步**：若 `nginx` 的 `/assets/` 指向 `/var/www/qingxiu-assets`（server 模板可能这样配置），只更新 WAR 会让 HTML/JSP 是新的、JS/CSS 仍是旧的。示例（仅在启用该静态目录时）：
> ```bash
> QINGXIU_SYNC_ASSETS_CMD=rm -rf /tmp/qingxiu-assets-sync && mkdir -p /tmp/qingxiu-assets-sync && unzip -q -o /opt/tomcat/webapps/ROOT.war 'assets/*' -d /tmp/qingxiu-assets-sync && rsync -a --delete /tmp/qingxiu-assets-sync/assets/ /var/www/qingxiu-assets/assets/ && chown -R qingxiu:qingxiu /var/www/qingxiu-assets/assets
> ```
> 2026-12-20 生产曾因漏配该同步导致浏览器继续加载旧 `chat-image.js`/`studio.js`（旧 dHash、旧纸模弹窗）；已手工同步并验证。
| `QINGXIU_HEALTH_URL` / `QINGXIU_AI_HEALTH_URL` | `http://127.0.0.1:8080/api/health` / `http://127.0.0.1:8787/health` | 服务端本机健康检查地址 |
| `QINGXIU_APP_HOME` / `_APP_USER` | `/opt/qingxiu` / `qingxiu` | 服务器应用目录与运行用户（与 systemd 模板一致） |
| `QINGXIU_TOMCAT_HOME` / `_WAR_PATH` | `/opt/tomcat` / `/opt/tomcat/webapps/ROOT.war` | 外部 Tomcat 路径；未显式设置 WAR 路径时随 `TOMCAT_HOME` 推导 |
| `QINGXIU_SERVICE` / `QINGXIU_AI_SERVICE` | `qingxiu` / `qingxiu-ai` | systemd 服务名 |
| `QINGXIU_AI_DIR` | `/opt/qingxiu/ai-service` | AI 服务目录（`package.json` 缺失时会连同 `package-lock.json` 一起安装，缺 `node_modules` 且 `QINGXIU_NPM_CI=1` 时自动 `npm ci`） |
| `QINGXIU_BACKUP_DIR` / `QINGXIU_AVATAR_DIR` | `/opt/qingxiu/backups` / `/opt/qingxiu/avatars` | 备份与头像目录 |
| `QINGXIU_BACKUP_KEEP` | `0` | 自动保留的备份目录数；`0` 不清理。只清理带 `.qingxiu-backup` 标记的 `pre-*` |
| `QINGXIU_REQUIRE_MYSQL` | `0` | `1` 时还要求 `/api/health` 返回 `"storage":"MYSQL"` |
| `QINGXIU_NPM_CI` | `1` | 首次部署缺 `node_modules` 时自动 `npm ci --omit=dev` |
| `QINGXIU_LOCAL_KEEP` | `5` | 本地 `.runtime/deploy/releases` 保留的历史包数量 |

> 真实密钥、口令、主机、内部 token 不进入仓库。`deploy.env` 与 `deploy/env/*.env` 均不应提交；服务器环境文件权限应为 `600`。`remote-install` 会拒绝组/其他用户可写的 env 文件。

## 4. 部署脚本做了什么

`deploy.sh` / `deploy.ps1`：

1. 用 `scripts/bootstrap.py` 下载锁定依赖并编译 Java 17，然后按现有 bootstrap/WAR 结构打包：`src/main/webapp` + `target/classes` → `WEB-INF/classes` + `.tools/lib/*.jar` → `WEB-INF/lib`；
2. 生成 `.runtime/deploy/releases/qingxiu-<UTC时间>-<git短哈希>.tar.gz` 和同内容 `.zip`（各自 `.sha256`），内含 `app/qingxiu.war`、`ai-service/`、`database/`（全部 SQL + `migrate.sh` + `migrate.ps1`）、`deploy/`（Linux 安装/回滚脚本，以及 `env/`、`systemd/`、`nginx/`、`windows/` 模板）、根目录 `install.sh` / `install.ps1`、`README.md`、`VERSION`、`SHA256SUMS`；不打包 `docs/` 与 `database/README.md`；保留最近 `QINGXIU_LOCAL_KEEP` 个包（同时清理 tar/zip）；
3. 生成仅含 `QINGXIU_*` 配置的临时远端 env（600，本地用后即删），通过 `scp` 上传包、安装脚本与 env 到 `DEPLOY_REMOTE_STAGING/<release>/`；
4. 通过 `ssh` 执行 `sudo -n bash remote-install.sh --package ... --env remote.env [--skip-db]`；成功后清理远端暂存，失败时保留（env 文件总会删除）。

`remote-install.sh` 在服务器上按顺序执行：

1. 校验包与配置（不改任何文件）；
2. 备份当前 `ROOT.war`、`ai-service/src/server.mjs`、数据库到 `QINGXIU_BACKUP_DIR/pre-<UTC时间>/`，写 `MANIFEST`（含 `db_dump=` 路径）；库不存在时记录 `db_dump=none`；
3. 若未 `--skip-db`：对已存在的库先用 `migrate.sh` 应用待执行迁移（`QINGXIU_DB_BASELINE=1` 时改为只登记），新库自动创建；
4. 原子替换 WAR、删除旧解包目录 `webapps/ROOT`；安装 `server.mjs`（首次会创建 AI 目录并补齐 `package.json`/`package-lock.json`，必要时 `npm ci`）；准备头像目录；
5. `systemctl restart qingxiu` → 等待 `/api/health`（若返回 `MYSQL_UNAVAILABLE` 视为失败；`QINGXIU_REQUIRE_MYSQL=1` 时还要求 `storage=MYSQL`）→ 若配置了 `QINGXIU_SYNC_ASSETS_CMD`（你自己的本地静态目录同步）则执行 → `systemctl restart qingxiu-ai` → 等待 `/health`；
6. 任一步失败（重启、健康检查、静态同步）：自动把备份的 WAR 与 `server.mjs` 恢复、重启并再次校验，然后以非零退出。**数据库不会自动回滚**，备份路径会打印出来；
7. `--no-restart` 可只安装与迁移；`--skip-ai` 不碰 AI 服务；`--skip-sync` 不跑静态同步；`--dry-run` 只预演。

`install.ps1`（Windows 服务器）按顺序执行：

1. 校验管理员权限、WAR、JDK 17+、Tomcat 10.1、Node/npm、env 文件、占位值和数据库凭据；
2. 未 `-SkipDb` 时调用 `database/migrate.ps1` 建库/迁移（`-Baseline` 只登记）；迁移前备份到 `<AppHome>\backups\db`；
3. 复制并保护 `config\app.env` / `ai.env` / `db.env`，把 Java 应用键写入机器环境变量；`PORT` 与 `HTTP_MAX_*` 不写入（外部 Tomcat 由 `server.xml` 控制）；
4. 安装 AI 文件、`npm ci --omit=dev`，注册开机计划任务 `QingxiuAI`；
5. 备份并替换 `webapps\ROOT.war`，重启 Tomcat（没有服务时退回 `startup.bat`）；
6. 检查 `/api/health` 与 AI `/health`；`-SkipHealthCheck` / `-NoRestart` 可分别跳过检查或停止启动服务；
7. 失败时尝试恢复旧 WAR、配置、AI 入口与机器环境变量；**数据库迁移不自动回滚**。

## 5. 回滚

```bash
# 一条命令（把 pre-<时间> 换成实际备份目录名；也可传绝对路径）
./deploy/deploy.sh --rollback pre-20261220-052138
.\deploy\deploy.ps1 -Rollback pre-20261220-052138

# 或直接在服务器上执行
sudo bash deploy/remote-rollback.sh --backup /opt/qingxiu/backups/pre-20261220-052138 \
  --env /etc/qingxiu/rollback.env

# 预演
./deploy/deploy.sh --rollback pre-20261220-052138 --dry-run
```

- 只恢复 WAR 与 `server.mjs`，并重新同步静态资源、重启与健康检查；`MANIFEST` 里的 `db_dump=` 仅供人工恢复数据库时使用（维护窗口内停服务后 `gunzip -c dump | mysql ...`）。
- 如果备份里没有 `server.mjs`（首次安装前无 AI 服务），回滚脚本会保留当前 AI 入口并给出提示。
- 自动回滚与手动回滚后都建议检查：`curl -fsS http://127.0.0.1:8080/api/health`、AI `/health`、首页与 `/assistant`。

## 6. 常见问题

| 现象 | 处理 |
| --- | --- |
| `deploy env file not found` | `cp deploy/deploy.env.example deploy/deploy.env` 并填写 `DEPLOY_HOST` / `DEPLOY_USER` |
| `no DB migration credentials` | 填 `QINGXIU_DB_USER/PASSWORD`，或在服务器放 `/etc/qingxiu/db-migrate.env`，或加 `--skip-db` |
| `already-applied migration differs from the file on disk` | 已应用迁移被改动；恢复原文件，或审核后加 `--allow-checksum-mismatch`；后续变更请新增 `020_*.sql` |
| `database ... does not exist` | 全新安装加 `--create-database`（`remote-install` 默认 `QINGXIU_DB_CREATE=1`）；已有库先确认库名 |
| 已有生产库首次迁移报 `Table ... already exists` | 尚未 baseline；先备份并按 [database/README.md §5](../database/README.md#5-已有数据库--生产库的-baseline-策略) 登记 |
| 健康检查失败并已自动回滚 | 查看 `journalctl -u qingxiu -n 100`、`journalctl -u qingxiu-ai -n 100`、`/etc/qingxiu/*.env`、Tomcat 日志与 `/api/health` 的 `storage` 字段 |
| 静态资源 404 或样式丢失 | 默认资源随 WAR 由 Tomcat 提供：确认 WAR 已解包、`/assets/...` 存在；若用了自己的 Nginx 静态目录，确认 `QINGXIU_SYNC_ASSETS_CMD` 成功、目录权限与版本一致；不要配置 sub_filter 指向外部图床 |
| 图片加载到了外部域名 / 404 | 复刻部署应使用本地资源：去掉 Nginx 中指向外部图床/CDN 的 `sub_filter`/`rewrite`，并确认页面模板/`site.webmanifest` 只引用本地路径 |
| AI 失败但站点正常 | 检查 `qingxiu-ai` 是否运行、`/etc/qingxiu/ai.env` 的 `AGENT_PORT` 与 `app.env` 的 `PI_SERVICE_URL` 端口一致、token 相同、`ai-service/node_modules` 已安装 |
| 端口 8787 被系统保留（Windows 本地） | 在 `config/local.properties` 同时改 `AI_PORT=8877` 与 `PI_SERVICE_URL=http://127.0.0.1:8877`；`ai-service/start.ps1` 与 `./start.sh` 均会读取 `AI_PORT` |
| `start.sh` 提示端口被占用 | 换端口 `./start.sh --port 8081`；先 `./status.sh` 看是否已有实例 |
| Windows 上 `./stop.sh` 报“not created by ./start.sh” | 该实例由 `start.ps1` 启动，请用 `.\stop.ps1`；Unix 脚本不会误停 PowerShell 启动的实例/AI |

更多故障排查与环境细节见 [部署与发布文档](../docs/deployment.md)。
