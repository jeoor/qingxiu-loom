# 青绣知作 · 部署包

本包同时提供**本机启动**和**Linux 服务器部署**。Windows 只支持本机启动；**不包含 Windows 服务器安装器**。不包含开发文档。

## 包含内容

- `app/qingxiu.war`：已构建的应用（JSP、类、依赖均在 WAR 内）
- `runtime/lib/`：本机启动所需的内嵌 Tomcat / Jasper / ECJ 运行库
- `start.sh` / `start.ps1`：Linux / Windows 本机启动
- `stop.sh` / `stop.ps1`、`status.sh` / `status.ps1`
- `config/local.properties.example`：本机配置模板
- `ai-service/`：AI 服务源码、依赖清单和本机启动/停止脚本
- `database/`：全部 SQL 迁移、`migrate.sh`、`migrate.ps1`
- `deploy/`：Linux 服务器部署的环境/systemd/Nginx 模板与远程安装/回滚脚本
- `install.sh`：Linux 服务器安装入口
- `VERSION`、`SHA256SUMS`

## 本机启动

本机启动使用包内 WAR 和嵌入式 Tomcat，不需要 Maven、Python、外部 Tomcat 或源码编译。首次启动会自动把 WAR 解压到 `runtime/app`，之后按 WAR 哈希复用。

### Windows

要求：Windows 10/11 或 Server 2016+、JDK 17+（`java`、`jar`）、PowerShell 5.1+；AI 另需 Node.js 22.19+ 与 npm。

```powershell
Expand-Archive -LiteralPath .\qingxiu-loom-<version>-deploy.zip -DestinationPath .\qingxiu
cd .\qingxiu
powershell -NoProfile -ExecutionPolicy Bypass -File .\start.ps1
```

停止与状态：

```powershell
.\stop.ps1
.\status.ps1
```

可选参数：`-Port 8080`、`-HeapMb 512`、`-NoBrowser`、`-Foreground`、`-NoAI`。如果 8080 被占用或被 Windows 保留（例如 Hyper-V/WinNAT 端口段），改用 `-Port 18080`。

### Linux

要求：bash、JDK 17+（`java`、`jar`）、`curl` 或 `wget`；AI 另需 Node.js 22.19+ 与 npm。

```bash
unzip -q qingxiu-loom-<version>-deploy.zip -d qingxiu
cd qingxiu
bash start.sh
```

停止与状态：

```bash
bash stop.sh
bash status.sh
```

可选参数：`--port 8080`、`--heap-mb 512`、`--no-browser`、`--foreground`、`--no-ai`。

### 最短复刻（Windows + MySQL）

要求：MySQL 8.0.16+ 已安装并运行，`mysql` 和 `mysqldump` 在 PATH 中，知道 MySQL 的 root 密码。本机课程演示可以直接使用 root；正式环境建议改用独立应用账号。

```powershell
Expand-Archive -LiteralPath .\qingxiu-loom-<version>-deploy.zip -DestinationPath .\qingxiu
cd .\qingxiu
Copy-Item .\config\local.properties.example .\config\local.properties
```

编辑 `config\local.properties`：

```properties
DB_URL=jdbc:mysql://127.0.0.1:3306/qingxiu_dna?connectionTimeZone=UTC&characterEncoding=UTF-8
DB_USER=root
DB_PASSWORD=你的MySQL root密码
AVATAR_DIR=avatars
```

执行 SQL 文件：

```powershell
$env:MYSQL_PWD='你的MySQL root密码'
.\database\migrate.ps1 -CreateDatabase -Database qingxiu_dna -User root
Remove-Item Env:MYSQL_PWD
```

`database/migrate.ps1` 会按顺序执行 `database/NNN_*.sql` 并写入 `schema_migrations`；`002_demo_seed.sql` 是单独的手动演示种子。启动：

```powershell
.\start.ps1 -Port 18080
```

Linux 等价流程：

```bash
unzip -q qingxiu-loom-<version>-deploy.zip -d qingxiu
cd qingxiu
cp config/local.properties.example config/local.properties
# 编辑 config/local.properties
MYSQL_PWD='你的MySQL root密码' ./database/migrate.sh --create-database --database qingxiu_dna --user root
bash start.sh --port 18080
```

