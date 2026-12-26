# API 契约与实现边界

API 相对 JSP 注入的应用上下文寻址，支持根路径或 `/qingxiu/`。写请求校验 Session 中的 CSRF token；JSON 使用 UTF-8。

## 当前 Demo 接口

| 方法与路径 | 行为 |
| --- | --- |
| `GET /api/session` | 创建/读取演示会话，返回 csrfToken、storage、workStorage、deepseekConfigured、instanceId |
| `GET /api/health` | 启动脚本健康检查；storage 可为 DEMO / MYSQL / MYSQL_UNAVAILABLE；另含 `recognition`（索引/模型状态、degraded、失败清单）与 `agentQueue`（线程/队列/容量/拒绝策略）诊断 |
| `GET /api/catalog` | 返回 50 枚创作素材的统一 DTO（`CURATED_LOCAL` 快照，含 `catalogVersion`、project/asset/sourceIds/license/sampleType/sourceType/referenceImage/displayImage/attribution/dna 等）；JSP/REST/Agent/识别同源 |
| `GET /api/workbench` | 数字共创工作台的 50 枚当前 AI/展示复绘素材与名称、分类、来源说明 |
| `GET /api/presence` | 返回最近 2 分钟活跃的浏览器页面 Session 数，`{active}`；不创建新 Session，不统计 Headless/API 探测 |
| `POST /api/recognize` | 图样感知哈希识别；请求 `{hash}`，返回候选与匹配详情；不是视觉大模型 |

`POST /api/ai/explain` 已下线：携带合法 CSRF 时返回 `410` 与 `code: AI_LEGACY_REMOVED`（缺少/错误 CSRF 仍由 `SecurityFilter` 返回 `403 CSRF_INVALID`），请改用统一 Agent 接口 `/api/agent/runs`（见下）。这保证模型调用只发生在一处，并继承游客试用、限流、审计与日志。

