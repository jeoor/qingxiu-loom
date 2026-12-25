# 技术栈、方法与算法

本文面向第一次接触项目的读者与贡献者：用一页说明「用了什么、怎么组织、关键方法/算法是什么、哪些已实现、哪些仍是设计」。详细契约分别归 [架构设计](architecture.md)、[AI 架构](ai-architecture.md)、[API](api.md)、[数据库](database.md)、[识别算法](recognition-algorithm.md)、[部署](deployment.md) 所有。

> 状态口径：**已实现**=当前代码/测试/真实浏览器验证过；**演示实现**=能跑但明确不是生产级算法；**设计**=文档中的目标方案，尚未接入。最后核对：2026-12-20。

## 1. 技术栈

| 层 | 技术 | 版本/约束 | 用途 |
| --- | --- | --- | --- |
| 语言/构建 | Java、Maven WAR | Java 17；`pom.xml` 锁定版本 | Servlet/Service/JDBC 业务主体；`scripts/bootstrap.py` 可无 Maven 编译（读 POM 下载依赖到 `.tools/`） |
| Web 容器 | Tomcat | 10.1.63（嵌入式开发 / 外部生产 WAR） | 本地 `cn.qingxiu.Bootstrap` 嵌入 Tomcat；生产外部 Tomcat 部署 ROOT.war |
| Web 规范 | Jakarta Servlet / JSP / JSTL | Servlet 6、JSP 3.1、JSTL 3.0 | `PageServlet` 服务端渲染页面；Filter 负责会话/CSRF/安全头/容量/在线人数 |
| 数据访问 | JDBC + HikariCP + MySQL Connector/J | HikariCP 5.1.0、mysql-connector-j 9.5.0 | `PreparedStatement`、Service 手动事务、版本化设计 JSON |
| 数据库 | MySQL | 8.0.16+（推荐 8.4 LTS）、InnoDB、utf8mb4 | 用户、作品/版本、评论/点赞/通知、AI 会话/计划、素材目录等 |
| JSON | Gson | 2.13.2 | HTTP/AI 边界 JSON；Service 显式校验 |
| 密码/加密 | jBCrypt、JDK JCA | jBCrypt 0.4；PBKDF2 兼容旧记录；AES-GCM；HMAC-SHA256 | 密码、AI 会话加密、内部工具鉴权 |
| 前端 | 原生 ES Modules、Fetch、CSS、Canvas、SVG | 无 React/Vue 运行时 | JSP 页面增强；按页面加载模块 |
| 前端库（本地 vendor） | Fabric、Three.js + OrbitControls、Apache ECharts、GSAP/ScrollTrigger、Lenis、PhotoSwipe、Rough Notation、Lucide 图标 | 见 `src/main/webapp/assets/vendor/` 与各自 LICENSE | 画布编辑、按需 3D、图表、滚动/动效、灯箱、标注 |
| AI Agent 运行时 | Node.js + Pi SDK + TypeBox | Node ≥22.19；Pi 1.8.0；typebox 1.3.27 | 独立 `ai-service`：模型适配、工具调用、预算/轮次、SSE |
| 模型 | DeepSeek | 默认 `deepseek-flash`，可配置 `DEEPSEEK_MODEL`/`DEEPSEEK_BASE_URL` | 文本理解/解释、工具选择、结构化回答与站点计划 |
| 构建/校验 | Python 标准库脚本、Node test | Python 3、Node 22.19+ | `bootstrap.py`、`check_project.py`、`tests/*`、截图 CLI |
| 部署 | systemd、Nginx、HTTPS、SSH/SCP、Tomcat | 脚本见 `deploy/`、[部署文档](deployment.md) | Unix 服务器 + Windows/Unix 客户端；环境检查、构建、上传、备份、迁移、回滚 |

**明确没有使用**：Spring/Spring Boot、ORM、Redis、消息队列、向量数据库、前端构建框架；当前规模不需要这些，Servlets + Service + JDBC 更便于课程讲解与验收。

## 2. 架构与方法总览

```text
浏览器（JSP SSR + 原生 ES Modules + Canvas/3D/ECharts）
  → 安全/容量/在线 Filter
  → Servlet 控制器（Page / Api / Work / Community / Account / Agent ...）
  → Service + JDBC(HikariCP) + 事务 → MySQL
  → AI 链路：AgentServlet → Node/Pi 服务（回环）→ DeepSeek
                    ↳ 工具回环调用 Java 内部接口（HMAC + 活跃 run）
  → 页面动作：AI 生成 SiteCommandPlan → Java 校验/持久化 → 浏览器 claim/确认/handler/result
```

