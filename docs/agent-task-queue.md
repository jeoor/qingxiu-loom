# 站点级 AI 任务队列设计（Agent Task Queue）

状态：设计草案（2026-12-25），尚未实现。本文提出把当前“单目标路由、单次短计划”的站点命令扩展为跨页面、可恢复、由服务端持久化的全局任务队列。

## 1. 当前限制

当前 `SiteCommandService` / §15 的计划模型是：

```text
一次 Agent run
  → submit_site_plan(route, actions≤8, reason)
  → Java 写入 ai_site_command_plan
  → 浏览器在目标页 claim，确认后逐条执行，回报 APPLIED/FAILED/CANCELLED
```

它能完成单页内的原子操作，但不适合“清空画布 → 添加纹样 → 保存 → 发布 → 评论”：

- 计划只有**一个目标 route**，不能把跨页面步骤串成一次任务；
- 浏览器用 `sessionStorage` 的 `qingxiu:site-plan-pending` 传递计划，页面刷新/多标签/离开后容易丢失上下文；
- 一个计划一次 claim，无法在中途失败后恢复、重试或继续后续步骤；
- 后续步骤需要的 `workId`、`commentId` 等结果没有统一的输出传递机制；
- 用户确认、权限、幂等、租约和全局进度无法在一个地方管理。

## 2. 目标与非目标

目标：

- 用服务端持久化的 **Task → Step → Action** 取代单页短计划作为多步流程的执行真相；
- AI 只提交经过白名单校验的组合任务，不能直接执行脚本、操作 DOM 或绕过权限；
- 浏览器在任意页面挂载全局 Worker，按步骤导航、确认、执行、上报；刷新和多标签后可恢复；
- 保留现有 action handler、确认策略、归属校验与 Java 事务；所有写操作仍由服务端授权；
- 输出引用（例如 `save_design` 返回的 `workId`）可被后续步骤消费；
- 默认失败即停，绝不允许“发布失败后仍去评论”。

非目标：不在服务器执行浏览器 DOM；不允许 AI 生成任意 URL/JS/SQL；不做跨用户共享队列；不把公共发布/评论变成无需确认的后台任务。

## 3. 核心模型

```text
Task（用户目标/一次提交）
  ├─ goal / principal / confirmPolicy / status / lease
  └─ steps[stepNo]
       ├─ route（studio / works / community ...）
       ├─ actions[]（复用 SiteCommandService 白名单）
       ├─ outputs / refs（步骤结果引用）
       ├─ status / attempt / error
       └─ result
```

### 3.1 三个边界

- **Task**：跨页面的业务流程，例如“清空、创作、保存、发布、评论”。
- **Step**：一组同一 route 内、顺序执行的 actions；一步完成才能进入下一步。
- **Action**：现有 `SiteCommandService` 白名单动作及页面 handler；本文不改变它们的业务语义。
- **Attempt**：某一步的一次领取/执行尝试，带租约和幂等标识。
- **Output**：步骤产生的受控结果字段，例如 `workId`、`title`、`commentId`；后续步骤通过引用使用。

### 3.2 状态机

```text
Task:
  QUEUED → WAITING_CONFIRM → RUNNING → DONE
     │            │              ├→ FAILED
     │            └→ CANCELLED   ├→ PAUSED
     └───────────────────────────┴→ EXPIRED

Step:
  PENDING → READY → RUNNING → APPLIED
                │        ├→ FAILED
                │        └→ CANCELLED
                └→ WAITING_CONFIRM（confirmPolicy=step 时）
```

- 默认 `confirmPolicy=task`：用户一次性确认整个任务的步骤、目标对象和公开发布/评论内容；
- `confirmPolicy=step` 用于需要逐步确认的高风险任务；
- 任何步骤 `FAILED`/`CANCELLED` 默认停止任务，后续步骤保持 `PENDING`，不能继续发布或评论；
- 任务确认后若步骤参数被修改，`approvalHash` 失效，必须重新确认。

## 4. 服务端数据模型

建议新增迁移 `022_site_task_queue.sql`；保留 `ai_site_command_plan` 作为单步兼容路径。

