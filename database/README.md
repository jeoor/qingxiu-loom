# 数据库与 SQL 迁移

本目录是青绣知作数据库结构的唯一可执行事实来源。部署、升级与备份流程见 [部署文档](../docs/deployment.md) 与 [部署脚本说明](../deploy/README.md)；字段与事务语义见 [数据库设计](../docs/database.md)。

## 1. 环境要求

- **MySQL 8.0.16+**，推荐 8.4 LTS；引擎 InnoDB，字符集 `utf8mb4`，数据库默认排序规则 `utf8mb4_0900_ai_ci`。
- 默认数据库名：`qingxiu_dna`（可通过 `--database` / `MIGRATE_DATABASE` 修改）。
- 连接串建议：`jdbc:mysql://127.0.0.1:3306/qingxiu_dna?connectionTimeZone=UTC&characterEncoding=UTF-8`。
- 时间统一按 UTC 写入；迁移脚本以 `schema_migrations` 记录已应用文件，不修改业务表语义。
- 客户端工具：`mysql`（必需）、`mysqldump`（备份与 `--backup-dir` 需要）、`gzip`（可选，压缩备份）。密码只通过 `MYSQL_PWD` 环境变量、`--defaults-file` 或交互提示提供，**不接受 `--password`/`-p` 命令行参数，也不会写入日志**。

```bash
# 应用账号（仅 DML）与迁移账号（DDL）分离，示例：
CREATE USER 'qingxiu'@'127.0.0.1' IDENTIFIED BY '<strong-app-password>';
GRANT SELECT, INSERT, UPDATE, DELETE ON qingxiu_dna.* TO 'qingxiu'@'127.0.0.1';

CREATE USER 'qingxiu_migrate'@'127.0.0.1' IDENTIFIED BY '<strong-migrate-password>';
GRANT ALL PRIVILEGES ON qingxiu_dna.* TO 'qingxiu_migrate'@'127.0.0.1';
FLUSH PRIVILEGES;
```

> 迁移脚本不创建数据库账号、不写入默认管理员或演示账号。**没有任何默认密码**：第一个通过网站注册的账号由 `AuthService` 自动成为 `ADMIN`（`012`/`013` 会把既有安装中的首个账号提升一次）；全新库请通过站点正常注册首位站长。历史演示种子 `002` 也不包含任何用户账号。

## 2. 文件清单与执行顺序

`migrate.sh` / `migrate.ps1` 自动按文件名升序执行 `NNN_*.sql`，并排除 `002_demo_seed.sql`。当前共 **19 个受管迁移**（`001`、`003`、`004`、`005`、`007`–`021`；历史编号缺 `006`，无文件、无需处理）。

