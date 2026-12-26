# 青绣知作 · 部署包

本包包含运行代码、数据库迁移、Linux/Windows 安装与回滚脚本和环境模板；不包含开发文档。`deploy.tar.gz` 与 `windows.zip` 内容相同，只是归档格式不同。

## 包含内容

- `app/qingxiu.war`：Tomcat 10.1 应用（ROOT 上下文）
- `ai-service/`：AI 服务入口与依赖清单
- `database/`：全部 SQL 迁移、`migrate.sh`、`migrate.ps1`
- `deploy/`：Linux 安装/回滚脚本、`env/`、`systemd/`、`nginx/`、`windows/` 模板
- 根目录 `install.sh`（Linux）、`install.ps1`（Windows）
- `VERSION`、`SHA256SUMS`

## Linux 部署

### 环境要求（“环境全”）

目标服务器需要预先具备：

- Linux + root + systemd
- JDK 17+ 与 Tomcat 10.1（默认 `/opt/tomcat`，服务名 `qingxiu`）
- MySQL 8.0.16+，本机 3306，已创建迁移账号和应用账号
- Node.js 22.19+ 与 npm，systemd 服务名 `qingxiu-ai`
- Nginx（或其他反向代理）将 HTTPS 请求代理到 `127.0.0.1:8080`，防火墙放行 80/443
- 系统用户 `qingxiu`，以及 `/opt/qingxiu`、`/opt/qingxiu/backups`、`/opt/qingxiu/avatars` 目录
- `/etc/qingxiu/app.env`、`/etc/qingxiu/ai.env`（权限 600）；数据库迁移凭据放在 `/etc/qingxiu/db-migrate.env`，或通过 `--env` 指定

`deploy/env/`、`deploy/systemd/`、`deploy/nginx/` 提供对应模板。首次部署前按模板配置好环境文件、服务单元和站点配置。

### 一键部署

```bash
mkdir -p qingxiu
tar -xzf qingxiu-loom-<version>-deploy.tar.gz -C qingxiu
cd qingxiu
sudo bash install.sh
```

`install.sh` 会先执行一次环境与配置预检（`remote-install.sh --dry-run`），再执行：

1. 校验 Tomcat、MySQL、systemd、Node/npm、目录和配置
2. 备份现有 WAR、AI 入口和数据库（若存在）
3. 创建数据库（默认 `QINGXIU_DB_CREATE=1`）并应用受管迁移
4. 安装 WAR 与 AI 服务入口，必要时执行 `npm ci`
5. 重启 `qingxiu` / `qingxiu-ai`，等待健康检查通过

部署完成后本地健康检查：

```bash
curl http://127.0.0.1:8080/api/health
```

如果环境的 Nginx 已按模板代理到 `127.0.0.1:8080`，站点即通过 80/443 对外提供。脚本**不修改防火墙、不自动申请 TLS 证书、不安装系统软件包**；这些属于“环境全”的前置条件。

### 可选参数

```bash
sudo bash install.sh --env /etc/qingxiu/deploy.env
sudo bash install.sh --dry-run
sudo bash install.sh --skip-db
```

新建库默认会自动建库并执行迁移；已有库若没有 `schema_migrations` 表，请先备份并按迁移说明确认结构后再使用 `QINGXIU_DB_BASELINE=1`。

## Windows 部署

### 环境要求（“环境全”）

目标 Windows 服务器或演示电脑需要预先具备：

- Windows 10/11 或 Windows Server 2016+，管理员 PowerShell 5.1+
- JDK 17+，`java` 在 PATH 中
- Tomcat 10.1.x；推荐注册为 Windows 服务（名称可自动识别或通过 `-TomcatService` 指定），应用部署为 `webapps\ROOT.war`
- MySQL 8.0.16+，`mysql.exe` / `mysqldump.exe` 在 PATH 中，服务端监听本机 3306
- Node.js 22.19+ 与 npm（使用 AI 时必需；否则可加 `-SkipAi`）
- 可选 Nginx（Windows 版）或 IIS 提供 HTTPS 反向代理；模板见 `deploy\nginx\windows-http-proxy.conf.example`
- 本机 8080 端口（或 `-HttpPort` 指定的端口）可用；AI 使用 8787（或 ai.env 中的 `AGENT_PORT`）

脚本不安装 JDK、Tomcat、MySQL、Node、Nginx，不修改 Windows 防火墙，也不自动配置 TLS。Windows 防火墙/云安全组需事先放行对外端口（若直接对外提供 8080 则放行 8080；生产建议只通过本机 Nginx/IIS 的 80/443 对外）。

### 准备配置文件

在解压目录复制三份模板并填写真实值（配置文件已被 Git 忽略，不要提交）：

```powershell
Copy-Item .\deploy\env\windows-app.env.example .\deploy\env\windows-app.env
Copy-Item .\deploy\env\windows-ai.env.example  .\deploy\env\windows-ai.env
Copy-Item .\deploy\env\windows-db.env.example  .\deploy\env\windows-db.env
notepad .\deploy\env\windows-app.env
notepad .\deploy\env\windows-ai.env
notepad .\deploy\env\windows-db.env
```