```sql
CREATE TABLE ai_site_task (
  id CHAR(36) PRIMARY KEY,
  owner_id BIGINT UNSIGNED NULL,          -- 登录用户
  device_hash CHAR(64) NULL,              -- 游客主体
  session_hash CHAR(64) NOT NULL,
  conversation_id BIGINT UNSIGNED NULL,
  run_id CHAR(36) NOT NULL,
  goal VARCHAR(600) NOT NULL,
  confirm_policy ENUM('task','step') NOT NULL DEFAULT 'task',
  status ENUM('QUEUED','WAITING_CONFIRM','RUNNING','PAUSED','DONE','FAILED','CANCELLED','EXPIRED') NOT NULL,
  approval_hash CHAR(64) NULL,
  approved_at DATETIME(3) NULL,
  current_step SMALLINT UNSIGNED NOT NULL DEFAULT 0,
  lease_owner VARCHAR(80) NULL,           -- tab/worker instance id
  lease_until DATETIME(3) NULL,
  expires_at DATETIME(3) NOT NULL,
  created_at DATETIME(3) NOT NULL,
  updated_at DATETIME(3) NOT NULL,
  finished_at DATETIME(3) NULL,
  error VARCHAR(300) NULL
);

CREATE TABLE ai_site_task_step (
  task_id CHAR(36) NOT NULL,
  step_no SMALLINT UNSIGNED NOT NULL,
  route_name VARCHAR(32) NOT NULL,
  target_path VARCHAR(600) NOT NULL,
  actions_json JSON NOT NULL,
  output_bindings_json JSON NULL,
  requires_confirmation TINYINT(1) NOT NULL DEFAULT 0,
  status ENUM('PENDING','READY','RUNNING','WAITING_CONFIRM','APPLIED','FAILED','CANCELLED','SKIPPED') NOT NULL,
  attempt INT UNSIGNED NOT NULL DEFAULT 0,
  result_json JSON NULL,
  error VARCHAR(300) NULL,
  started_at DATETIME(3) NULL,
  finished_at DATETIME(3) NULL,
  PRIMARY KEY (task_id, step_no)
);
```

`actions_json` 存 canonical actions，不含 AI 自由文本；`output_bindings_json` 只存受控的步骤输出引用，例如 `{"workId":"$steps.save.workId"}`，不允许任意表达式。

## 5. 执行流程

```text
用户：清空画布，然后随便做点什么，并发布然后自己评论
  ↓
AI：检索/提案 → submit_site_task(steps)
  ↓
Java：逐 step 复用 SiteCommandService 校验；写入 ai_site_task/step
  ↓
浏览器全局 Worker：显示任务确认单（步骤 + 公开内容）
  ↓ 用户确认（一个任务级确认）
对每个 step：
  claim-next（原子租约）→ 当前 route 匹配则执行 handler
  route 不匹配则导航 → 到达后继续 claim/执行
  handler 返回 outputs → 服务端 resolve 下一步 $ref
  APPLIED → 下一步；FAILED/CANCELLED → 停止并保留原因
  ↓
DONE / FAILED / CANCELLED；全局任务条显示结果
```

示例步骤：

```text
step 0  studio   studio.clear_canvas
step 1  studio   studio.apply_proposal（AI 已生成的受控设计提案）
step 2  studio   studio.save_design → outputs.workId
step 3  works    works.publish(workId=$steps.2.workId) → outputs.workId
step 4  community community.comment(workId=$steps.3.workId, body="...")
```

`studio.clear_canvas` 是建议新增的显式白名单动作；若暂不新增，可用 `studio.apply_proposal` 的受控 `clear` 操作表达，但不应让 AI 传入任意 DOM 指令。“随便做点什么”必须先在现有已核验素材和提案工具中形成具体 proposal，再提交任务。

## 6. API 契约

内部 AI 工具（Node → Java，HMAC + 活跃 run）：

- `POST /internal/agent/tools/site-task`：提交 canonical task；返回 `taskId`、步骤摘要、`approvalHash`；
- `GET /internal/agent/tools/site-task/{id}`：只读查询任务状态，供 AI 解释失败/继续对话。

浏览器 API（登录/游客主体 + CSRF）：