| 文件 | 作用 | 说明 / 幂等性 |
| --- | --- | --- |
| `001_schema.sql` | 基础表结构与约束（用户、地域、来源、纹样/DNA、作品/版本、AI 任务、统计、审计等）；面向**空库** | 含 `app_user` 头像列；不建演示账号；不用于已有库重复执行 |
| `002_demo_seed.sql` | 隔离的 `SIMULATED` 演示种子（6 枚样例纹样、演示项目/地域/标签） | **手工、仅限全新丢弃型 DEMO 库**；`migrate` 永不执行；不要导入项目库/生产库 |
| `003_work_sync.sql` | `design_work.pattern_id` 允许为空（多素材构图） | `MODIFY` 幂等；`001` 已为可空 |
| `004_profile.sql` | 为老库补 `app_user.avatar_key`、`avatar_updated_at` | **2026-12-20 兼容修复**：`001` 已包含两列，原写法在全新库报 `Duplicate column`；现通过 `information_schema` 条件加列，可重复执行（MySQL 8.0.16+ 无 `ADD COLUMN IF NOT EXISTS`） |
| `005_extra_patterns.sql` | 4 枚经审核纹样（花篮团花、童帽黄花、枕端折枝花卉 ×2）及其 DNA | **2026-12-20 兼容修复**：原硬编码 `project_id=1/source_id=1`，空库因外键失败；现从既有 `minhe-pillow-flower` 或首个来源/项目动态解析，空库无项目时安全跳过（这 4 枚已包含在 `017` 的 50 枚中）；已有项目库解析结果与原值一致 |
| `007_remember_tokens.sql` | 记住登录令牌（仅存 SHA-256 哈希） | `CREATE TABLE IF NOT EXISTS` |
| `008_community.sql` | 作品 `description`/`published_at`，`work_like`、`work_comment` | 对 `001` 结构增量；`CREATE TABLE IF NOT EXISTS` |
| `009_ai_conversations.sql` | `ai_conversation`、`ai_message` | `CREATE TABLE IF NOT EXISTS` |
| `010_account_security.sql` | 邮箱/密码验证码表（仅存哈希） | `CREATE TABLE IF NOT EXISTS` |
| `011_ai_guest_trial.sql` | 游客 AI 试用设备表 | `CREATE TABLE IF NOT EXISTS` |
| `012_guest_interactions.sql` | 游客点赞/评论改造：重建 `work_like`、`work_comment` 增加游客字段、首次账号提升 ADMIN | 一次性迁移；将旧 `work_like` 数据复制到新表后替换 |
| `013_first_admin.sql` | 已有安装中首个账号提升为 ADMIN（若无 ADMIN） | 一次性；`012` 也含同样提升逻辑 |
| `014_notifications.sql` | 评论 `parent_id` 与 `notification` 表 | `ALTER` + `CREATE TABLE IF NOT EXISTS` |
| `015_comment_threads.sql` | `work_comment.root_id`、`depth` 并回填 | 一次性数据回填 |
| `016_audit_columns.sql` | `app_user`/`pattern`/`data_source`/`ai_task` 的 `updated_at` | 一次性 `ALTER` |
| `017_all_creation_assets.sql` | 幂等补齐 50 枚创作素材的 `pattern` / `pattern_dna` / `current_dna_id`，并核准审核状态 | **2026-12-20 兼容修复**：头部自包含解析/创建策划来源（AHP 36《Mangghuer Embroidery: A Vanishing Tradition》）与「民和土族传统刺绣」项目及地域（`QH`、`QH-MH-FIELD`），再插入 50 枚；已有 `minhe-pillow-flower` 的库直接沿用原项目/来源，不新增重复行；主体 50 枚插入语义不变 |
| `018_site_command_plan.sql` | 站点级 AI 命令计划表 `ai_site_command_plan`（TTL/单次领取） | 幂等，可重复执行 |
| `019_notification_preferences.sql` | 通知类型扩展 `NEW_WORK` 与 `notification_preference` 表 | 幂等，可重复执行 |
| `020_rename_layered_flower.sql` | 将 `minhe-layered-flower` 的 `pattern.name` 从误带的 `sa层瓣花卉` 更正为 `层瓣花卉局部` | 幂等；不修改已应用迁移 `017` 的校验和 |
| `021_ai_message_image.sql` | `ai_message` 增加 `image` 列，保存用户消息附带的压缩缩略图（加密存储；原图不上传） | 可重复执行由迁移记录保证；新库与既有库均可应用 |

> 已应用的迁移文件不要修改（校验和会变，`migrate` 默认拒绝继续）。结构或数据变更请新增 `020_*.sql` 等文件，并遵守“不修改已投产迁移”的约定。

## 3. 全新数据库初始化

推荐直接用迁移工具（自动建库、执行 19 个受管迁移并记录 `schema_migrations`）：

```bash
# Unix / macOS / Git Bash（在仓库根目录执行）
MYSQL_PWD='<admin-password>' ./database/migrate.sh \
  --database qingxiu_dna --host 127.0.0.1 --port 3306 --user qingxiu_migrate --create-database

# Windows PowerShell
$env:MYSQL_PWD='<admin-password>'
.\database\migrate.ps1 -Database qingxiu_dna -DbHost 127.0.0.1 -Port 3306 -User qingxiu_migrate -CreateDatabase
```

也可先看计划再执行（不写库、不建表）：

```bash
./database/migrate.sh --dry-run --create-database --database qingxiu_dna --user qingxiu_migrate
```

预期结果：