- **Java 是权威**：认证、归属、revision、权限、CSRF、计划校验、事务都在 Java 与业务 API；Node/Pi 不持有 MySQL 凭据。
- **页面由服务端渲染**：`WEB-INF/views/pages/*.jsp` + 公共片段；`site.js` 只按页面增强，不拼整页；URL 路由白名单在 `PageServlet`。
- **写入走统一协议**：AI 先读（只读工具）→ 说（`submit_answer`，可带可点击选项）→ 做（`submit_site_plan`）；浏览器由 `site-commands.js` 统一确认/claim/result，handler 只调用已注册的页面函数/API。
- **人机在环**：对象不明确/拟稿用选项按钮；公开/不可恢复动作确认；删除类额外勾选；账户注销/改密/退出/管理员/审核不交给 AI。

## 3. 数据与关键算法

### 3.1 作品、版本与并发（已实现）

- 作品的可编辑真相是 `design_json`（画布 + 对象数组），PNG 仅是导出结果。
- 更新必须带 `expectedRevision`；Service 在同一事务内校验 owner、revision，写入 `work_version` 快照并更新工作副本；冲突返回 409，不覆盖他人/另一标签页的修改。
- 历史恢复新增一个恢复快照，不删除旧历史；撤销/重做是浏览器即时操作，显式保存才落库。
- 设计参数（对象/坐标/尺寸/素材 ID）在 Java 与浏览器两端校验；布局审查/应用提案只作用于克隆稿或确认后的动作，未确认不改画布。

### 3.2 密码、会话与加密（已实现）

- 新密码：BCrypt cost 12；旧 PBKDF2-SHA256 记录登录成功后机会式升级；不存明文。
- 会话：HttpOnly Session Cookie（生产 HTTPS + Secure）；写请求 CSRF 双提交（`X-CSRF-Token`）；退出使旧会话失效。
- 登录用户 AI 会话消息：AES-GCM（`CHAT_ENCRYPTION_KEY`，32 字节随机数 Base64）；密钥缺失拒绝落库，不退回明文。
- 内部工具：`X-Agent-Run` + `X-Agent-Signature`（HMAC-SHA256，时间戳 ±60 秒防重放）；只接受回环请求。
- 游客身份：`GuestIdentityService.deviceHash` 基于请求特征生成设备 hash；游客评论/点赞/试用隔离；游客评论删除按设备 hash 归属。

### 3.3 纹样识别：全局 + 局部双通道 + 轻量融合（2026-12-24 局部改造）

- **输入与隐私**：浏览器把图片缩略为最长边 384px 的 JPEG（`#F7F5EF` 纸色底合成）发送到 `/api/recognize`；原图不上传、不用于训练；旧客户端只发 16 位 dHash 时走 legacy 回退（汉明 ≤14，Top 3）。带图提问时同一缩略图再作为 `image` 随 `/api/agent/runs` 发送，Java 校验后转发给 Node，作为图像输入交给 `deepseek-flash`（模型目录 `input:["text","image"]`）并存入登录用户历史（`ai_message.image`，加密，迁移 021）。
- **候选双通道**：① 全局通道：63-bit DCT pHash + 4×4×4 CIELAB 颜色直方图 + 12 维梯度方向直方图（8 个旋转/镜像粗变体），按 0.40·color + 0.30·edge 取 Top-8（pHash 保留为融合特征）；② 局部通道：查询 ORB-lite 描述子逐个扫描 50 枚素材的全部参考关键点，Hamming ≤70 且 ratio 0.86、每参考关键点最多一票，按票数取 Top-8（至少 3 票）。两通道按素材去重合并后再验证，使局部裁剪/小目标也能命中候选。
- **几何验证（纯 Java `OrbLite`）**：统一 384px 归一化（小图允许放大到统一尺度，不创造细节）；五尺度金字塔 1.0/0.75/0.56/0.42/0.31、每层最多 100 个关键点、总数最多 500；位掩码 FAST-9 候选 + 积分图加速的 5×5 Harris 角点响应排序、强度质心方向、旋转 256-bit BRIEF；Hamming + Lowe ratio 0.78，ratio 候选少时互近邻回退；两点 RANSAC 相似变换（至少 360、最多 800 次采样，置信度 0.995 自适应停止，尺度 0.20–5.0）+ 最小二乘精化；输出 matches/inliers/inlierRatio/coverage/queryCoverage/meanError/meanDistance。
- **轻量模型**：10 维特征 → 逻辑回归（`assets/data/recognition-model.json`，2026-12-21 训练、2026-12-24 未重训）；无模型时回退确定性权重；服务器只有 10 次乘加 + sigmoid。
- **判定**：通用几何门槛 + `strongGeometry`/`exactGeometry`（双向覆盖）+ 局部票数门槛；`EXACT` 要求 `exactGeometry`、`localSupport≥8` 且（`score≥0.90` 或 `localSupport≥12` 或 `inliers≥8`）；每条查询最多一个 EXACT，多个候选通过时按 `inliers + 0.15·localSupport + 4·score` 选最强，其余降 SIMILAR；返回证据，不返回未校准“准确率”。
- **评测（2026-12-24）**：完整帧 held-out 100 queries Top-1/正确 EXACT 98%、错误 EXACT 0；局部裁剪 200 queries（center52/center38/tilted55/small55）Top-1 95%、EXACT 89%、错误 EXACT 0，局部负样本 EXACT 0/60；论文真实照片 16/16 区域裁切、整页 11/29（EXACT 10/29）、30 个负样本 0 EXACT；本地热身后 mean 97.1ms / p95 158.4ms。详见 [评测记录](recognition-evaluation.md)。
- **未实现/限制**：无 BoofCV/OpenCV、无深度 embedding、无完整透视单应、无 `matchedRegion` 框、无独立手机实拍集；center38 Top-1 86% 与低分辨率真实取样仍是短板；SIMILAR 只作形态参考。