- `windows-app.env`：`DB_URL`、应用账号、`AGENT_INTERNAL_TOKEN`、`CHAT_ENCRYPTION_KEY` 等。
- `windows-ai.env`：DeepSeek Key 与同一个 `AGENT_INTERNAL_TOKEN`。
- `windows-db.env`：迁移管理员账号的 `MYSQL_PWD` 与 `QINGXIU_DB_*`，不要填应用账号。
- **DEMO 模式**：把 `DB_URL` 留空；执行时加 `-SkipDb`，无需 MySQL。未配置数据库时页面按 curated DEMO 运行，登录作品存浏览器本地。
- `install.ps1` 会校验占位值 `REPLACE_WITH_*`；有占位值时拒绝安装。

### 一键安装

在解压目录以管理员身份打开 PowerShell：

```powershell
Set-ExecutionPolicy -Scope Process Bypass
.\install.ps1 -TomcatHome C:\tomcat `
  -AppEnvFile .\deploy\env\windows-app.env `
  -AiEnvFile .\deploy\env\windows-ai.env `
  -DbEnvFile .\deploy\env\windows-db.env
```

如果 Tomcat 服务只有一个且安装路径可识别，可以省略 `-TomcatHome`；不确定服务名时用 `-TomcatService NAME`。预检（不改任何文件）：

```powershell
.\install.ps1 -DryRun
```

`install.ps1` 会：

1. 校验 WAR、JDK、Tomcat 10.1、Node/npm、配置文件和数据库凭据
2. 应用 `database\*.sql` 受管迁移（默认建库；已有库首次接入可用 `-Baseline`）
3. 把三份 env 文件安装到 `<AppHome>\config\`（默认 `C:\Qingxiu\config`）并限制 ACL；把 Java 应用键写入**机器级环境变量**，因为 Tomcat 的 Windows 服务从机器环境继承配置
4. 安装 AI 到 `<AppHome>\ai-service`，执行 `npm ci --omit=dev`，注册开机启动的计划任务 `QingxiuAI`（SYSTEM 运行）
5. 备份现有 `webapps\ROOT.war`、AI 入口和配置文件到 `<AppHome>\backups\pre-<UTC时间>\`
6. 替换 `ROOT.war`，重启 Tomcat，等待 `http://127.0.0.1:8080/api/health`；再启动 AI 并检查 `http://127.0.0.1:8787/health`

部署完成后的访问地址：

```text
http://localhost:8080/
```

常用参数：

```powershell
.\install.ps1 -DryRun
.\install.ps1 -SkipDb -SkipAi                    # DEMO 模式，不装 AI
.\install.ps1 -NoRestart                         # 只复制文件/配置，不重启服务
.\install.ps1 -SkipHealthCheck                   # 跳过 HTTP 健康检查（排障用）
.\install.ps1 -SkipNpm                           # node_modules 已就绪时不跑 npm ci
.\install.ps1 -Baseline                          # 已有库已有结构但缺 schema_migrations 时，只登记不执行 SQL
.\install.ps1 -HttpPort 8081 -AiPort 8877        # 使用非默认端口
```

说明：

- **机器级环境变量**：`install.ps1` 会把 app.env 中的 `DB_URL`、`DB_USER`、`DB_PASSWORD`、`AGENT_*`、`DEEPSEEK_*`、`AVATAR_DIR`、`TRUSTED_PROXIES` 等写入 Windows 机器环境；`PORT`、`HTTP_MAX_THREADS`、`HTTP_MAX_CONNECTIONS`、`HTTP_ACCEPT_COUNT` 属于内嵌 Tomcat 调优项，外部 Tomcat 部署时不写入，端口/线程数请在 Tomcat `conf\server.xml` 调整。
- **AI 服务**：`QingxiuAI` 计划任务读取 `<AppHome>\config\ai.env`，只监听 `127.0.0.1`，不持有 MySQL 凭据。停止/排查可用 `<AppHome>\bin\stop-ai.ps1`。
- **Tomcat 服务**：没有注册 Windows 服务时，脚本会退回 `startup.bat` 启动，**重启机器后不会自动启动**；生产环境请把 Tomcat 注册为自动启动服务。脚本不会自动把 Tomcat 绑定到回环地址，建议将 HTTP Connector 配为 `address="127.0.0.1"`，由本机 Nginx/IIS 对外。
- **备份与回滚**：安装失败的自动回滚覆盖 WAR、配置文件和机器环境变量；数据库迁移不会自动回滚，迁移前备份在 `<AppHome>\backups\db`。`<AppHome>\backups\pre-*` 保留排查/手工回滚材料。
- **手动迁移**：`.\database\migrate.ps1 -CreateDatabase -Database qingxiu_dna -DbHost 127.0.0.1 -User qingxiu_migrate`；需要 `MYSQL_PWD`、`-DefaultsFile` 或交互输入密码。`002_demo_seed.sql` 是隔离演示种子，不自动执行。
- **HTTPS**：生产建议 Nginx/IIS 终止 TLS 后代理到 `127.0.0.1:8080`，Cookie 才会按 HTTPS 设置 `Secure`；仅本机 HTTP 演示不配置 TLS。Nginx Windows 模板是可选参考，不随安装脚本自动启用。