`catalog` 返回 `{source:"CURATED_LOCAL",catalogVersion,items:[...]}`，每个 item 都带 `id/name/category/project/asset/description/region/sourceIds/sourceCount/sourceType/sampleType/sampleLabel/license/editable/image/displayImage/referenceImage/attribution/originFigure/originPage/dna/pixelWidth/pixelHeight`。JSP 图鉴、REST、Agent 工具和识别索引读取同一份 curated 快照；数字共创工坊通过 `/api/workbench` 获取同一集合的创作素材及来源说明（16 枚保留原图局部对照，34 枚由研究图版 AI 提取重绘）。MySQL `pattern` 表当前是后台审核投影，暂不作为活动目录；迁移需先补 provenance/display 字段并用同一 `CatalogRepository`/DTO 契约验证，详见 [架构 §4.1](architecture.md#41-目录事实源与迁移边界2026-12-25)。`pattern-evidence.json` 的文献记录没有可编辑原图，不计作素材。旧 SQL 种子仍是隔离的 SIMULATED 测试数据，未导入项目库。登录后作品与版本通过 `/api/works` 保存到 MySQL；未登录仍由浏览器本地保存。正式 Java 业务仍需重新执行来源准入校验，不能依赖浏览器门禁。

## 视觉检查后的目标接口

| 业务 | 目标契约 |
| --- | --- |
| 身份 | `/api/auth/register`、`login`、`logout`、`me`；服务端角色校验 |
| 图鉴 | `/api/patterns` 支持 category / regionId / q / page / pageSize；`/{id}/dna` 返回有来源的六维结果 |
| 上传 | `POST /api/media`，multipart，校验文件体积、文件头与解码像素 |
| Agent 任务 | 首版 `POST /api/agent/runs` + GET 轮询 + cancel（见下节）；不使用 `/api/ai/tasks` 的第二套协议 |
| 作品 | `POST /api/works`；`PUT /api/works/{id}` 带 expectedRevision；归属错误 404，冲突 409 |
| 版本 | `POST /api/works/{id}/versions` 创建不可变快照；`POST /api/works/{id}/restore` 带 versionId / expectedRevision，恢复新增版本 |
| 统计 | `GET /api/analytics`，返回 KPI、类别、地域、DNA 维度覆盖、色彩频次、取样方式、来源素材数和类别×维度矩阵；没有虚构时间序列或访问量 |
| 后台 | `/api/admin/*`，先后端验证 ADMIN，再执行业务与审计 |

### 纹样识别

| 方法与路径 | 行为 |
| --- | --- |
| `POST /api/recognize` | Body `{thumb?: "data:image/jpeg;base64,..." 或纯 base64, hash?: 16位hex}`；同时提供时优先 `thumb`；CSRF 由 SecurityFilter 校验；无匹配返回 `{matches:[], relation:"UNKNOWN", engine}`；错误：`BAD_HASH`/`BAD_IMAGE` 400、`IMAGE_TOO_LARGE`/请求过大 413、`RECOGNIZE_UNAVAILABLE` 503 |

- 新版路径：浏览器压缩为最长边 384px JPEG 缩略图（`#F7F5EF` 纸色底），内存解码、识别、丢弃；不落盘、不写库、不用于训练。客户端生成 384px；服务端限制 `thumb` 解码后 ≤180KB、边长 8–2048px、总像素 ≤4,194,304，并在 `ImageIO.read` 分配像素前先用 `ImageReader` 校验头部尺寸；识别接口单独 4 并发许可，等待 500ms 仍不可用返回 429 `RECOGNIZE_BUSY`。
- 可选 `mode`：`auto`（默认，先尝试固定角度快速通道，不确定时回退完整链路）、`icon`（同 auto，明确面向固定角度图标）、`photo`（强制完整链路）；非法值 400 `BAD_MODE`。快速通道只用原方向 63-bit pHash + 64-bit dHash + 4×4×4 Lab 颜色 + 12-bin 方向，分数过阈值且颜色/哈希硬门槛和候选间隔满足时返回 `EXACT`、`engine:"icon-fast-v1"`、`evidence.fastPath=true`；否则回退，不产生错误 EXACT。快速通道未命中时，`auto`/`icon`/`photo` 都可使用可选 tiny CNN（`__unknown__` 直接无匹配；已知类在 `icon` 模式跳过几何链，其余模式仍优先采用几何结果）；CNN 成为最终匹配时顶层 `engine:"tiny-cnn-v2"`、`cnnPath:true`。`photo` 路径的 `engine` 仍按实际模型为 `local+global+orb-lite+fusion-v1`、`tiny-cnn-v2` 或降级值。
- 带图提问时：同一缩略图（`data:image/jpeg;base64,...`）随 `POST /api/agent/runs` 的 `image` 字段发送；Java 校验（jpeg/png/webp、≤160KB）后转发 Node 并作为 `PromptOptions.images` 交给支持图像输入的 `deepseek-flash`；登录用户消息的缩略图加密存入 `ai_message.image`（迁移 021），历史消息接口在 `image` 字段返回；游客仅当前会话显示。原图仍不上传。
- 识别：全局通道用 Lab 颜色直方图 + 梯度方向直方图（8 个旋转/镜像粗变体，按颜色/方向排序取 Top-8；pHash 保留为融合特征）；局部通道用 5 尺度、最多 500 个 ORB-lite 关键点（FAST 候选 + 5×5 Harris 响应排序）描述子扫描全库（Hamming ≤70、ratio 0.86、每参考关键点最多一票，取 Top-8 且至少 3 票）；两通道按素材去重合并后做 ORB-lite（Lowe ratio 0.78 + 互近邻回退）与两点 RANSAC 相似变换（360–800 次、置信度 0.995 自适应），再用 10 维逻辑回归融合和几何/局部支持门槛判定。快速通道未命中时可另用本地训练的 51 类 tiny CNN（`recognition-cnn.json`，64×64，纯 Java 推理）：`__unknown__` 直接无匹配，已知类候选与几何链并存时几何结果优先；CNN 最终命中时 `engine:"tiny-cnn-v2"`、`cnnPath:true`，`evidence` 增加 `model:"tiny-cnn-v2"`、`cnnProb`、`cnnMargin`。每条查询最多一个 EXACT；返回 `matches[]` 含 `relation`（`EXACT/SIMILAR`）、`confidence`、`evidence`（matches/inliers/inlierRatio/coverage/queryCoverage/meanError/meanDistance/localSupport/geomValid/modelScore/model/matchMode/demotedFromExact/matchedQueryRegion/matchedReferenceRegion；区域为 x/y/width/height/area 归一化外接框），顶层 `relation` 与 `engine`（按实际加载模型生成：`local+global+orb-lite+fusion-v1`、`tiny-cnn-v2`，或降级时的 `local+global+orb-lite+deterministic-fusion-v1`）以及 `recognition` 诊断对象（`engine/model/modelState/cacheVersion/indexedAssets/totalAssets/warmed/degraded/failures/warnings`）。识别响应另有 `cnnPath`、`cnnRejected`、`recognitionDegraded`。模型缺失/非法与素材读取失败会在识别响应、`/api/health` 和日志中同时暴露，不再静默跳过；索引缓存以目录内容 hash 为版本，目录变更自动重建。
- 旧版兼容：仅 `hash` 时走 9×8 dHash 汉明 ≤14 Top-3，`engine:"legacy-dhash"`，`relation:"LEGACY_HASH"`；匹配项保留原字段。接口不保存用户原图；识别结果只是 AI 的文本线索。

站长用户管理接口（每次请求重新校验 ADMIN，POST 需 CSRF）：

- `POST /api/admin/users/{id}/status`，Body `{status:"ACTIVE"|"DISABLED"}`；不能停用当前站长；成功后撤销目标记住登录令牌。
- `POST /api/admin/users/{id}/role`，Body `{role:"USER"|"ADMIN"}`；事务内 `FOR UPDATE` 锁定目标，不能修改当前站长自己的角色，降级管理员时校验至少保留一名启用管理员；成功后撤销目标记住登录令牌并返回 `{ok:true, role}`；角色只能为 `USER` / `ADMIN`。
- 失败：未登录/非管理员 401/403；目标不存在 404；本人角色/非法角色/最后一个管理员 400（`CANNOT_CHANGE_OWN_ROLE` / `BAD_ROLE` / `LAST_ADMIN`）；数据库不可用 503。
Pi 服务已在本机回环运行，由 Tomcat 代理；浏览器不持有模型密钥或直接调用 Agent 内部接口。

### 首版只读 Agent 接口（已实现 2026-12-07）

细节见 [Agent 架构 8](ai-architecture.md#8-首版只读-agent2026-12-07已实现)。公共接口要求 Session 归属、CSRF、`Cache-Control: no-store`：

| 方法与路径 | 行为 |
| --- | --- |
| `POST /api/agent/runs` | 校验问题 1–600 字；可选 `conversationId`、`patternId`、最多 8 个 `assetIds`、受控 `design`、`page`/`pageLabel`、`image`（data URL，jpeg/png/webp，≤160KB 缩略图）；202 返回 `runId`；未配置 503 `AGENT_NOT_CONFIGURED`；繁忙 429；图片过大/非法 400 `BAD_IMAGE` |
| `GET /api/agent/runs/{runId}` | 只返回当前 Session 的运行；含 `status`、`result`、`error`、`toolTrace`；非本人 404 |
| `GET /api/agent/runs/{runId}/stream` | EventSource/SSE；事件 `status`、`tool`、`delta`、`done`；只返回当前 Session；断线后轮询兜底 |
| `POST /api/agent/runs/{runId}/cancel` | 取消运行；202；已终态 409 |
| `GET /api/session` | 增加 `agentEnabled`、`agentModel`，不返回密钥；未配置时为 false |
| `GET /api/agent/config` | 返回 `enabled` 与模型名；不返回密钥 |
| `GET /api/agent/conversations` | 登录用户的历史会话，最多 30 条；不含其他用户数据 |
| `POST /api/agent/conversations` | 登录用户新建“资料对话”；返回会话对象 |
| `GET /api/agent/conversations/{id}` | 登录用户读取会话与最近 200 条消息；归属错误 404 |
| `GET /api/agent/trial` | 当前设备是否还有一次游客 AI 试用；不返回模型密钥 |

会话的 `title` 字段在首次助手回答后由 AI 自动生成并更新；默认标题只在仍有默认值时被替换，生成失败时保留默认标题。读取会话列表/详情时不会返回其他用户的会话标题。

AI 运行结果包含 `answer`、`claims`、`unknowns`、`patterns`、`suggestions`；需要页面或动作时附带 Java 校验后的 canonical `plan`（旧 `action` 仍在兼容字段中但当前恒为 null）。`suggestions` 是 AI 停下来向用户确认/选择时的可点击选项，恒为对象数组 `[{label,prompt}]`（无选项时为 `[]`；Node 兼容字符串输入并归一化）：`label` 是短标签，按钮内同时直接显示 `prompt` 中 label 之后的具体内容（完整草稿/候选说明，不截断），点击后由前端把自包含的 `prompt` 作为下一条用户消息发送；`prompt === label` 的简单选项只显示短按钮；普通回答为空。选项仅服务当前作答，不替代 `submit_site_plan`/确认弹层，也不作为服务端历史消息持久化。纹样链接使用 `assetId`，不使用 MySQL 数字主键。内部接口仅供 ai-service 回环调用：`POST /internal/agent/tools/sources`、`assets`、`dna`、`site-capabilities`、`site-plan`，使用 `X-Agent-Run` 与 HMAC-SHA256 `X-Agent-Signature`（时间戳 ±60 秒）；不向公网暴露。工具结果上限 32 KB，只含业务 ID 与登记资料，不返回密钥、堆栈或其他用户数据。

### 规划中的视觉/创作接口（未实现）

统一架构见 [AI 架构 §9](ai-architecture.md#9-统一创作-agent-架构2026-12-07-设计)。以下接口尚未实现，不能计入当前验收：

| 方法与路径 | 计划行为 |
| --- | --- |
| `POST /api/ai/observe` | `multipart/form-data` 上传 JPG/PNG/WebP；Java 校验文件头、尺寸、5 MB 上限；调用视觉服务，返回受控类型、可见特征、`unknowns`、候选素材；不返回民族/地域/寓意结论 |
| `POST /api/agent/runs`（`mode=design`） | 一句话生成设计；工具读取素材/DNA/布局约束，返回 `DesignProposal`；不直接改画布 |
| `GET /api/agent/proposals/{id}` | 返回已校验 proposal 和来源；归属错误 404 |
| `POST /api/design/proposals/{id}/apply` | 未来服务端作品保存后使用；校验 owner/revision，在事务内写入，冲突 409 |

## 站点级 AI 命令计划（2026-12-19 已实现；2026-12-20 写操作扩展）

设计说明见 [AI 架构 §15](ai-architecture.md#15-站点级-ai-命令路由2026-12-19-已实现-v1)。计划由 Java `SiteCommandService` 统一校验，模型不能指定任意 URL、DOM 选择器或脚本。

### 内部工具（仅回环 + HMAC + 活跃 run）

| 方法与路径 | 行为 |
| --- | --- |
| `POST /internal/agent/tools/site-capabilities` | 返回 `{version:1, routes:[...], actions:[...], limits:{maxActions:8, ttlSeconds:600}}`（当前 19 个动作，每项含 requiresAuth/requiresConfirmation）；run 不存在/已结束 403 `RUN_NOT_ACTIVE` |
| `POST /internal/agent/tools/site-plan` | 入参 `{route:{name,params?}, actions?, reason}`；校验并持久化单次计划，返回 `{accepted:true, plan:{planId,route,path,actions,reason,requiresConfirmation,expiresAt}}`；校验失败 400 `{accepted:false,error,message}`；非活跃 run 403；DB 异常 503 `DB_UNAVAILABLE` |

身份只取 `X-Agent-Run` 对应内存活跃 run 的 `userId/sessionId`，忽略请求体中的用户、会话、密钥字段。未知路由/参数/动作、动作不属于目标路由、未知字段、`proposal` 位置错误、对象不存在、actions > 8 均拒绝。

读取工具（供模型先解析作品/评论对象）：

| 方法与路径 | 行为 |
| --- | --- |
| `POST /internal/agent/tools/my-works` | 登录用户作品（≤100）及 versionId 列表；游客 403 `AUTH_REQUIRED`；不返回 design_json |
| `POST /internal/agent/tools/community-works` | `{query?≤80, limit? 1–8}` 搜索公开作品，返回 workId/title/author/description/页内计数/page |
| `POST /internal/agent/tools/work-comments` | `{workId}` 返回公开作品评论（≤100，未删除；commentId/parentId/author/authorRole/body/createdAt/mine）；mine 表示当前 run owner 自己的评论；不存在/非公开统一 404 `WORK_NOT_PUBLIC` |

写操作动作（均通过 `site-plan` 提交，route 与动作所属路由一致）：
- `works`：`works.publish {workId, description?≤800}`、`works.unpublish {workId}`、`works.delete {workId}`、`works.restore_version {workId, versionId}`；需登录且为作品所有者；全部 `requiresConfirmation=true`；`works.delete` 还需运行时破坏性复选框。
- `community`：`community.comment {workId, body 1–500, parentId?}`（需确认；游客可用；公开作品，parentId 必须属于同一作品）；`community.delete_comment {workId, commentId}`（需登录且为当前用户自己的未删除评论；公开作品；需确认且运行时额外勾选不可恢复复选框）；`community.set_like {workId, liked:boolean}`（不确认；游客可用）。
- `account`：`account.open_settings {}`、`account.set_notification {notificationType: NEW_WORK|COMMENT|REPLY|LIKE, enabled:boolean}`（均需登录、不确认）。
- 作品不存在/非本人 400/403；目标作品非公开 403；版本/父评论不存在 400；参数/字段/ID 格式错误 400；非活跃 run 403。创建计划时校验对象归属/公开性，执行时业务 API 继续校验登录、CSRF、revision/所有者。
- 以下动作仍不在 AI 自动执行范围：账户注销、修改密码、退出登录、管理员/审核/后台操作；AI 会提示到页面手动处理。**评论删除已补齐用户端手动入口**（自己的评论；游客可删当前设备的游客评论），AI 仅能删除登录用户自己的评论；删除后软删除并以“已删除”占位保留有回复的线程。

### 公开计划 API

| 方法与路径 | 行为 |
| --- | --- |
| `POST /api/agent/plans/{planId}/claim` | 当前 HTTP Session 领取计划；200 `{plan:canonical}`；归属不符 403 `PLAN_FORBIDDEN`；不存在 404；已领取/已结束 409；过期 410 `PLAN_EXPIRED`；DB 异常 503 |
| `POST /api/agent/plans/{planId}/result` | Body `{status:"APPLIED"|"FAILED"|"CANCELLED", error?}`；成功 200 `{ok:true}`；未领取 409 `PLAN_NOT_CLAIMED`；已结束 409 `PLAN_ALREADY_FINISHED`；过期 410。只接受状态与可读错误，忽略伪造身份字段 |

- 计划 TTL 600 秒；状态 `PLANNED → CLAIMED → APPLIED/FAILED/CANCELLED`，过期计划读取时为 `EXPIRED`。
- 归属规则：`session_hash=SHA-256(JSESSIONID)`，且 `owner_id` 与当前登录态严格一致；游客计划登录后、跨会话或换用户均 403。原始 sessionId 不落库。
- 计划内容字段为 `{planId, route:{name,params}, path, actions, reason, requiresConfirmation, expiresAt}`；不包含用户、会话、run 或密钥信息。
- CSRF 由现有 `SecurityFilter` 处理；未带/错误 CSRF 返回 403。`GET` 返回 405。
- `studio.apply_proposal`、`studio.save_design`、`works.publish/unpublish/delete/restore_version`、`community.comment`、`community.delete_comment` 的确认标记可能为 true；浏览器确认前不修改画布/作品/评论。`works.delete` 与 `community.delete_comment` 需在确认弹层勾选“删除后无法恢复”后才可确认。所有计划单次消费，浏览器不得重复 claim/result。
### 账户接口（已实现 2026-12-07）

| 方法与路径 | 行为 |
| --- | --- |
| `POST /api/auth/register` | `{username,displayName,password,confirmPassword}`；用户名 3–64 位、密码 8–128 位，两次密码必须一致；201 并建立 Session；密码不一致 400 `PASSWORD_MISMATCH`；重复用户名 409；数据库故障 503 |
| `POST /api/auth/login` | 用户名 + 密码；成功 200 并重建 Session；失败统一 401 `INVALID_CREDENTIALS`；连续失败 429 |
| `POST /api/auth/logout` | 失效当前 Session；200 |
| `GET /api/auth/me` | 返回 `{authenticated,user?}`；不返回密码哈希 |

新密码以 BCrypt（cost 12）写入 `app_user.password_hash`；旧 PBKDF2-SHA256 记录仍可登录并在成功后机会式升级为 BCrypt。浏览器只保存 Session Cookie。登录后作品可保存到 MySQL；未登录时仍只存浏览器。

### 作品接口（已实现 2026-12-08）

所有接口要求登录；owner 从 Session 取得，不能由请求体覆盖。

| 方法与路径 | 行为 |
| --- | --- |
| `GET /api/works` | 返回当前用户最多 100 件作品，含当前 design、revision、版本摘要 |
| `POST /api/works` | `{title,design}`；创建 revision 1 与 V1；201 |
| `GET /api/works/{id}` | owner 作品与版本列表；他人作品 404 |
| `PUT /api/works/{id}` | `{title,design,expectedRevision}`；事务内 revision+1、追加版本；冲突 409 `REVISION_CONFLICT` |
| `POST /api/works/{id}/restore` | `{versionId,expectedRevision}`；追加 RESTORE 版本、revision+1，不覆盖旧版本 |
| `DELETE /api/works/{id}` | 仅作品所有者；事务内删除作品、所有版本、评论、点赞和通知；200 `{deleted:true}`；不存在/非本人 404 |

`003_work_sync.sql` 将 `design_work.pattern_id` 改为可空，支持没有单一基础图案的多素材构图。服务端校验 canvas 300–1200、对象 1–24、asset 必须属于已核验素材；只接受受控字段。




## 公共展厅（2026-12-10）

### `POST /api/works/{id}/publish`

- 登录 + CSRF；仅作品 owner。
- Body：`{"published": true|false, "description": "≤800 字"}`。
- 发表：`visibility=PUBLIC`、写 `published_at`；撤回：`visibility=PRIVATE`、`published_at=NULL`。仅当作品真实从非 `PUBLIC` 变为 `PUBLIC` 时，向开启 `NEW_WORK` 偏好的活跃用户（排除作者）创建站内新作品通知；重复保存、撤回或已是 `PUBLIC` 不重复触发。通知失败不影响发布。
- 返回作品对象；未找到返回 404，文案过长返回 400。

### `GET /api/community/works/{id}/comments`

- 公开；只允许 `PUBLIC + published_at + 未删除` 作品。
- 返回 `{items:[...], count}`；`count` 为未删除评论数；按时间正序，快照最多 500 行（评论树 + 占位；`count` 精确）。
- 每项字段：`id,body,author,avatarKey,authorRole,parentId,parentBody,rootId,depth,parentAuthor,createdAt,mine,deleted`。`parentId` 顶层为空串；`mine` 表示当前登录用户自己的评论（游客为当前设备自己的游客评论）；`deleted:true` 为“已删除占位”（`body:""`, `author:"已删除"`, `avatarKey:""`, `mine:false`），仅在仍有未删除后代时返回，用于保持线程可读；子回复的 `parentAuthor` 在父已删时为“已删除”、`parentBody` 为空；已删且无活后代的分支隐藏。

### `POST /api/community/works/{id}/like`

- 登录或游客 + CSRF；只允许公开作品。
- 切换点赞；重复请求不会重复插入（`work_like` 唯一约束）。
- 返回 `{liked,likeCount}`。

### `POST /api/community/works/{id}/comments`

- 登录或游客 + CSRF；Body `{"body":"≤500 字纯文本","parentId":null|"数字评论 ID"}`。
- 201 返回单条评论；空内容/超长返回 400；非公开作品 404；parentId 不存在/不属于同作品 400 `PARENT_NOT_FOUND`；层级过深 400 `THREAD_TOO_DEEP`。游客以“游客”显示，按 GuestIdentityService 设备 hash 归属。

### `DELETE /api/community/works/{workId}/comments/{commentId}`

- 登录或游客 + CSRF；仅评论作者本人可删除：登录用户 `user_id==当前用户`；游客 `user_id IS NULL && guest_hash==当前设备 hash`（hash 缺失不匹配 → 403 `COMMENT_FORBIDDEN`）。不要求作品当前公开（仅校验评论归属；按路径 workId 与 commentId 定位）。
- 评论不存在/已删除/跨作品 404 `COMMENT_NOT_FOUND`；成功 200 `{deleted:true, commentId, commentCount}`（`commentCount` 为未删除评论数）。
- 软删除：保留 `deleted_at` 与线程关系；有活后代的评论以“已删除”占位出现在 GET 中，回复仍保留；无活后代的分支隐藏；不删除他人回复。

### `GET /community`

- 服务端渲染公共展厅，每页 12 件，按 `published_at DESC`。
- 下载只在前端用已公开 `design` 生成 PNG；未发表作品不会进入页面数据。


## 站内通知与偏好（2026-12-19）

所有接口要求登录 Session；写请求校验 CSRF；身份只取当前 Session。

| 方法与路径 | 行为 |
| --- | --- |
| `GET /api/notifications` | 返回当前用户最近 100 条通知与 `unread`；通知类型 `COMMENT/LIKE/REPLY/NEW_WORK` |
| `POST /api/notifications/read` | 将当前用户所有未读通知标为已读 |
| `GET /api/notifications/preferences` | 返回 `{types:[...], preferences:{NEW_WORK,COMMENT,REPLY,LIKE:boolean}, defaults:{...}}`；缺失行按默认值补齐 |
| `POST /api/notifications/preferences` | Body `{"preferences":{类型:boolean}}`（兼容扁平/部分更新）；严格布尔校验，未知类型/非布尔/空 body 400；保存当前用户偏好 |

- 默认策略：`COMMENT`、`REPLY`、`LIKE` 默认开启；`NEW_WORK` 默认关闭（用户可在账户设置中开启）。偏好缺失行按默认值处理，仅显式保存时写入 `notification_preference`。
- 所有通知创建前检查接收者偏好：关闭的类型不插入通知；作品作者/触发者不会给自己通知；被禁用、软删除或 `VISITOR` 用户不接收新作品广播。
- 前端 `notifications.js` 在登录态可见页以 40s 间隔刷新未读数，`visibilitychange` 立即刷新，隐藏页不发请求；打开通知弹窗时刷新并标已读。`NEW_WORK` 显示“在共创展厅发布了新作品”并跳到 `community?work=ID#work-ID`。
- 当前实现为站内通知 + 轮询，不是浏览器/系统级 Web Push，也没有 Service Worker 后台推送。
## 本地 UUID 与服务器作品 ID

- 服务器作品 ID 为数字，`PUT /api/works/{id}` 只接受数字 ID。
- 本地草稿、未同步作品的 `workId` 为 UUID，必须先 `POST /api/works` 创建。
- 打开、恢复、发表同样按数字/UUID 分流；UUID 不得请求 `/api/works/{id}`。