### 3.4 AI Agent 方法与协议（已实现）

- **工具白名单**：只读工具（来源/素材/六维 DNA/我的作品/公开作品/评论）+ `propose_design_edit` + `submit_site_plan` + `submit_answer`；工具预算/轮次限制；工具返回的正文按不可信资料处理。
- **站点动作**：23 个动作（导航/工坊/作品/评论/点赞/账户提醒；工坊含清空、环绕/行列排布、导出 JSON、纸模预览/打印）；动作属于目标路由；Java 在创建计划时校验对象、登录、归属、公开状态、版本/父评论/评论归属；计划 TTL 600 秒，`PLANNED→CLAIMED→APPLIED/FAILED/CANCELLED`，单次 claim/result，浏览器不重复执行。
- **回答选项协议**：`submit_answer.suggestions` 最多 3 项，支持字符串或 `{label,prompt}`；Node 归一化为对象数组；`label` 是短标签，`prompt` 以 label 开头并携完整草稿/候选内容，界面把 label 后的内容直接显示在按钮内；点击发送完整 `prompt` 开启下一轮（自包含，刷新/游客/多入口可用）。该协议是轮次暂停，不长期占用模型连接；服务端历史只存 answer，不保留选项按钮。
- **确认与破坏性**：发布/撤回/删除/恢复作品、评论、删除评论需确认；`works.delete`/`community.delete_comment` 额外“我已知晓：删除后无法恢复”复选框；点赞/提醒设置/打开设置为自动；确认前不写入。
- **失败与降级**：`AGENT_NO_ANSWER`（模型未给出答案/轮次耗尽且无 plan）、SSE 断开轮询兜底、忙/超时/未配置/试用用尽等可读错误；有合法 plan 但缺最终 answer 时保留 plan。
- **写入边界**：模型不能生成任意 URL/DOM/JS/SQL/Shell；业务 API 仍校验登录/CSRF/owner/revision；账户注销/改密码/退出/管理员/审核不交给 AI。

### 3.5 评论、通知与在线人数

- **评论线程**：`parent_id`/`root_id`/`depth` 维护引用回复，最大深度 12；同一作品校验父评论；软删除保留 `deleted_at`，有活后代的已删评论以“已删除”占位展示，保留他人回复；`count` 只统计未删除评论；排序按时间正序。
- **点赞**：`work_like` 唯一约束，切换接口幂等；重复请求不重复插入。
- **通知**：`COMMENT/REPLY/LIKE/NEW_WORK` 四类；用户偏好过滤（NEW_WORK 默认关，其余默认开）；`NEW_WORK` 只在作品真实从非 PUBLIC 变 PUBLIC 时创建，不重复；评论/回复通知直达具体评论；前端 40s 可见页轮询、隐藏页暂停、打开标已读。
- **在线人数**：`PresenceFilter`+`PresenceService` 有界 Map（上限 5000）、最近 2 分钟窗口、45s 心跳；不建 WebSocket、不统计 Headless/API 探测；数字是窗口内浏览器 Session 数，不是累计访问量或 AI 并发。
- **洞察**：`Insights`/`AccountStats` 聚合目录、色彩、分类、时间等维度并用 ECharts 展示；来源/样本口径在页面与文档标注；演示统计不冒充真实运营数据。

### 3.6 素材来源与审核

