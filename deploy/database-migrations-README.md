# 青绣知作 · 数据库迁移包

本包只包含数据库迁移源文件与升级文档，不包含网站运行时代码，也不包含完整数据库快照。

- **全新部署**：使用单独的同版本文件 `qingxiu-loom-<version>-database.sql`，导入后即可得到完整数据库。
- **已有数据库升级 / baseline / 演示种子**：使用本包。

## 包含内容

- `database/`：`001`–`021` 全部 SQL 文件（共 20 个，含手动演示种子 `002_demo_seed.sql`）、`migrate.sh`、`migrate.ps1`、`README.md`
- `docs/database.md`：数据库设计说明
- `deploy/env/db-migrate.env.example`：服务器迁移账号环境模板

## 全新库（不使用完整快照时）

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

## 已有数据库升级

先备份数据库，再执行迁移；`--dry-run` 可预览待执行文件：

```bash
MYSQL_PWD='迁移账号密码' ./database/migrate.sh \
  --database qingxiu_dna --host 127.0.0.1 --user qingxiu_migrate --dry-run
MYSQL_PWD='迁移账号密码' ./database/migrate.sh \
  --database qingxiu_dna --host 127.0.0.1 --user qingxiu_migrate
```

- 迁移器按顺序执行 `database/NNN_*.sql`，并把校验和与执行时间记录到 `schema_migrations`。
- 已有库没有 `schema_migrations` 表时，先在确认结构一致并备份后使用 baseline，详见 `database/README.md`。
- 需要 DDL 权限的迁移账号与只授予 DML 的应用账号分开管理。

## 演示种子

`002_demo_seed.sql` 是隔离的 SIMULATED 演示种子，只能在明确需要演示数据时手动执行，不会被迁移器自动执行。

## 服务器数据库部署

服务器环境文件模板见 `deploy/env/db-migrate.env.example`，通常复制为 `/etc/qingxiu/db-migrate.env`（600 权限）后使用。迁移在网站部署前或维护窗口内单独执行；网站部署包不包含 `database/`，也不会自动执行数据库迁移或备份。

## 与其他 Release 文件的分工

| 文件 | 负责内容 |
| --- | --- |
| `qingxiu-loom-<version>-deploy.zip` | 网站 WAR、内嵌运行时、AI 服务、启动/停止与服务器安装脚本；不包含 `database/`，不执行建库/迁移 |
| `qingxiu-loom-<version>-database.sql` | 全新部署用的完整数据库快照：表结构、初始数据与 `schema_migrations`；导入会覆盖同名表，不适合升级已有库 |
| `qingxiu-loom-<version>-database-migrations.zip` | 本包：全部原始迁移 SQL、迁移脚本、演示种子与数据库文档 |

完整字段、关系、事务语义与迁移规则见 `database/README.md` 与 `docs/database.md`。
