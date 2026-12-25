# 开发记录与 PPT 素材索引

更新：2026-12-25。本文按“可演示、可追溯、可答辩”的方式整理项目演进、功能证据、技术亮点和 PPT 结构。状态和待办仍以 [TASKS.md](../TASKS.md) 为准；技术边界与问答见 [defense-qa.md](defense-qa.md)。

## 1. 项目定位

“青绣知作”是一个基于 Tomcat 的青绣纹样数字博物馆与共创工坊：

> 浏览有来源的纹样 → 用识图页识别局部/整图 → 查看六维 DNA 与来源图版 → 在工坊用真实素材创作 → 保存版本、发布到共创展厅 → 用 AI 辅助理解、拟稿和复核。

核心取舍：**Java/JSP 做业务与页面主体，MySQL 保存账户/作品/版本，DeepSeek 只做可替换的 AI 适配器，纹样检索与几何验证留在本地算法。**

## 2. 开发里程碑

| 时间 | 里程碑 | 证据/产物 |
| --- | --- | --- |
| 2026-12-11 前后 | 50 枚核验素材、来源/许可/展示变体与活动素材范围收敛 | [active-asset-scope-20261211.md](active-asset-scope-20261211.md)、[heritage-sources.md](heritage-sources.md)、`assets/data/media-manifest.json` |
| 2026-12-20 | AI 工作台、工具调用、站点动作、工坊与展厅闭环 | [ai-architecture.md](ai-architecture.md)、`AgentToolServlet`、`SiteCommandService` |
| 2026-12-21 | 两阶段纹样识别与轻量融合模型 | [recognition-algorithm.md](recognition-algorithm.md)、[recognition-evaluation.md](recognition-evaluation.md) |
| 2026-12-22 | 移动相机原生全视场、识图页平面化、资源本地化与公开仓库清理 | [design.md](design.md)、`docs/architecture/review/` 前后截图 |
| 2026-12-24 | 全局 + 局部双通道识别、五尺度 ORB、Harris、自适应 RANSAC 与性能优化 | [recognition-algorithm.md](recognition-algorithm.md) §9–§11，局部 Top-1 95%/EXACT 89% |
| 2026-12-25 | F1–F20 架构审查修复、真实 MySQL/浏览器回归、识别解码与并发加固 | [TASKS.md](../TASKS.md)、`docs/architecture/review/`、`tests/`、`src/test/` |
| 2026-12-25 | `icon` 固定角度快速通道、账户注销 Repository 迁移 | `PatternRecognitionService.fastRecognize`、`AccountRepository`、[api.md](api.md) |
| 2026-12-25 | 可选图床 `assets.kayro.cn` 恢复、图片映射与结果卡改写 | `imagebed-map.json`、`SecurityFilter`、`raster-assets.js`、[deployment.md](deployment.md) |
| 2026-12-25 | AI 评论拟稿只保留草稿正文；真实用户资源瀑布压测 | `community.js`、[capacity.md](capacity.md)、[defense-qa.md](defense-qa.md) |
| 2026-12-25 | F2 数据层迁移收口：全部 Service 直接 SQL/JDBC 移入 Repository | `AuthRepository`、`WorkRepository`、`CommunityRepository`、`SiteCommandRepository`、`AiConversationRepository` 及设置类 Repository；`SettingsRepositoryDbTest`、`CommunitySiteAiDbTest` |
| 设计完成、待实现 | 跨页面 AI 任务队列（Task/Step/Lease） | [agent-task-queue.md](agent-task-queue.md) |

## 3. 页面与功能地图