- 业务表 26 张 + 元数据表 `schema_migrations` 共 **27 张表**；
- `pattern` 50 行（`APPROVED`）、`pattern_dna` 50 行，`current_dna_id` 全部回填；`data_source` 1 行、`heritage_project` 1 行、`region` 2 行（青海 + 青海·民和）；
- `schema_migrations` 19 行；**`002_demo_seed.sql` 未执行**，库中没有 `peony/lotus/...` 演示素材；
- 若只需要 DEMO 演示数据（不用于项目库）：在**仅执行过 `001_schema.sql` 的全新空库**中手工执行 `mysql ... < database/002_demo_seed.sql`；不要在已执行 `migrate` 的库或生产库上执行 `002`（会与策划来源/项目/ID 冲突并混入 SIMULATED 数据）。

也可以手工按编号执行 SQL（不推荐，会失去 `schema_migrations` 追踪）：

```bash
mysql -h 127.0.0.1 -u qingxiu_migrate -p -e "CREATE DATABASE IF NOT EXISTS qingxiu_dna CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;"
for f in database/0*.sql; do
  case "$f" in *002_demo_seed.sql) continue;; esac
  mysql -h 127.0.0.1 -u qingxiu_migrate -p --default-character-set=utf8mb4 qingxiu_dna < "$f" || break
done
```

## 4. 迁移工具用法

`database/migrate.sh`（bash 3.2+）与 `database/migrate.ps1`（PowerShell 5.1+）行为一致，退出码：`0` 成功/干跑正常，`1` 失败（连接、校验漂移、迁移失败等），`2` 参数错误（仅 `--help` 外的用法错误以 1/2 返回）。

### 4.1 选项对照

| `migrate.sh` | `migrate.ps1` | 说明 |
| --- | --- | --- |
| `--dry-run` | `-DryRun` | 只读打印计划：待应用、已应用、校验漂移；不建库、不建 `schema_migrations`、不备份 |
| `--baseline [--yes]` | `-Baseline [-Yes]` | 把既有迁移文件登记为“已应用”而**不执行 SQL**；非交互环境必须加 `--yes`/`-Yes` |
| `--through FILE` | `-Through FILE` | 配合 baseline，只登记到指定文件（如 `017_all_creation_assets.sql`） |
| `--create-database` | `-CreateDatabase` | 目标库不存在时创建（`utf8mb4` / `utf8mb4_0900_ai_ci`） |
| `--database NAME` | `-Database NAME` | 默认 `qingxiu_dna`（env `MIGRATE_DATABASE`） |
| `--host HOST` / `--port PORT` / `--user USER` | `-DbHost` / `-Port` / `-User` | 默认 `127.0.0.1:3306`、`root`；也可用 `MIGRATE_HOST` / `MIGRATE_PORT` / `MIGRATE_USER` |
| `--socket PATH` | `-Socket PATH` | Unix socket（覆盖 host/port） |
| `--defaults-file FILE` | `-DefaultsFile FILE` | 额外 MySQL 选项文件（`--defaults-extra-file`），适合用 `.my.cnf` 保存凭据 |
| `--backup-dir DIR` | `-BackupDir DIR` | 应用待执行迁移前先用 `mysqldump` 备份到 `DIR/<db>-before-migrate-<UTC时间>.sql[.gz]` |
| `--allow-checksum-mismatch` | `-AllowChecksumMismatch` | 已应用文件被修改时，审阅后接受新校验和并更新记录（默认拒绝） |
| `--list` | `-List` | 离线列出受管文件及 SHA-256，不连接数据库 |
| `-h` / `--help` | `-Help` | 帮助 |

密码输入：`MYSQL_PWD` 环境变量、`--defaults-file`，或交互式提示（`migrate.ps1` 用 `Read-Host -AsSecureString`）。**不要把密码写进命令行、脚本或日志。**

### 4.2 `schema_migrations` 与校验和

