# 文档索引与维护规范

最后核对：2026-12-20

项目入口见根目录 [README.md](../README.md)。本文件只负责“文档怎么读、由谁维护、哪些仍是规范、哪些只是历史工作记录”，不复制功能规格和交付状态。

## 推荐阅读顺序

1. [README.md](../README.md)：项目是什么、怎么启动、怎么配置。
2. [TASKS.md](../TASKS.md)：**当前状态唯一来源**，包含已验证、未验证、暂停与下一步。
3. [产品定位](product-positioning.md)：范围和非目标。
4. [架构设计](architecture.md)：分层、模块、请求链路、部署与工程边界。
5. [设计规范](design.md)：品牌、视觉、组件、响应式、AI 悬浮框与交互。
6. [技术栈、方法与算法](tech-stack.md)：一页看懂技术栈、关键方法/算法、已实现与设计边界。
7. [API 契约](api.md)、[数据库设计](database.md)、[AI 架构](ai-architecture.md)。
8. [部署与发布](deployment.md)、[部署脚本说明](../deploy/README.md)、[数据库迁移说明](../database/README.md)、[交接协议](handoff.md)。
9. [亮点与加分项总表](highlights.md)：全部亮点/加分项及证据入口。
10. 按任务补充阅读：文化来源、素材范围、识别算法与评测、容量、Agent 循环等专项文档。

## 文档清单

| 文档 | 所有者 | 类型 | 说明 |
| --- | --- | --- | --- |
| [README.md](../README.md) | 项目入口 | 现行说明 | 面向开源/首次访问者的概览：能力、技术栈、算法速览、快速开始、部署/配置/文档入口；不承担详细规范 |
| [AGENTS.md](../AGENTS.md) | 协作规则 | 现行规范 | 技术边界、完成标准、代理行为 |
| [TASKS.md](../TASKS.md) | 交付状态 | 唯一状态 | 任务、证据、阻塞、下一步；不得在其他文档复制一整套状态表 |
| [product-positioning.md](product-positioning.md) | 产品范围 | 现行规范 | 定位、差异化、边界 |
| [architecture.md](architecture.md) | 架构 | 现行规范 | 模块、分层、关键数据流、部署和决策 |
| [tech-stack.md](tech-stack.md) | 技术栈/算法总览 | 现行说明 | 技术栈版本、关键方法/算法、已实现/演示/设计边界；细节链接到所有者文档 |
| [highlights.md](highlights.md) | 亮点总表 | 现行总览 | 全部亮点/加分项、证据文件、验证状态与边界 |
| [design.md](design.md) | 视觉与交互 | 现行规范 | 品牌、颜色、组件、响应式、动效、AI 悬浮框、档案馆 |
| [style-system.md](style-system.md) | Design token | 附录 | 只放 token 速查和验收，不另立设计体系 |
| [api.md](api.md) | HTTP 接口 | 现行规范 | 已实现接口、参数、错误码和未实现边界 |
| [database.md](database.md) | 数据库 | 现行规范 | 实体、字段职责、事务、迁移与权限 |
| [ai-architecture.md](ai-architecture.md) | Agent | 现行规范 | 工具契约、模型边界、预算、SSE、创作与导航 |
| [agent-task-queue.md](agent-task-queue.md) | Agent 设计 | 设计草案 | 跨页面 AI 任务队列：Task/Step/Lease、输出引用、确认与恢复；尚未实现 |
| [defense-qa.md](defense-qa.md) | 答辩资料 | 现行说明 | 技术问题、容量上限、单点风险、压测证据与答辩 Q&A |
| [development-record.md](development-record.md) | 项目记录 | 现行索引 | 开发里程碑、功能/截图证据、技术亮点、PPT 结构与演示动线 |
| [heritage-sources.md](heritage-sources.md) | 文化来源 | 现行规范 | 资料依据、许可、素材真实性边界 |
| [active-asset-scope-20261211.md](active-asset-scope-20261211.md) | 活动素材范围 | 现行范围记录 | 站点准入与隔离素材；日期口径以文件名和 TASKS 为准 |
| [deployment.md](deployment.md) | 部署 | 现行操作说明 | 本地/外部 Tomcat、AI 服务、Nginx 与静态同步、回滚 |
| [../deploy/README.md](../deploy/README.md) | 部署脚本 | 现行操作说明 | 环境检查、Unix/Windows 本地与远程部署、systemd 模板、参数与排障 |
| [../database/README.md](../database/README.md) | SQL 迁移 | 现行操作说明 | SQL 文件清单/顺序、migrate.sh/.ps1、baseline/回滚与全新库兼容说明 |
| [handoff.md](handoff.md) | 协作流程 | 现行规范 | 接手顺序、文件边界、浏览器通道 |
| [agent-loop.md](agent-loop.md) | Agent 设计 | 设计记录 | 创作循环、复核和状态机；完成状态看 TASKS |
| [recognition-algorithm.md](recognition-algorithm.md) | 识别算法 | 现行实现 | 全局 + 局部双通道召回 + 五尺度 ORB-lite/RANSAC + 轻量逻辑回归；实际链路与边界 |
| [recognition-evaluation.md](recognition-evaluation.md) | 识别评测 | 评测记录 | 50 素材 × 6 增强的 held-out 指标、阈值、限制 |
| [capacity.md](capacity.md) | 容量 | 历史测量记录 | 容量证据带日期，不能换算为上线保证 |
| [database-design.md](database-design.md) | 数据架构 | 设计说明 | 领域关系与演进；可执行结构仍以 `database/*.sql` 为准 |