- 活动素材必须逐张对应可核验原件、可靠来源与图像许可；`REAL/SIMULATED/AI_GENERATED` 与 `DRAFT/PENDING/APPROVED/REJECTED` 分离；AI 提取重绘不是新的传统原件，不可回写为传统原样。
- 当前 50 枚活动素材：16 枚保留原图局部对照 + 34 枚来源图版提取的 AI 提取重绘；5 组有视觉缺陷的图隔离；不重新发起生图队列（除非明确需求）。详见 [来源清单](heritage-sources.md)、[活动素材范围](active-asset-scope-20261211.md)。
- 仓库使用**本地 `/assets/...` 资源**（随 WAR 发布）；可选设置 `ASSET_CDN_ORIGIN`，由 `imagebed-map.json` + Nginx `sub_filter` 使用自有 HTTPS 图床，CSP 仅放行该 origin；画布/识别读取同源副本避免跨域像素问题；不提供原图下载。

## 4. 目录结构

```text
src/main/java/cn/qingxiu/
  web/        Servlet、Filter、错误与参数边界
  service/    业务 Service、计划/校验、事务、AI 会话、统计
src/main/webapp/
  WEB-INF/views/  JSP 页面与公共片段
  assets/       CSS / ES Modules / vendor / 图片与数据
  assets/css/ui-state.css + assets/js/ui-state.js  统一加载/错误/按钮 busy 与路由进度
ai-service/     Node/Pi Agent 服务（server.mjs、package.json、启动/冒烟）
database/       SQL 基线、增量迁移、迁移脚本与说明
deploy/         环境检查、Unix/Windows 部署、systemd 模板
docs/           架构、API、数据库、AI、设计、部署与来源文档
scripts/        依赖/编译、检查、截图、素材导入与隔离测试脚本
tests/          纯前端契约与 HTTP 冒烟测试
```

## 5. 测试与质量

- 纯前端/契约：`node --test tests/editor-contract.test.mjs tests/work-store.test.mjs tests/site-command-contract.test.mjs tests/studio-papercraft-contract.test.mjs tests/studio-ai-clear-contract.test.mjs tests/studio-ai-full-contract.test.mjs tests/admin-role-contract.test.mjs tests/recognition-contract.test.mjs tests/ai-image-vision-contract.test.mjs tests/adaptive-ai-trigger-contract.test.mjs tests/recognize-page-contract.test.mjs tests/motion-contract.test.mjs`（分别校验站点命令 10 路由/23 动作与确认/鉴权/宿主/API 接线，工坊纸模 600×130 mm 几何/3 页 A4/无文字纸面/梯形搭边/3D 纸帽与直接打印接线，AI 提案 CLEAR_CANVAS 清空，工坊 AI 覆盖清空/排布/导出 JSON/纸模打印，站长修改角色接口与页面安全约束，全局+局部双通道识别/缩略图/轻量模型与评测文档，独立识图页的桌面附件/手机相机/来源与 AI 视觉复核契约，以及全站页面进出/悬停/加载动效与性能安全契约）。
- 编译与 Java：`python3 -S scripts/bootstrap.py`；`python3 -S tests/http_smoke.py`（需本地服务/数据）。
- AI：`ai-service/src/smoke.mjs`（需 DeepSeek key）；真实 DeepSeek + 浏览器 E2E 证据见 `TASKS.md`。
- 项目检查：`python3 -S scripts/check_project.py` 通过；Java/JSP 12493 行、JS 7034、CSS 4024（server/JS 63.98%，含 CSS 53.05%）。占比来自领域/仓储边界、局部识别、评测/烟测、匹配区域、结果卡提示与安全/并发修复等实际 Java 能力。JS 契约测试 52 项（含 `ui-regression-contract`、`css-syntax`、`architecture-contract`）。
- 已知边界：**识别算法本身**是全局+局部双通道自研特征 + 10 维逻辑回归（见 §3.3）；视觉理解不另设多模态模型，直接复用全局 `deepseek-flash` 的 vision（`DEEPSEEK_API_KEY` / `DEEPSEEK_MODEL`，同一 Agent 服务）对照缩略图、候选图与算法结果（384px 缩略图；识图页发用户图+候选图拼图；历史旧图不重送模型）；AI 模型偶发 `AGENT_NO_ANSWER`；选项按钮只服务当前作答、历史回放不保留；three.js/PhotoSwipe 按需加载；生产完整写路径需在临时账号验收后清理。

## 6. 相关文档

- [README](../README.md) · [文档索引](README.md) · [部署](deployment.md) · [数据库](database.md) · [数据库迁移说明](../database/README.md)
- [架构](architecture.md) · [AI 架构](ai-architecture.md) · [API](api.md) · [设计](design.md) · [识别算法](recognition-algorithm.md) · [Agent 循环](agent-loop.md) · [来源边界](heritage-sources.md)
