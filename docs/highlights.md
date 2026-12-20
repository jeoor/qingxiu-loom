# 亮点与加分项总表

> 本文件是项目 **亮点 / 加分项** 的唯一总表；每项都给出可核对代码或验证记录。  
> 最后更新：2026-12-20。标注「已实现」的均有代码；标注「已本地验证」的未全部在生产复测；未实现/未验证项如实注明，不把设计写成上线能力。

| # | 亮点 / 加分项 | 具体做法 | 证据 / 入口 | 验证与边界 |
| --- | --- | --- | --- | --- |
| 1 | **真实非遗资料与证据链，不造图** | 素材逐张对应原件、来源、许可；`REAL/SIMULATED/AI_GENERATED` 与审核状态分开；未核验素材不进入活动图鉴/工坊；AI 提取重绘保留来源对照，不冒充传统原样 | `data/media-manifest.json`、`data/patterns.json`、[来源清单](heritage-sources.md)、`CatalogService` | 50 枚当前可编辑/可展示素材均带来源/许可；文化解释边界已写入 docs；非传承人鉴定 |
| 2 | **两阶段纹样识别算法（快速缩小搜索范围）** | ① 轻量多描述子召回：63-bit DCT pHash + 4×4×4 CIELAB 直方图 + 12 维梯度方向直方图（循环移位对齐）+ 8 个旋转/镜像粗变体 → Top-8；② 只对 Top-8 做纯 Java ORB-lite（FAST-9、方向、旋转 256-bit BRIEF、三尺度金字塔 1.0/0.65/0.42、Lowe ratio + 互近邻回退）→ RANSAC 相似变换 + 最小二乘精化；③ 输出 `EXACT / SIMILAR / UNKNOWN` 与可解释证据 | `OrbLite.java`、`PatternRecognitionService.java`、`ApiServlet.java`；[识别算法](recognition-algorithm.md)、[评测记录](recognition-evaluation.md) | 已本地验证；held-out 增强 100 queries：Top-1 97%、Top-3 100%、EXACT 精确率 100%、EXACT 召回 88%、负候选误接受 EXACT 0%；非实拍评测，见限制 |
| 3 | **轻量学习型融合/拒识模型（服务器可跑）** | 10 维证据特征（召回分、pHash/颜色/方向、inliers、inlierRatio、coverage、重投影质量、matches、几何有效）→ 逻辑回归；离线纯 Java 训练，导出 10 个权重 + bias；在线仅 10 次乘加 + sigmoid；无 GPU、无大模型、无额外推理服务；缺失时退回确定性权重 | `RecognitionTrainer.java`、`assets/data/recognition-model.json`、[评测记录](recognition-evaluation.md) | 训练 200 query/800 pairs，测试 100 query/400 pairs；权重文件约 1KB；不是 50 类深度模型，避免小样本过拟合 |
| 4 | **工坊 3D 纸帽 + 直接 A4 打印** | 工坊 3D 视图实时渲染当前创作的桶形纸帽（正面/侧面/俯视/内部，懒加载 Three.js）；点击“打印纸模”直接生成 3 页 A4 纸样并打开打印，不再需要预览弹层；几何 600×130 mm 帽身、30 mm 帽口带、圆顶半径 600/(2π)、梯形涂胶搭边、纸面 0 文字 | `hat-pattern.js`、`hat-pattern.css`、`studio.jsp`、[设计文档](design.md) | 已本地浏览器验证：3D canvas ready、三页打印根、0 文字；实际物理打印/粘合未验证；非民族传统帽型 |
| 5 | **AI 工坊操作补全 + 受控提案审查** | AI 提案动作：`CLEAR_CANVAS`、`SET_CANVAS/SET_BACKGROUND`、`ADD/UPDATE/REMOVE/DUPLICATE/REORDER_MOTIF`；站点动作 23 个：工坊应用提案、平面/3D、撤销重做、保存/另存、导出 PNG/JSON、打印纸模、环绕/行列排布，作品/展厅/洞察等；`studio.arrange` 复用共享排布算法、按素材真实宽高比；提案先经客户端版面审查（越界、重叠 >35%、上限） | `ai-service/src/server.mjs`、`studio.js`、`site-commands.js`、`SiteCommandService.java`、[AI 架构](ai-architecture.md) | 20 项契约测试通过；环绕排布、打印、导出等有本地验证；账号/管理员不开放给 AI；`preview_papercraft` 已移除 |
| 6 | **人机在环与权限边界** | 写操作先提案/计划后执行；需确认动作弹确认框，不可恢复动作额外危险确认；计划绑定会话哈希 + 单次 claim/result + TTL；模型不能生成任意 URL/DOM/JS/SQL；作品/评论/版本/管理员权限由 Java 校验 | `site-commands.js`、`SiteCommandPlanServlet.java`、`SiteCommandService.java`、[Agent 架构](ai-architecture.md) | 本地与生产历史验收记录见 `TASKS.md`；本轮未改安全边界；AI 仅把图片识别当文本线索，不声称看过原图 |
| 7 | **作品版本化与工坊编辑** | 画布/对象分离、拖拽/缩放/旋转/镜像、图层顺序、复制/移除、画布尺寸/底色、撤销重做、防抖草稿、版本快照、历史恢复新建版本、`revision` 乐观锁冲突 409；环绕/行列排布先预览再应用 | `studio.js`、`work-store.js`、`WorkService.java`、`raster-assets.js`、`arrangement.js` | 契约测试与既有端到端记录；真实并发作品隔离/冲突覆盖见 TASKS；本轮未改版本存储 |
| 8 | **六维 DNA 与数据洞察** | 类别/元素/色彩/构图/寓意/地域六个固定维度；来源与审核状态分列；ECharts 图表与筛选/聚焦；只展示已核验资料口径 | `CatalogService.java`、`insights.js`、`insights.jsp`、[架构](architecture.md) | 既有实现；本轮未改；统计口径与来源说明见文档 |
| 9 | **站长角色管理 + 防锁死** | 管理页用户表角色下拉 `USER/ADMIN`；确认后 `POST /api/admin/users/{id}/role`；服务端每次校验 ADMIN、CSRF、角色合法性、禁止改自己、事务 `FOR UPDATE`、降级校验至少保留一名启用管理员、成功后吊销目标记住令牌；当前站长行禁止修改/停用 | `AdminService.java`、`AdminServlet.java`、`admin.jsp`、`admin.js`、[API](api.md) | 本地临时账号实测：提升/降级成功、改自己 400 `CANNOT_CHANGE_OWN_ROLE`、非法角色 400 `BAD_ROLE`、停用自己 400 `CANNOT_DISABLE_SELF`；生产未实测 |
| 10 | **JSP 主体 + 原生 ES Modules 设计系统** | JSP 服务端渲染页面骨架/模型，Java Service 执行业务/事务；原生 ES Modules + Fetch + SVG/Canvas + ECharts；靛青/纸白/绣线金设计 tokens；统一加载/空/失败/禁用/冲突反馈；响应式与键盘操作 | `WEB-INF/views/**`、`assets/js/**`、`assets/css/**`、[设计](design.md) | 现有页面与历史浏览器验收；Java/JSP 占比见 `check_project`（约 47.8% 低于内部 50% 目标，如实注明） |
| 11 | **本地化与隐私** | 图片/字体/JS 库全部本地 vendor，无外部 CDN 依赖；原图不上传；识别与模型只使用 384px JPEG 缩略图；识别结果/文件名随提问发给模型；登录用户历史中的缩略图加密保存（`ai_message.image`），游客仅当前会话；不用于训练 | `layout.jsp`、`chat-image.js`、`privacy.jsp`、`AiConversationService`、[部署](deployment.md) | 迁移 021；生产验证图片显示/历史回读；原图不落盘 |
| 13 | **带图提问：图片展示 + DeepSeek 视觉对照** | 上传图在用户气泡中显示；384px JPEG 缩略图随 `/api/agent/runs` 的 `image` 发给 Java/Node（300KB 校验、加密入库），Node 通过 `PromptOptions.images` 交给 `deepseek-flash`（模型目录 `input:["text","image"]`）；提示词要求模型先观察图片再与算法 `EXACT/SIMILAR/UNKNOWN` 对照：一致可确认，不一致或识别 UNKNOWN 时要说明视觉差异，不能只复述算法 | `AgentServlet.java`、`AiConversationService.java`、`ai-service/src/server.mjs`、`assistant.js`、`ai-widget.js`、`021_ai_message_image.sql` | 生产真实上传实测：图片气泡显示、AI 描述深底/玫红层瓣/黑勾边/黄绿叶并与 EXACT 对照一致、引用图鉴资料；历史返回 image；临时账号已清理；旧历史图片不重送模型；提交 `6fa2ac6`，CI `50644224015` success |
| 12 | **工程化：测试、CI、可运维部署** | 纯 Node 契约测试（编辑/作品/站点命令/纸模/AI 动作/角色/识别）；GitHub Actions JDK17 编译 + JS 语法 + 契约 + AI 服务检查；部署脚本支持构建/上传/备份/迁移/健康检查/失败回滚；健康接口/请求 ID/容量限制 | `tests/**`、`.github/workflows/ci.yml`、`deploy/**`、`scripts/check_project.py` | 上一功能提交 CI run `50625320308` 成功；识别提交 `67629ca`/`fc978f0` 已推送，CI run `50638446124` **success**；生产已于 2026-12-20 22:45 使用 `.runtime/ssh/qingxiu_deploy_rsa` + `ubuntu@82.157.113.3` 部署（备份 `pre-20261220-144511`）；根因修复：Nginx `/assets/` 实为 `/var/www/qingxiu-assets` 静态目录，已从新 WAR 同步 `assets/`；生产实测 `minhe-layered-flower` gallery → EXACT 100、随机负样本 UNKNOWN、工坊 3D 纸帽与直接打印通过；后续部署需配置 `QINGXIU_SYNC_ASSETS_CMD` |

## 相关文档

- 识别算法与评测：[recognition-algorithm.md](recognition-algorithm.md)、[recognition-evaluation.md](recognition-evaluation.md)
- AI 与 Agent：[ai-architecture.md](ai-architecture.md)、[agent-loop.md](agent-loop.md)
- 架构/数据/接口/设计：[architecture.md](architecture.md)、[database.md](database.md)、[api.md](api.md)、[design.md](design.md)
- 来源与真实性：[heritage-sources.md](heritage-sources.md)、[product-positioning.md](product-positioning.md)
- 当前交付与验证证据：[TASKS.md](../TASKS.md)