## 状态标签

- **现行规范**：实现必须遵守；与代码/数据库冲突时先改实现或规范，不能两边长期不一致。
- **唯一状态**：只有 `TASKS.md` 能回答“现在做到哪一步、验证了什么、还差什么”。
- **设计记录**：记录设计依据和取舍；不能据此宣称已实现。
- **历史记录**：带日期、素材批次或测量条件，引用时必须保留日期和范围。

## 维护规则

1. **一个事实一个所有者。** 架构细节只在 `architecture.md`，接口细节只在 `api.md`，视觉规则只在 `design.md`，交付状态只在 `TASKS.md`。README 只做索引和概览。
2. **数量不复制。** 站点发布数、待审数、图床数、总览数分别属于不同统计口径，统一从 `TASKS.md` 与活动范围文档读取，不在 README、架构图或宣传语里重复写死。
3. **代码和 SQL 是执行事实。** 文档与实现不一致时，先修代码或迁移，再更新文档；不能只改文档把未实现说成已实现。
4. **链接使用相对路径。** 文内路径用仓库相对链接；部署主机、密钥、口令、内部 token 不进入文档。截图中的账号信息需要遮盖。
5. **标明日期与边界。** 历史素材、容量、AI 联调结论保留日期、环境、样本范围和未验证项；不要用旧数字回答当前数量。
6. **状态变化必须回到 TASKS。** 代码、部署、验证完成后更新 `TASKS.md` 的已完成/未完成/验证记录；重要决策写进架构或对应规范。
7. **不新增平行规范。** 需要补充时优先更新所有者文档；只有出现独立主题（例如部署操作）才新增文件，并在本索引登记。
8. **未验证就说未验证。** 编译通过不等于视觉验收；浏览器动作通过不等于真机触控通过；几何审查不等于多模态视觉审查。

## 与代码相关的快速索引

| 主题 | 文件 |
| --- | --- |
| 页面路由与 JSP 视图 | `src/main/java/cn/qingxiu/web/PageServlet.java`、`src/main/webapp/WEB-INF/views/` |
| 拦截链 | `SecurityFilter`、`CapacityFilter`、`PresenceFilter`、`WEB-INF/web.xml` |
| AI 运行与会话 | `AgentServlet`、`AiConversationService`、`ai-service/src/server.mjs` |
| AI 工具回环 | `AgentToolServlet`、`docs/ai-architecture.md` |
| 全站 AI 悬浮框 | `src/main/webapp/assets/js/ai-widget.js`、`assets/css/ai-widget.css` |
| AI 工作台（页面内直聊） | `src/main/webapp/assets/js/assistant.js`、`assets/js/chat-image.js`、`WEB-INF/views/pages/assistant.jsp` |
| 在线人数 | `PresenceService`、`PresenceFilter`、`ApiServlet` 的 `/api/presence` |
| 活动图片 | `assets/data/media-manifest.json`、`docs/deployment.md`（仓库默认全部使用本地资源） |
| 数据库迁移 | `database/001_schema.sql` 及 `database/003`—`019` 增量；运行器 `database/migrate.sh` / `.ps1` |
| 部署/环境检查 | `deploy/`、`deploy/README.md`、`start.sh` / `start.ps1` |
| 截图工具 | `scripts/screenshot.mjs`、`scripts/screenshot-presets.json` |

## 本轮检查记录（2026-12-20，开源发布整理）

- 新增 [tech-stack.md](tech-stack.md)、[deploy/README.md](../deploy/README.md)、[database/README.md](../database/README.md)、`CONTRIBUTING.md`、`SECURITY.md`、`LICENSE`、`.github/workflows/ci.yml`；README 改为面向开源/首次访问者的入口。
- SQL：补齐全新库 001→019 顺序初始化的兼容修复（004 幂等加列、005 空库安全解析/跳过、017 自包含来源/项目），并新增带 SHA-256 漂移检测的 `schema_migrations` 迁移器；002 演示种子仍手工隔离。
- 构建：`pom.xml` 显式补充 HikariCP 5.1.0 / slf4j-api 2.0.16 / slf4j-nop 2.0.16，修复全新环境 `bootstrap.py` 与 Maven WAR 构建缺失运行依赖的问题。
- 项目检查：`python -S scripts/check_project.py` 通过；Java/JSP 11109 行、JS 6994、CSS 4023（server/JS 61.37%，含 CSS 50.21%）。公开包已移除 AI 生成审查/审计过程文件、未启用 CNN 权重/脚本、历史图床映射与个人域名；部署默认使用本地资源。
