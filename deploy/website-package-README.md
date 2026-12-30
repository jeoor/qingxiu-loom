# 青绣知作 · 网站部署包

本包只包含网站与应用运行时，同时提供**本机启动**和 **Linux 服务器部署**。Windows 只支持本机启动；不包含 Windows 服务器安装器。

**数据库不在本包中。** 全新部署请导入同版本文件 `qingxiu-loom-<version>-database.sql`；已有数据库升级、演示种子、全部迁移源文件与文档在同版本的 `qingxiu-loom-<version>-database-migrations.zip`。请先准备好 MySQL，再启动或部署本网站。

## 包含内容

- `app/qingxiu.war`：已构建的应用（JSP、类、依赖均在 WAR 内）
- `runtime/lib/`：本机启动所需的内嵌 Tomcat / Jasper / ECJ 运行库
- `start.sh` / `start.ps1`：Linux / Windows 本机启动
- `stop.sh` / `stop.ps1`、`status.sh` / `status.ps1`
- `config/local.properties.example`：本机配置模板
- `ai-service/`：AI 服务源码、依赖清单和本机启动/停止脚本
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

## 本机配置

默认不配置数据库时按 DEMO 运行（公开页面读静态数据，登录作品保存到浏览器本地）。账号、作品、社区等数据功能需要 MySQL；全新数据库请用 `qingxiu-loom-<version>-database.sql` 导入，已有库升级请看 `qingxiu-loom-<version>-database-migrations.zip`。

需要数据库或 AI 时：

```bash
cp config/local.properties.example config/local.properties
```

编辑 `config/local.properties`，填写 `DB_URL` / `DB_USER` / `DB_PASSWORD`；全新导入只需 `mysql -u root -p < qingxiu-loom-<version>-database.sql`，账号、升级与迁移细节见迁移包内 `README.md`。启动脚本在 `DB_URL` 指向本机 MySQL 时会尝试启动已安装的 Windows 服务 / systemd 服务，但**不会创建数据库账号、不会自动设置密码，也不会自动执行迁移**。当前包没有 `config/local.properties` 或 `DB_URL` 为空时按 DEMO 运行。

AI 默认关闭。启用时把 `AGENT_ENABLED=true`，填写 `DEEPSEEK_API_KEY` 和 `AGENT_INTERNAL_TOKEN`，然后在 `ai-service` 下安装依赖：

```bash
cd ai-service
npm ci
cd ..
```

再次运行 `start` 脚本；仅当 `AGENT_ENABLED=true`、密钥和 `AGENT_INTERNAL_TOKEN` 非空、`ai-service/node_modules` 存在时，启动脚本才会拉起 AI 服务。AI 服务只监听 `127.0.0.1`，Java 端口默认 8080，AI 端口默认 8787。

本机启动不会注册开机服务；`stop` 脚本只停止由对应 `start` 脚本记录的进程。命令行 `--help` / `-Help` 可查看参数。

## Linux 服务器部署

### 环境要求

目标服务器需要预先具备：

- Linux + root + systemd
- JDK 17 与 Tomcat 10.1（默认 `/opt/tomcat`，服务名 `qingxiu`）
- **已准备好的 MySQL 8.0.16+**（本包不执行建库、迁移或数据库备份）
- Node.js 22.19+ 与 npm，systemd 服务名 `qingxiu-ai`
- Nginx（或其他反向代理）将 HTTPS 请求代理到 `127.0.0.1:8080`，防火墙放行 80/443
- 系统用户 `qingxiu`，以及 `/opt/qingxiu`、`/opt/qingxiu/backups`、`/opt/qingxiu/avatars` 目录
- `/etc/qingxiu/app.env`、`/etc/qingxiu/ai.env`（权限 600）

`deploy/env/`、`deploy/systemd/`、`deploy/nginx/` 提供网站所需模板。数据库部署不在此包内。

### 一键部署

```bash
mkdir -p qingxiu
unzip -q qingxiu-loom-<version>-deploy.zip -d qingxiu
cd qingxiu
sudo bash install.sh
```

`install.sh` 会先执行一次环境与配置预检，再执行：

1. 校验 Tomcat、systemd、Node/npm、目录和配置
2. 备份现有 WAR 与 AI 入口（不备份数据库）
3. 安装 WAR 与 AI 服务入口，必要时执行 `npm ci`
4. 重启 `qingxiu` / `qingxiu-ai`，等待健康检查通过

本包不包含 `database/`；安装脚本会自动跳过数据库操作。部署前请先用 `qingxiu-loom-<version>-database.sql` 或 `qingxiu-loom-<version>-database-migrations.zip` 准备数据库。

部署完成后本地健康检查：

```bash
curl http://127.0.0.1:8080/api/health
```

本机启动和服务器部署不要同时在同一端口运行；服务器部署由 `install.sh` 管理，本机启动由 `start` 文件管理。

### 可选参数

```bash
sudo bash install.sh --env /etc/qingxiu/deploy.env
sudo bash install.sh --dry-run
```
