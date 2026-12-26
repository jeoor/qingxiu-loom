# 青绣知作 · 部署包

本包是 Linux 服务器部署包，包含运行代码、数据库迁移、安装/回滚脚本和部署配置模板；不包含开发文档。

## 包含内容

- `app/qingxiu.war`：Tomcat 应用
- `ai-service/`：AI 服务入口与依赖清单
- `database/`：全部 SQL 迁移与 `migrate.sh`
- `deploy/`：安装、回滚脚本，以及 `env/`、`systemd/`、`nginx/` 模板
- `install.sh`：一键安装入口
- `VERSION`、`SHA256SUMS`

## 环境要求（“环境全”）

目标服务器需要预先具备：

- Linux + root + systemd
- JDK 17+ 与 Tomcat 10.1（默认 `/opt/tomcat`，服务名 `qingxiu`）
- MySQL 8.0.16+，本机 3306，已创建迁移账号和应用账号
- Node.js 22.19+ 与 npm，systemd 服务名 `qingxiu-ai`
- Nginx（或其他反向代理）将 HTTPS 请求代理到 `127.0.0.1:8080`，防火墙放行 80/443
- 系统用户 `qingxiu`，以及 `/opt/qingxiu`、`/opt/qingxiu/backups`、`/opt/qingxiu/avatars` 目录
- `/etc/qingxiu/app.env`、`/etc/qingxiu/ai.env`（权限 600）；数据库迁移凭据放在 `/etc/qingxiu/db-migrate.env`，或通过 `--env` 指定

`deploy/env/`、`deploy/systemd/`、`deploy/nginx/` 提供对应模板。首次部署前按模板配置好环境文件、服务单元和站点配置。

## 一键部署

```bash
mkdir -p qingxiu
tar -xzf qingxiu-loom-1.0.2-deploy.tar.gz -C qingxiu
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

## 可选参数

```bash
sudo bash install.sh --env /etc/qingxiu/deploy.env
sudo bash install.sh --dry-run
sudo bash install.sh --skip-db
```

新建库默认会自动建库并执行迁移；已有库若没有 `schema_migrations` 表，请先备份并按迁移说明确认结构后再使用 `QINGXIU_DB_BASELINE=1`。