```sql
CREATE TABLE schema_migrations (
  filename   VARCHAR(255) NOT NULL PRIMARY KEY,
  checksum   CHAR(64) CHARACTER SET ascii NOT NULL,
  applied_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

- 只记录文件名、SHA-256 与 UTC 应用时间；`applied_at` 用 `UTC_TIMESTAMP(3)` 写入。
- 校验和 = 文件内容去掉 CR（`0x0D`）后的 SHA-256，因此 Windows CRLF 与 Unix LF 检出结果一致。
- 每次运行会检查已记录文件是否与磁盘一致：不一致默认报错并停止（防止悄悄改写已投产迁移）；`--allow-checksum-mismatch` 会更新记录并继续。
- 每个文件成功执行后才写入记录；MySQL DDL 非事务，若迁移中途失败，该文件不会登记，需按备份恢复或人工完成剩余 DDL 后再处理（见 §6）。

## 5. 已有数据库 / 生产库的 baseline 策略

既有数据库（例如当前线上 `qingxiu_dna`，建表于引入 `schema_migrations` 之前）没有迁移记录表。**不要直接跑普通迁移**（会从 `001` 重新执行并因表已存在而失败），应先备份，再确认结构已到哪个文件，然后基线登记：

1. **备份**：`mysqldump --single-transaction --quick --set-gtid-purged=OFF ... qingxiu_dna | gzip > qingxiu_dna-before-baseline-<ts>.sql.gz`（或让 `remote-install` 的首次部署自动备份）。
2. **核对当前状态**：表数量与关键表/列存在（如 `ai_site_command_plan`、`notification_preference`、`pattern` 行数）。结构已包含全部受管迁移时执行完整 baseline；只到某文件时用 `--through`。
3. **登记（不执行 SQL）**：

   ```bash
   MYSQL_PWD='...' ./database/migrate.sh --baseline --yes \
     --database qingxiu_dna --host 127.0.0.1 --user qingxiu_migrate
   # 若线上只到 017：加 --through 017_all_creation_assets.sql，再用普通迁移应用 018/019
   ```

4. **验证**：`--dry-run` 应显示全部 `[SKIP]`；`schema_migrations` 行数正确（当前为 19）；业务数据行数不变。
5. **后续升级**：新增 `020_*.sql` 后直接运行普通迁移（`migrate.sh` 或 `deploy.sh`）。

> `--baseline` 只登记不校验真实结构；用错会把未执行的结构误标为已完成。仅当确认库结构与这些文件一致时使用。通过 `deploy/deploy.sh` 首次对接既有库时，可在 `deploy.env` 设置 `QINGXIU_DB_BASELINE=1`（`remote-install` 会传 `--baseline --yes`），完成后再改回 `0`。全新库保持 `QINGXIU_DB_CREATE=1`、`QINGXIU_DB_BASELINE=0`。

## 6. 备份、恢复与失败处理

### 6.1 备份

```bash
# 结构 + 数据，GTID 安全（MySQL 8.0+），不锁表（InnoDB）
mysqldump -h 127.0.0.1 -P 3306 -u qingxiu_migrate \
  --single-transaction --quick --set-gtid-purged=OFF --no-tablespaces \
  --default-character-set=utf8mb4 qingxiu_dna | gzip > qingxiu_dna-$(date -u +%Y%m%d-%H%M%S).sql.gz
```

- `remote-install.sh` 在每次应用迁移/替换文件前自动备份数据库到 `/opt/qingxiu/backups/pre-<UTC时间>/`，并在 `MANIFEST` 记录 `db_dump=` 路径；若目标库不存在则记录 `db_dump=none`。
- `migrate.sh --backup-dir DIR` 在应用待执行文件前备份（仅当存在待执行迁移且库已存在）。
- 备份包含加密后的 AI 会话密文与用户数据，请按敏感数据保管（权限 600/700）。
- 定期在异机/对象存储保留副本；`QINGXIU_BACKUP_KEEP`（默认 0=不自动清理）可设置仅保留最近 N 个带 `.qingxiu-backup` 标记的备份目录。

### 6.2 恢复（人工、维护窗口）

`remote-rollback.sh` / `deploy.sh --rollback` 只回滚 WAR 与 `server.mjs`，**不会自动恢复数据库**。需要回滚数据时：

```bash
sudo systemctl stop qingxiu qingxiu-ai
gunzip -c /opt/qingxiu/backups/pre-<ts>/qingxiu_dna-before-migrate-<ts>.sql.gz \
  | mysql -h 127.0.0.1 -u <admin> -p qingxiu_dna