| 页面/模块 | 可讲能力 | 截图/证据 |
| --- | --- | --- |
| `/` 数字展厅 | 品牌首页、活动纹样、来源与数据入口、AI 胶囊入口 | [首页桌面](assets/screenshots/home-1440.png)、[首页移动](assets/screenshots/home-390.png) |
| `/catalog` 图鉴 | 50 枚素材、筛选、展签快看、图版与来源；统一 curated 快照 | [图鉴桌面](assets/screenshots/catalog-1440.png)、[图鉴移动](assets/screenshots/catalog-390.png) |
| `/patterns/{asset}` | 原图/展示复绘对照、六维 DNA、来源图版、许可、完整档案 | `PageServlet`、`pattern.jsp`、`RecognitionCardRenderer` 证据字段 |
| `/recognize` 识图 | 桌面附件/拖拽、手机全屏相机、局部裁剪识别、结果卡、AI 视觉复核、局部提示 | [识图桌面](architecture/review/screenshots/recognize-desktop.png)、[识图结果](architecture/review/screenshots/recognize-result-desktop.png)、[手机相机](architecture/review/screenshots/recognize-camera-live-mobile.png) |
| `/studio` 工坊 | 素材添加、画布/图层/变换、撤销重做、3D 纸帽、PNG/JSON、保存/版本 | [工坊桌面](architecture/review/screenshots/studio-desktop.png)、[移动 dock](architecture/review/screenshots/fix-390-studio-dock.png) |
| `/works` 我的作品 | 版本历史、恢复、发布/撤回、删除；owner/revision/事务校验 | `WorkService`、`WorkRepository`、`docs/architecture/review/` 数据库测试 |
| `/community` 共创展厅 | 公开展厅、点赞、评论/回复、AI 评论草稿、AI 建议“只填不发表” | [展厅桌面](assets/screenshots/community-1440.png)、`community.js`、`site-commands.js` |
| `/assistant` AI 工作台 | 资料问答、作品/评论工具、设计提案、站点动作、流式输出 | [工作台](architecture/review/screenshots/assistant-desktop.png)、[ai-architecture.md](ai-architecture.md) |
| `/insights` 数据洞察 | 目录/色彩/分类/来源聚合 ECharts、AI 读数据 | [洞察桌面](architecture/review/screenshots/insights-desktop.png) |
| `/account` 账户与安全 | 注册登录、Session/CSRF、密码/会话安全、提醒偏好 | [账户](architecture/review/screenshots/account-desktop.png)、`AuthService`、`AuthServlet` |

截图目录：`docs/assets/screenshots/`（README 用主截图）与 `docs/architecture/review/screenshots/`（2026-12-25 审查修复前后证据）。

## 4. 技术架构

```text
浏览器：原生 ES Modules + Canvas/SVG + ECharts + 懒加载 Three.js
   │ HTTPS / JSP 页面 / JSON API / SSE
Nginx：TLS、静态资源、可选图床 sub_filter、/api 反代
   │ HTTP 127.0.0.1:8080
Tomcat 10.1 + Java 17
   ├─ web：Servlet/Filter、Session/CSRF、页面模型
   ├─ service：识别、工坊/作品、社区、AI 会话、站点动作
   ├─ repository/domain：目录快照、作品/账户持久化适配
   └─ recognition：OrbLite + 轻量逻辑回归 + icon fast path
   │ JDBC（HikariCP，最多 10 连接）
MySQL 8：账户、作品/版本、评论/通知、AI 会话、站点计划

独立 Node/Pi AI 服务（127.0.0.1:8787）→ DeepSeek 文本/vision
```

关键边界：

- 图片默认在仓库/本地静态目录；生产可选 `ASSET_CDN_ORIGIN` 使用自有图床，画布/识别/复核仍用同源副本。
- AI 不直接访问数据库：Node 工具 → Java 受控工具/HMAC → Service/Repository。
- 站点动作是白名单（23 个动作），有服务端校验、确认弹层、浏览器 handler 和回执；多步跨页任务队列为设计稿，尚未实现。

## 5. 技术亮点（PPT 可直接取用）

1. **纹样识别**：全局颜色/方向 + 局部 ORB-lite 描述子双通道；五尺度金字塔、位掩码 FAST-9、积分图 Harris、自适应 2 点 RANSAC、10 维逻辑回归融合。
   - 完整帧 held-out：Top-1/EXACT 98%/错误 EXACT 0；
   - 局部 200 queries：Top-1 95%/EXACT 89%/负样本 0/60；
   - 固定角度 `icon` 快速通道：pHash + dHash + 颜色/方向硬门槛，本机纯特征约 1.15ms；不确定回退拍照链路。
2. **AI + 人机确认**：Agent 工具调用、站点动作白名单、原生 `<dialog>` 确认、取消/过期/权限/回执；评论草稿只填评论框不自动发表；AI 评论拟稿自动剥离“已找到/以下是草稿/确认后才发布”等元文本。
3. **数据真实性**：素材逐张有来源、许可和审核状态；34/50 为 AI 提取重绘，不能冒充历史原件；六维 DNA 区分图像观察与文献/推测。
4. **工程化**：Java/JSP 为主体，原生 ES Modules 渐进增强；52 项 JS 契约、11 类 Java/MySQL 测试、识别烟测/评测、真实浏览器验收；CSS 结构检查接入 `check_project.py`。
5. **安全加固**：BCrypt cost 12、Session/CSRF、PreparedStatement、CSP、图片头部尺寸校验、登录/游客/AI 限流、受信代理 IP、作品 owner/revision 事务、RESTORE 链删除。
6. **性能与容量有实测边界**：2C2G 生产短时只读、真实浏览器资源瀑布回放；不把设计目标说成最大在线人数。

## 6. 关键验证数据