### 本机配置

默认不配置数据库，按 DEMO 运行（公开页面读静态数据，登录作品保存到浏览器本地）。需要数据库或 AI 时：

```bash
cp config/local.properties.example config/local.properties
```

账号、作品、社区等数据功能需要 MySQL。启动脚本在 `DB_URL` 指向本机 MySQL 时会尝试启动已安装的 Windows 服务 / systemd 服务，但**不会创建数据库账号、不会自动设置密码，也不会自动执行迁移**。当前包没有 `config/local.properties` 或 `DB_URL` 为空时按 DEMO 运行，页面上的“账户数据库暂不可用”是预期提示，不是启动失败。

编辑 `config/local.properties`，按需填写 `DB_URL` / `DB_USER` / `DB_PASSWORD`；本机数据库迁移可使用：

```bash
./database/migrate.sh --create-database --database qingxiu_dna
# Windows:
.\database\migrate.ps1 -CreateDatabase -Database qingxiu_dna
```

AI 默认关闭。启用时把 `AGENT_ENABLED=true`，填写 `DEEPSEEK_API_KEY` 和 `AGENT_INTERNAL_TOKEN`，然后在 `ai-service` 下安装依赖：

```bash
cd ai-service
npm ci
cd ..
```

再次运行 `start` 脚本；仅当 `AGENT_ENABLED=true`、密钥和 `AGENT_INTERNAL_TOKEN` 非空、`ai-service/node_modules` 存在时，启动脚本才会拉起 AI 服务。AI 服务只监听 `127.0.0.1`，Java 端口默认 8080，AI 端口默认 8787。

本机启动不会注册开机服务；`stop` 脚本只停止由对应 `start` 脚本记录的进程。命令行 `--help` / `-Help` 可查看参数。

## Linux 服务器部署

### 环境要求（“环境全”）

目标服务器需要预先具备：

- Linux + root + systemd
- JDK 17 与 Tomcat 10.1（默认 `/opt/tomcat`，服务名 `qingxiu`）
- MySQL 8.0.16+，本机 3306，已创建迁移账号和应用账号
- Node.js 22.19+ 与 npm，systemd 服务名 `qingxiu-ai`
- Nginx（或其他反向代理）将 HTTPS 请求代理到 `127.0.0.1:8080`，防火墙放行 80/443
- 系统用户 `qingxiu`，以及 `/opt/qingxiu`、`/opt/qingxiu/backups`、`/opt/qingxiu/avatars` 目录
- `/etc/qingxiu/app.env`、`/etc/qingxiu/ai.env`（权限 600）；数据库迁移凭据放在 `/etc/qingxiu/db-migrate.env`，或通过 `--env` 指定

`deploy/env/`、`deploy/systemd/`、`deploy/nginx/` 提供对应模板。首次部署前按模板配置好环境文件、服务单元和站点配置。

### 一键部署

```bash
mkdir -p qingxiu
unzip -q qingxiu-loom-<version>-deploy.zip -d qingxiu
cd qingxiu
sudo bash install.sh
```

`install.sh` 会先执行一次环境与配置预检，再执行：

1. 校验 Tomcat、MySQL、systemd、Node/npm、目录和配置
2. 备份现有 WAR、AI 入口和数据库（若存在）
3. 创建数据库（默认 `QINGXIU_DB_CREATE=1`）并应用受管迁移
4. 安装 WAR 与 AI 服务入口，必要时执行 `npm ci`
5. 重启 `qingxiu` / `qingxiu-ai`，等待健康检查通过

部署完成后本地健康检查：

```bash
curl http://127.0.0.1:8080/api/health
```

本机启动和服务器部署不要同时在同一端口运行；服务器部署由 `install.sh` 管理，本机启动由 `start` 文件管理。

### 可选参数

```bash
sudo bash install.sh --env /etc/qingxiu/deploy.env
sudo bash install.sh --dry-run
sudo bash install.sh --skip-db
```

新建库默认会自动建库并执行迁移；已有库若没有 `schema_migrations` 表，请先备份并按迁移说明确认结构后再使用 `QINGXIU_DB_BASELINE=1`。