sudo systemctl start qingxiu qingxiu-ai
curl -fsS http://127.0.0.1:8080/api/health
```

- 恢复前先备份当前状态；恢复会覆盖当前库（含 `schema_migrations` 表），恢复后 `--dry-run` 应显示与备份时刻一致的状态。
- 若只恢复结构而不是数据，优先从备份导出仅结构或按失败文件的备份点回滚；不要在未知状态下直接重跑会重复执行的 `ALTER`/`INSERT`。

### 6.3 迁移中途失败

MySQL DDL 会隐式提交，无法把单个 SQL 文件放进事务。`migrate` 在某文件失败时不会登记该文件：

1. 查看输出中的 MySQL 错误与失败文件名；
2. 若数据库已部分变更：从备份恢复（推荐），或人工补齐剩余 DDL 后确认无重复数据；
3. 不建议直接修改已应用迁移来“绕过”；确需修复历史文件时，应记录变更并在审阅后使用 `--allow-checksum-mismatch` 或重新基线。

## 7. 2026-12-20 兼容修复与验证记录（当时受管迁移 17 个，现为 19 个）

为让开源全新部署可按 `001` → `019` 一次通过，对三个**既有迁移**做了最小兼容修复（不改变业务语义、不改表/字段定义）：

| 文件 | 原问题（隔离空库实测） | 修复 | 对现有库的影响 |
| --- | --- | --- | --- |
| `004_profile.sql` | `ERROR 1060 Duplicate column name 'avatar_key'`（`001` 已含该列） | 用 `information_schema.columns` + 预处理语句条件加列 | 已有两列时为空操作；老库仍会补列 |
| `005_extra_patterns.sql` | `ERROR 1452` 外键失败（硬编码 `project_id=1/source_id=1`，空库无项目） | 动态解析 `minhe-pillow-flower` 的项目/来源，回退首个项目/来源；无项目时 4 条 `INSERT ... SELECT` 安全跳过；4 枚图案由 `017` 补齐 | 已有策划库解析到原项目/来源（生产为 1/1），行为不变 |
| `017_all_creation_assets.sql` | `ERROR 1048 Column 'project_id' cannot be null`（空库无 `minhe-pillow-flower`） | 头部自包含解析/创建 AHP 36 来源、`QH`/`QH-MH-FIELD` 地域与「民和土族传统刺绣」项目；主体 50 枚插入不变 | 已有 `minhe-pillow-flower` 的库直接复用，不新增重复行；幂等 |

**验证证据**（隔离本地库，测试后已清理；详细日志为本地产物，不随仓库发布）：

- 空库按当时 17 个受管文件顺序执行全部成功；结果 27 张表、50 枚 `APPROVED` 素材、50 条 DNA、`current_dna_id` 50、1 个来源/1 个项目/2 个地域、`schema_migrations` 17 行、无演示素材；
- 空库上重复执行 `004`/`005`/`017` 均成功且行数不变（幂等）；
- 用本地既有库克隆（模拟生产：已有 50 枚、1 来源、1 项目）执行 `004`/`005`/`017`：图案行哈希与来源/项目/地域计数完全不变；
- 演示路径兼容：`001` + `002` 后执行 `005`（`project_id/source_id` 解析为 1/1）与 `017`（补齐其余）成功，共 56 枚（6 枚 SIMULATED + 50 枚 REAL）；
- `migrate.sh` 隔离测试：全新库、幂等、dry-run、漂移拒绝/接受、备份前迁移、baseline（含 `--through 017` 后仅应用 018/019）、密码错误不泄露等 65 项通过；第 66 项为测试脚本自身误把 `mkdir -p` 当成密码参数（已修正断言，非脚本缺陷）；
- `migrate.ps1`（Windows PowerShell 5.1）隔离测试：全新库、dry-run、漂移、备份、baseline、密码安全等 50 项通过；1 项为测试脚本未给全新库传 `-BackupDir` 导致的断言口径差异（`-BackupDir` 下会提示跳过空库备份，已在说明与测试中修正）。

> 说明：以上修复已获 lead 同意；未修改 `001`/`002`/`003`/`007`–`016`/`018`/`019`，未触碰生产库/生产站。