- `GET /api/agent/tasks/active`：当前主体可执行的排队/运行任务；
- `POST /api/agent/tasks/{id}/confirm`：记录任务级确认；需要 `approvalHash`，返回可执行状态；
- `POST /api/agent/tasks/{id}/claim-next`：原子领取下一步，返回 `attemptId`、route、canonical actions；并发领取只有一个成功；
- `POST /api/agent/tasks/{id}/steps/{stepNo}/result`：仅当前租约 + attempt 可上报 `APPLIED/FAILED/CANCELLED`、`outputs`、错误；
- `POST /api/agent/tasks/{id}/heartbeat`：租约续期；
- `POST /api/agent/tasks/{id}/cancel`、`/pause`、`/resume`、`/retry`：显式生命周期控制。

旧 `/api/agent/plans/{id}/claim|result` 保留兼容；单 route 计划可视为只有一个 step 的旧协议，不强制迁移既有调用方。

## 7. 浏览器全局 Worker 与界面

- `site.js` 每个页面都初始化 `site-task-worker.js`；它从 `/api/agent/tasks/active` 恢复任务，而不是只从 `sessionStorage` 读取；
- `sessionStorage` 只保存 `taskId` 这个“提示”，页面刷新/返回后以服务端任务状态为准；
- 一个主体同时只有一个执行租约；其他标签页显示“另一个标签页正在执行”，租约过期后自动接管；
- Worker 只调用 `registerPageActions` 已注册的 handler；每页仍可独立注册自己的动作，不把页面逻辑搬到服务端；
- 新增全站任务条/胶囊（位于页头或右下角）：`AI 任务 2/5 · 保存 → 发布 → 评论`，支持暂停、取消、重试；完成/失败有明确状态；
- 任务确认单一次性列出所有步骤，清空、发布、评论等副作用用朱红/醒目提示；用户取消则不创建任何执行效应；
- 保留 `pageshow`/`pagehide` 清理，确保 BFCache 恢复时不会重复执行或弹回。

## 8. 安全、幂等与恢复

- 动作仍由 `SiteCommandService` 白名单校验；每个 step 的 route/action/参数/对象归属在提交时和领取时双重校验；
- 步骤输出只允许读取白名单字段（如 `workId`、`commentId`），不允许模板字符串、SQL、JS、DOM 选择器；
- 发布/评论/保存等写动作携带 `idempotencyKey = taskId + stepNo`；重复上报、租约过期后的旧 attempt 不能重复写入；
- 租约默认 30 秒、心跳续期；失联后新 Worker 领取同一 `stepNo` 的下一 attempt，旧 attempt 结果被拒绝；
- 任务默认 30 分钟过期，过期后不执行，不自动发布；确认后修改步骤必须重新确认；
- `requiresAuth` 步骤遇游客时任务进入 `PAUSED/AUTH_REQUIRED`，登录后由服务端重新校验主体再继续；
- 任务、步骤与结果写审计日志，日志不存图片字节或密钥；AI 只能看到任务摘要和受控结果。

## 9. 兼容与分期实现

第一阶段（先跑通）：

1. 迁移 task/step 表；把 `SiteCommandService` 的单 route 校验抽成可复用 canonical step validator；
2. 新增 `submit_site_task` / task API；浏览器 Worker 支持单页多步、任务级确认、claim/result/lease；
3. 增加全局任务条；保留旧 `submit_site_plan` 和 `ai_site_command_plan` 作为一 step 兼容路径。

第二阶段（跨页面与传递）：

4. 支持 route 改变时自动导航、`pageshow` 恢复、多标签租约；
5. 增加步骤 outputs 与 `$steps.n.field` 引用，打通“保存 → 发布 → 评论”；
6. 增加 `studio.clear_canvas` 等显式动作和任务级确认单。

第三阶段（可靠性与体验）：

7. 幂等键、失败重试、暂停/恢复、过期清理、审计和可观测指标；
8. Node/Pi 工具与提示词切换到 `submit_site_task`，`submit_answer` 只说明“已创建任务”，不假称已执行；
9. 真实浏览器验收：跨页链路、刷新恢复、双标签竞争、拒绝确认、发布失败不评论、重复执行不重复写入。

## 10. 验收清单

- 单页多步和跨页（studio → works → community）链路可完成；
- 未确认不产生任何写操作；确认后只执行一次；
- 中途关闭/刷新页面可恢复；第二标签页不能并行执行同一步；
- `works.publish` 失败时 `community.comment` 不执行；
- 任务取消/过期/租约丢失不会留下后台写操作；
- 旧 `submit_site_plan` 单步流程不回归；识别、图床、普通页面行为不受影响。
