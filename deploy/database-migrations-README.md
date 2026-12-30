# 青绣知作 · 数据库迁移包

用于已有数据库升级、baseline、演示种子与服务器迁移。全新部署请使用 `qingxiu-loom-<version>-database.sql`。

## 包含内容

- `database/`：20 个原始 SQL（`001`–`021`，含 `002_demo_seed.sql`）、`migrate.sh`、`migrate.ps1`、`README.md`
- `docs/database.md`
- `deploy/env/db-migrate.env.example`

## 执行迁移

Linux / macOS / Git Bash：

```bash
MYSQL_PWD='迁移账号密码' ./database/migrate.sh \
  --database qingxiu_dna --host 127.0.0.1 --user qingxiu_migrate --create-database
```

Windows：

```powershell
$env:MYSQL_PWD='迁移账号密码'
.\database\migrate.ps1 -CreateDatabase -Database qingxiu_dna -User qingxiu_migrate
Remove-Item Env:MYSQL_PWD
```

迁移器按顺序执行 `database/NNN_*.sql`，并记录到 `schema_migrations`。

## 已有数据库升级

```bash
# 先预览
MYSQL_PWD='迁移账号密码' ./database/migrate.sh \
  --database qingxiu_dna --host 127.0.0.1 --user qingxiu_migrate --dry-run

# 备份后再执行
MYSQL_PWD='迁移账号密码' ./database/migrate.sh \
  --database qingxiu_dna --host 127.0.0.1 --user qingxiu_migrate
```

- 已有库没有 `schema_migrations` 表时，先确认结构一致并备份，再按 `database/README.md` 使用 baseline。
- 迁移账号需要 DDL 权限；应用账号只授予业务库 DML。

## 演示种子

`002_demo_seed.sql` 只能在需要演示数据时手动执行，迁移器不会自动执行。

## 服务器数据库部署

将 `deploy/env/db-migrate.env.example` 复制为 `/etc/qingxiu/db-migrate.env`（权限 600），在网站部署前或维护窗口内单独执行迁移。网站部署包不执行数据库迁移或备份。

## Release 文件分工

| 文件 | 用途 |
| --- | --- |
| `qingxiu-loom-<version>-deploy.zip` | 网站与启动/部署脚本；不含数据库 |
| `qingxiu-loom-<version>-database.sql` | 全新部署的完整数据库快照；导入会覆盖同名表，不用于升级 |
| `qingxiu-loom-<version>-database-migrations.zip` | 本包：迁移源文件、工具、演示种子与文档 |

表结构与迁移规则见 `database/README.md` 与 `docs/database.md`。