- JS 契约测试：52/52；纯 Java 测试：8/8 类；隔离 MySQL：13/13 类。
- 识别 Smoke：12/12；`RecognitionPartialEval --assert` 通过；完整帧/局部/论文评测记于 [recognition-evaluation.md](recognition-evaluation.md)。
- 浏览器回归：`scripts/browser-verify.mjs` 本地 77/77；覆盖 BFCache、手机 dock、AI 引导、识图、API。
- 生产资源瀑布压测：
  - 仅同源资源：5 用户 P95 1.5s、10 用户 3.9s、25 用户 8.9s、50 用户 18.8s（无错误）、100 用户 60 个资源超时；
  - 含图床完整页面：5 用户 P95 5.1s、10 用户 8.5s。
  - 结论：无错误边界约 50 虚拟用户，但正常交互应按 5–10 个并发用户保守估计；详见 [capacity.md](capacity.md)。
- 生产 `/api/health`、`/api/catalog`、`/api/recognize`、图床资源已实测正常；生产 2 核 2G：Tomcat 50 线程、API 48、DB 10 连接、AI 2 运行位+64 排队、识别 4 并发。

## 7. PPT 建议结构（10–12 页）

1. **封面**：青绣知作——有来源的纹样数字博物馆与共创工坊。
2. **问题与目标**：资料散、图样来源难追溯、创作与展示断裂；目标是“浏览—识别—理解—创作—发布—反馈”闭环。
3. **页面全景**：首页/图鉴/识图/工坊/展厅/洞察，放一张 `home-1440.png` + 页面地图。
4. **数据与真实性**：50 枚素材、来源/许可/审核、AI 重绘标识、六维 DNA；引用 `heritage-sources.md`。
5. **识别算法**：双通道示意图 + FAST/Harris/RANSAC 流程 + 指标（98/95/0）；强调“局部裁剪也能识别”。
6. **固定角度快速通道**：`icon` vs `photo` 路由、pHash/dHash/颜色门槛、1.15ms vs 68–76ms 的边界。
7. **AI 助手与安全交互**：工具调用、白名单动作、确认弹层、评论草稿只填不发表；一张 AI 工作台/评论拟稿截图。
8. **数字共创与版本**：画布/图层/3D/纸样、保存/版本恢复/并发冲突；工坊截图。
9. **架构与数据模型**：上面架构图；Servlet/Service/Repository、MySQL、Node/Pi、图床/同源边界。
10. **工程化与测试**：52 JS、13 Java/MySQL、Smoke、浏览器验收、CI/检查脚本；放一页表格。
11. **容量与边界**：真实资源瀑布数据表 + “没有测试写入/AI/长时间稳定性”，主动讲短板比被问住好。
12. **总结与下一步**：可运行的闭环 + 已知限制（2C2G 单机、AI 2 并发、全局任务队列待实现、识别无独立手机实拍集）。

## 8. 五分钟 Demo 动线

1. 首页 → 图鉴筛选 → 打开一个纹样档案，指出原图/重绘对照、来源和图版。
2. 识图页上传局部图 → 结果卡显示 EXACT、局部匹配提示、候选/来源图版和 AI 视觉复核。
3. 工坊添加素材、变换/撤销、3D 预览、保存版本；说明“恢复历史会新增快照”。
4. 展厅打开作品评论/回复，展示 AI 评论草稿只填入评论框、不自动发表。
5. AI 工作台问一个资料问题，或展示工具/站点动作的白名单与确认。
6. 洞察页展示分类/色彩/来源图表，收束到“数据来自可追溯素材，不是虚构数据”。

## 9. 答辩时先承认的边界

- 2 核 2G 单机、无高可用；最大在线人数没有统一承诺，真实资源回放的可用容量约 5–10 并发用户；
- AI 运行位 2、识别并发 4、DB 连接 10，高并发会 429/排队；
- 跨页面多步 AI 任务队列只有设计稿；
- 识别指标是同源评测，没有独立手机实拍集；`center38` 86% 是短板；
- 图床是外部依赖，图床故障需运维回退本地；
- F2 的 Repository 迁移已完成，Service 层不再直接执行 SQL/JDBC；跨页面 AI 任务队列仍只有设计稿。

## 10. 维护要求

每次提交前至少检查：

- [ ] 页面/交互变化是否更新对应截图和本记录的功能地图；
- [ ] 识别算法/阈值/指标变化是否同步 [recognition-algorithm.md](recognition-algorithm.md)、[recognition-evaluation.md](recognition-evaluation.md)；
- [ ] 新增能力是否写入 [api.md](api.md)、[ai-architecture.md](ai-architecture.md) 和 [TASKS.md](../TASKS.md)；
- [ ] 设计稿不要写成“已实现”；容量/压测数字区分本机、生产、短时和长时间；
- [ ] 运行 `python -S scripts/check_project.py` 与对应测试，再提交。
