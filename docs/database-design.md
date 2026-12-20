# 数据库架构与演进说明

本文按“结构清晰、读写均衡、防御脏数据、平滑演进”审计当前 `qingxiu_dna`。可执行结构仍以 `database/` 下的 SQL 为准；本文说明建模取舍、索引路径和例外。

> 本文的容量与计数示例（如“27 个素材”）是 2026-12-10 前后的测量口径；当前活动素材数、社区数据量和容量证据以 [TASKS.md](../TASKS.md) 与 [容量文档](capacity.md) 为准。

## 1. 领域与实体关系

```mermaid
erDiagram
  app_user ||--o{ design_work : owns
  design_work ||--o{ work_version : versions
  design_work ||--o{ work_comment : has
  app_user ||--o{ work_comment : writes
  work_comment ||--o{ work_comment : replies
  app_user ||--o{ work_like : likes
  design_work ||--o{ work_like : liked_by
  app_user ||--o{ notification : receives
  design_work ||--o{ notification : about
  work_comment ||--o{ notification : references
  app_user ||--o{ ai_conversation : owns
  ai_conversation ||--o{ ai_message : contains
  heritage_project ||--o{ pattern : contains
  pattern ||--o{ pattern_dna : versions
  pattern_dna ||--o{ dna_tag : tagged
  tag ||--o{ dna_tag : labels
```

### 核心表职责

| 表 | 职责 | 关系 |
| --- | --- | --- |
| `app_user` | 账户、角色、状态、资料 | 1:N 作品/评论/点赞/会话 |
| `design_work` | 当前作品工作副本 | 1:N 版本、评论、点赞、通知 |
| `work_version` | 不可变设计快照 | N:1 作品 |
| `work_comment` | 评论树，`parent_id + root_id + depth` | 自引用 1:N；N:1 用户/作品 |
| `work_like` | 用户/游客点赞关联 | N:M 用户↔作品；唯一约束防重复 |
| `notification` | 评论、回复、点赞通知 | N:1 接收者/触发者/作品/评论 |
| `ai_conversation` / `ai_message` | 加密对话与消息 | 1:N |
| `pattern` / `pattern_dna` / `tag` / `dna_tag` | 纹样、DNA 版本、标签 N:M | 3NF + 关联表 |

## 2. 规范符合性与项目取舍

| 规范 | 当前决定 |
| --- | --- |
| 独立代理主键 | 业务表均有 `BIGINT UNSIGNED AUTO_INCREMENT`；`work_like` 已从复合主键改为独立 `id` |
| N:M 用中间表 | `work_like`、`favorite`、`dna_tag` 均为独立关联表，不在字段拼 ID |
| 3NF | 核心事实单表维护；作品当前副本与不可变版本分离 |
| 冷热分离 | 作品列表不读取 `work_version.design_json`；版本按需加载 |
| 树形评论 | `parent_id + root_id + depth`；应用层限制深度 12，避免无限递归 |
| `updated_at` | 可变业务表补齐；不可变事件/快照表不强加 |
| 软删除 | 作品、评论、用户使用 `deleted_at`；版本/点赞/通知不软删 |
| 外键 | 保留物理外键，项目规模小、强一致优先；高并发阶段再评估应用层兜底 |
| 状态字段 | 现有 `ENUM` 保留，低基数且 DB 已约束；未来扩展多语言/工作流时再迁移 `TINYINT` + 字典表 |
| `NULL` | 只用于真实可选语义：游客 `user_id`、根评论 `parent_id`、未发表 `published_at`、头像 |

### 明确的例外

1. **纯关联表** `favorite`、`dna_tag` 使用复合主键。它们没有独立属性，独立代理键不会被查询使用；复合键本身就是防重复约束。
2. **不可变表** `work_version`、`work_like`、`ai_message`、`visit_event`、`audit_log` 不添加 `updated_at`；它们没有“最后更新”业务事实。
3. **通知** 用 `read_at` 表达状态变化，不再重复 `updated_at`。
4. **安全生命周期表** `remember_token`、`account_verification` 用 `expires_at`/`used_at` 表达状态，不强行套更新时间。

## 3. 本轮 DDL（已执行）

只补可编辑主表的审计字段，不重写已有表：

```sql
ALTER TABLE app_user
  ADD COLUMN updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
    ON UPDATE CURRENT_TIMESTAMP(3) AFTER created_at;

ALTER TABLE pattern
  ADD COLUMN updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
    ON UPDATE CURRENT_TIMESTAMP(3) AFTER created_at;

ALTER TABLE data_source
  ADD COLUMN updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
    ON UPDATE CURRENT_TIMESTAMP(3) AFTER created_at;

ALTER TABLE ai_task
  ADD COLUMN updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
    ON UPDATE CURRENT_TIMESTAMP(3) AFTER created_at;
```

对应迁移：[016_audit_columns.sql](../database/016_audit_columns.sql)。

## 4. 索引与查询路径

| 查询 | 索引 | 说明 |
| --- | --- | --- |
| 公共展厅按发表时间分页 | `idx_work_gallery(visibility,published_at,deleted_at)` | 等值列在前，排序/范围列在后 |
| 作者作品列表 | `idx_work_owner(owner_id,deleted_at,updated_at)` | 归属过滤 + 最近更新排序 |
| 作品评论 | `idx_comment_work(work_id,created_at)` | 按作品读取评论，再过滤 `deleted_at` |
| 评论树根 | `idx_comment_root(root_id,created_at)` | 根评论及其子回复聚合 |
| 通知未读 | `idx_notification_user(user_id,read_at,id)` | 覆盖未读计数和最近通知 |
| 用户 AI 会话 | `idx_ai_conversation_user(user_id,updated_at)` | 最近会话优先 |
| AI 消息 | `idx_ai_message_conversation(conversation_id,id)` | 会话内按时间读取 |
| 点赞查重 | `uk_work_like_user(work_id,user_id)`、`uk_work_like_guest(work_id,guest_hash)` | 唯一约束直接防重复 |

不为“可能查询”的字段继续加索引。当前个别表索引数超过 5（如 `design_work` 6 个），先保留查询需要的路径，等真实慢查询证据再合并/删除；不以数字为唯一目标。

## 5. 并发与一致性

- **点赞**：先删除/插入，唯一键兜底；游客用 `guest_hash`，登录用 `user_id`，两者不混用。
- **作品保存**：`owner_id + revision` 校验；版本快照与工作副本同事务写入。
- **评论树**：父评论必须属于同一作品且未删除；插入在事务内计算 `root_id/depth`；父评论删除时由 `parent_id` 外键级联。
- **通知**：评论/回复提交成功后再写通知，避免回滚主内容却留下通知。
- **AI 对话**：消息按会话归属读取，正文和摘要加密；不存在跨用户读取路径。
- **计数**：当前使用 `COUNT(*)` 子查询；在 27 个素材、少量公开作品规模下可接受。若评论/点赞增长，再引入带版本号的计数器表，不直接在主表盲目冗余。

## 6. 演进顺序

1. 应用 `016_audit_columns.sql`（已执行）。
2. 用真实慢查询日志验证 `idx_work_gallery`、`idx_comment_root`，不提前合并索引。
3. 若评论量增长：增加 `work_comment` 的 `(work_id,deleted_at,created_at)` 覆盖索引，或引入只读计数器。
4. 若状态机需要运营配置：把 `ENUM` 迁移为 `TINYINT` + 枚举字典，而不是继续加 ENUM 值。
5. 若并发写升高：先压测，再决定是否移除物理外键、改应用层引用校验；当前不提前牺牲一致性。
