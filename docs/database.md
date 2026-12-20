# MySQL 数据库设计

可执行结构：[001_schema.sql](../database/001_schema.sql)。演示种子：[002_demo_seed.sql](../database/002_demo_seed.sql)。目标 MySQL 8.0.16+，推荐 8.4；InnoDB / utf8mb4；时间写入 UTC。当前 DAO 接入状态见 [实施计划](../TASKS.md)。

## 实体关系

```mermaid
erDiagram
    APP_USER ||--o{ DESIGN_WORK : owns
    APP_USER ||--o{ AI_TASK : submits
    APP_USER ||--o{ FAVORITE : collects
    APP_USER ||--o{ WORK_LIKE : likes
    REGION o|--o{ REGION : parent
    REGION ||--o{ HERITAGE_PROJECT : locates
    DATA_SOURCE ||--o{ HERITAGE_PROJECT : supports
    HERITAGE_PROJECT ||--o{ PATTERN : includes
    PATTERN ||--o{ PATTERN_DNA : versions
    PATTERN_DNA ||--o{ DNA_TAG : has
    TAG ||--o{ DNA_TAG : classifies
    TAG ||--o{ KNOWLEDGE_RELATION : relates
    PATTERN ||--o{ DESIGN_WORK : inspires
    DESIGN_WORK ||--o{ WORK_VERSION : snapshots
    PATTERN ||--o{ FAVORITE : collected
    DESIGN_WORK ||--o{ WORK_LIKE : liked
    DATA_SOURCE ||--o{ MEDIA_RESOURCE : licenses
    APP_USER o|--o{ AUDIT_LOG : acts
```

图为核心业务关系简图；完整外键及可空性以 SQL 为准。

## 数据字典与边界

| 表 | 关键字段 | 职责与约束 |
| --- | --- | --- |
| `app_user` | public_id、username、password_hash、role、status | 已接真实注册/登录/退出；`username` 可存邮箱或用户名；新密码为 BCrypt cost 12，旧 PBKDF2-SHA256 登录成功后机会式升级；当前无独立 email 列；访客也有隔离身份；不提供默认管理员口令 |
| `region` | parent_id、code、name | 地域树；种子 code 为内部编码，不冒充官方行政区代码 |
| `data_source` | title、source_type、source_url、license_note | 资料出处、许可与获取时间；AI 与样例也是独立来源 |
| `heritage_project` | region_id、category、source_id、review_status | 项目主资料；按地域/分类/审核查询；可逻辑删除 |
| `media_resource` | owner_id、storage_key、mime_type、sha256、width/height | 文件元数据；路径受控；不把 BLOB 图片塞入业务表 |
| `pattern` | project_id、asset_key、current_dna_id、source_type | 纹样素材；当前 DNA 复合外键保证属于同一纹样 |
| `pattern_dna` | pattern_id、dna_version、schema_version、dna_json | 不可变 DNA 分析版本；每个纹样版本号唯一 |
| `tag` | dimension、value | 六维受控标签；维度和值联合唯一 |
| `dna_tag` | dna_id、tag_id、weight | DNA 与可筛选标签多对多；权重为空或在 0–1 范围 |
| `knowledge_relation` | from_tag_id、to_tag_id、relation_type、source_id | 标签关系及其证据；禁止自环；不把共现当文化事实 |
| `ai_task` | owner_id、task_type、status、idempotency_key、result_json | 异步任务、可追溯模型/输出、幂等与重试关联 |
| `design_work` | owner_id、pattern_id、design_json、revision、last_version_no | 登录后作品已接入；`pattern_id` 可空以支持多素材构图；owner + revision 乐观锁；默认 PRIVATE |
| `work_version` | work_id、version_no、design_json、kind、restored_from_id | 不可变快照；保存与恢复在同一事务内追加；恢复必须引用同一作品快照 |
| `favorite` | user_id、pattern_id | 联合主键避免重复收藏 |
| `work_like` | user_id、work_id | 联合主键避免重复点赞 |
| `visit_event` | event_type、source_type、region_id、occurred_at | 可聚合事件；真实/模拟事件按来源分开统计 |
| `audit_log` | actor_id、request_id、action、entity_type/id、detail_json | 敏感操作审计，只存脱敏元数据 |

