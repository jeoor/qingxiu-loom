# 青绣知作 · 网站部署包

本包含网站 WAR、内嵌运行时、AI 服务与启动/部署脚本，不含数据库文件。

- 数据库：`qingxiu-loom-<version>-database.sql`

## 包含内容

- `app/qingxiu.war`
- `runtime/lib/`
- `start.sh` / `start.ps1`、`stop.sh` / `stop.ps1`、`status.sh` / `status.ps1`
- `config/local.properties.example`
- `ai-service/`
- `deploy/`、`install.sh`
- `Dockerfile`、`compose.yaml`、`start-docker.sh` / `start-docker.ps1`、`stop-docker.*`
- `VERSION`、`SHA256SUMS`

## Docker 部署

将 `qingxiu-loom-<version>-database.sql` 放到本包根目录（与 README.md 同级），然后运行：

```powershell
.\start-docker.ps1
.\stop-docker.ps1
```

```bash
./start-docker.sh
./stop-docker.sh
```

首次运行会生成 `.env`，启动 MySQL 并导入数据库快照，再构建并启动网站，访问 <http://127.0.0.1:8080/>。参数：`-Port` / `--port`、`-NoBrowser` / `--no-browser`。数据库快照只在首次创建 MySQL 数据卷时导入，已有卷不会重复导入。Docker 模式只启动 MySQL 与网站；AI 请使用本机启动方式。

## 本机启动

首次启动会把 WAR 解压到 `runtime/app`，之后按 WAR 哈希复用；不需要 Maven、Python 或外部 Tomcat。

### Windows

要求：JDK 17+、PowerShell 5.1+；AI 另需 Node.js 22.19+。

```powershell
Expand-Archive -LiteralPath .\qingxiu-loom-<version>-deploy.zip -DestinationPath .\qingxiu
cd .\qingxiu
powershell -NoProfile -ExecutionPolicy Bypass -File .\start.ps1
.\status.ps1
.\stop.ps1
```

参数：`-Port`、`-HeapMb`、`-NoBrowser`、`-Foreground`、`-NoAI`。

### Linux

要求：bash、JDK 17+、`curl` 或 `wget`；AI 另需 Node.js 22.19+。

```bash
unzip -q qingxiu-loom-<version>-deploy.zip -d qingxiu
cd qingxiu
bash start.sh
bash status.sh
bash stop.sh
```

参数：`--port`、`--heap-mb`、`--no-browser`、`--foreground`、`--no-ai`。

## 本机配置

未配置数据库时按 DEMO 运行。使用 MySQL 时：

```bash
cp config/local.properties.example config/local.properties
```

填写 `DB_URL` / `DB_USER` / `DB_PASSWORD` 后重新启动。全新数据库先导入 `qingxiu-loom-<version>-database.sql`。启动脚本不会自动建库、执行迁移或创建账号。

启用 AI：在 `config/local.properties` 设置 `AGENT_ENABLED=true`、`DEEPSEEK_API_KEY`、`AGENT_INTERNAL_TOKEN`，然后执行：

```bash
cd ai-service && npm ci && cd ..
```

## Linux 服务器部署

### 环境要求

- Linux、root、systemd
- JDK 17、Tomcat 10.1（默认 `/opt/tomcat`）
- 已准备好的 MySQL 8.0.16+
- Node.js 22.19+、npm（AI 服务）
- Nginx 反代到 `127.0.0.1:8080`
- 系统用户 `qingxiu`，目录 `/opt/qingxiu`、`/opt/qingxiu/backups`、`/opt/qingxiu/avatars`
- `/etc/qingxiu/app.env`、`/etc/qingxiu/ai.env`（权限 600）

`deploy/env/`、`deploy/systemd/`、`deploy/nginx/` 提供网站模板。

### 安装

```bash
mkdir -p qingxiu
unzip -q qingxiu-loom-<version>-deploy.zip -d qingxiu
cd qingxiu
sudo bash install.sh
```

`install.sh` 会校验环境、备份 WAR 与 AI 入口、安装 WAR 和 AI 服务、重启服务并等待健康检查。包内没有 `database/`，安装脚本自动跳过数据库操作。

参数：

```bash
sudo bash install.sh --env /etc/qingxiu/deploy.env
sudo bash install.sh --dry-run
```

健康检查：`curl http://127.0.0.1:8080/api/health`。