所有业务 ID 为 BIGINT UNSIGNED；HTTP JSON 统一按字符串传输，避免浏览器大整数精度丢失。审核状态不等于真实性认证；`APPROVED + SIMULATED` 仍是获准展示的样例。

DNA JSON 是版本化原始结构；`dna_tag` 是同一版本的查询投影。写入 DNA、标签与当前指针必须在一个事务内提交；投影不可单独手改后与 JSON 不一致。种子只为首个 DNA 填入全部六维标签以示关系，其余标签投影待导入器按 JSON 生成，不在此阶段声称全库标签检索已完成。

## 设计 JSON 契约

```json
{
  "schemaVersion": 1,
  "patternId": "1",
  "canvas": {"width": 1200, "height": 1200, "background": "#182E43"},
  "rotation": 0,
  "scale": 1,
  "flipX": false,
  "flipY": false,
  "repeat": {"type": "RADIAL", "count": 8},
  "colors": ["#BC5B43", "#C7A46D", "#447B7D"]
}
```

服务层验证 schemaVersion、枚举、有限数值与范围：缩放 0.3–1.8、旋转 0–360、重复 1–16、颜色只能为 HEX；不接收任意 SVG/HTML。高级多对象模型未来升版，不能静默改变 v1 语义。

## 事务与一致性

1. **自动保存**：`UPDATE design_work SET design_json=?, revision=revision+1 WHERE id=? AND owner_id=? AND revision=? AND deleted_at IS NULL`。更新零行时先判定归属/存在，再返回 404 或 409，不能无条件覆盖。
2. **创建快照**：同连接 `BEGIN` → 按作品和 owner `SELECT ... FOR UPDATE` → 核对 revision → 分配 `last_version_no+1` → 写入快照 → 更新当前 JSON、版本计数及 revision → `COMMIT`。禁止 `MAX(version_no)+1` 的无锁竞争。
3. **恢复历史**：锁定当前工作副本，读取 `work_id` 相同的目标历史，插入 `kind=RESTORE` 的新快照并记录来源，再更新副本。原快照不覆盖、不删除；任一步失败全部回滚。
4. **AI 任务**：按 `(owner_id,idempotency_key)` 防重复提交；只有期望的非终态才能更新终态。结果写入 AI 任务不代表文化事实已审核。
5. **作品发表**：作者显式发表时写 `visibility=PUBLIC`、`published_at` 与说明，撤回时恢复 PRIVATE 并清空 published_at；公共查询只认真实发表记录（PUBLIC + published_at + 未删除），不把 `review_status` 当成用户发表按钮。

## 索引与查询口径

- 图鉴通过项目地域索引与纹样分类索引筛选；关键词首版参数化 LIKE，数据量大后才评估全文索引。
- 我的作品索引 `(owner_id,deleted_at,updated_at)`；大列表使用游标分页或限制 OFFSET，pageSize ≤50。
- DNA 标签反向索引 `(tag_id,dna_id)`；分析不同标签交集时按 DNA 版本分组。
- AI 队列 `(status,created_at)`；用户任务 `(owner_id,created_at)`。
- 事件统计按来源 + UTC 时间范围，不能在索引列上先做 DATE 转换再过滤。
- 百分比注明分母；任务成功率只按明确时间窗内终态任务统计，排队/运行中单独列出。

## 迁移与权限

初始 SQL 面向空库，不使用 `IF NOT EXISTS` 隐藏结构漂移。后续新增 `003_*.sql` 等顺序迁移，不修改已投产迁移，不把演示种子用于已有生产库。应用账号只拥有业务 DML；DDL 由独立迁移账号执行。

本轮真实 MySQL 执行结果与限制记录于实施计划；只有验证通过才能标记“建库已验证”。


## 共创展厅迁移 `008_community.sql`（2026-12-10）

已在真实 MySQL `qingxiu_dna` 执行，并在执行前备份 `design_work`。

### `design_work` 增量

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `description` | `VARCHAR(800) NULL` | 作者发表作品时填写的展示文案 |
| `published_at` | `DATETIME(3) NULL` | 实际发表时间；撤回时置 NULL |
| `idx_work_gallery` | `(visibility, published_at, deleted_at)` | 公共展厅按发表时间倒序 |

### `work_like`

- `work_id` + `user_id` 唯一，重复点赞由数据库拒绝。
- 外键指向 `design_work` / `app_user`，删除作品或用户时级联清理。
- 点赞只允许对 `PUBLIC + published_at + 未删除` 的作品执行。

### `work_comment`

- 一级评论，纯文本 `VARCHAR(500)`，不存 HTML。
- 软删除 `deleted_at`；评论列表默认过滤已删除。
- 外键指向作品和用户；索引 `(work_id, created_at)`。
- 当前不做二级回复；需要时新增 `parent_id` 迁移，不能改旧表含义。

### 公开读取口径

`design_work.visibility='PUBLIC' AND published_at IS NOT NULL AND deleted_at IS NULL`。作者撤回后立即退出公共展厅；点赞和评论仍保留在数据库中供作者/审计回溯，但公共接口不再返回该作品。


## AI 会话迁移 `009_ai_conversations.sql`（2026-12-10）

- `ai_conversation`：`user_id`、标题、加密的 `rolling_summary`、`summarized_until`、时间戳。
- `ai_message`：会话外键、`USER/ASSISTANT`、加密正文、时间戳。
- 删除用户时级联删除会话与消息；正文不以明文入库。
- 加密格式和密钥管理见 `docs/ai-architecture.md`；数据库备份只能得到密文。


## 站点 AI 命令计划迁移 `018_site_command_plan.sql`（2026-12-19）

- 新表 `ai_site_command_plan`：`id CHAR(36)` 主键、`owner_id BIGINT UNSIGNED NULL`、`session_hash CHAR(64)`、`run_id`、`route_name`、`target_path`、`plan_json JSON`、`status ENUM('PLANNED','CLAIMED','APPLIED','FAILED','CANCELLED','EXPIRED')`、创建/过期/领取/完成时间、`error`。
- 不建到 `app_user` 的外键：计划是短时执行凭据，不是用户资料；用户删除后的短时计划由 TTL 自然失效，避免删除用户被计划阻塞。
- `session_hash = SHA-256(JSESSIONID)`；不存原始 JSESSIONID。`owner_id` 由活跃 run 的发起者决定，claim/result 时再与当前 Session 严格比对。
- TTL 600 秒；单次 claim 通过 `SELECT ... FOR UPDATE` 原子更新，重复 claim 返回 409，过期返回 410。迁移可重复执行。
- 本地 `qingxiu_dna` 已执行；生产需在发布时由管理员账号应用。

## 通知偏好迁移 `019_notification_preferences.sql`（2026-12-19）

- `notification.type` 枚举扩展为 `COMMENT/LIKE/REPLY/NEW_WORK`；已有行保持有效。
- 新表 `notification_preference(user_id, type, enabled, updated_at)`，主键 `(user_id,type)`，外键 `app_user` 删除时级联清理；账户删除服务也会显式删除。
- 默认值由 `NotificationService` 提供：`COMMENT/REPLY/LIKE` 开，`NEW_WORK` 关闭；缺失行视为默认，只有保存偏好时写入显式行。
- 新作品通知仅在作品真实从非 `PUBLIC` 进入 `PUBLIC` 时产生；接收者限定为启用 `NEW_WORK` 的活跃非游客用户，排除作者。通知写入失败不阻断发布事务。
- 本迁移对 `notification` 的 `ALTER` 与 `CREATE TABLE IF NOT EXISTS` 可重复执行；本地 `qingxiu_dna` 已执行，生产需发布时应用。
## 数据库架构审计

核心实体关系、3NF/关联表取舍、审计字段、索引命中路径、并发一致性与迁移例外见 [数据库架构与演进说明](database-design.md)。
