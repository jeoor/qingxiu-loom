# 文档索引

项目入口见根目录 [README.md](../README.md)。本文件说明文档阅读顺序与维护约定，不复制功能规格。

## 推荐阅读顺序

1. [README.md](../README.md)：项目是什么、怎么启动、怎么配置。
2. [产品定位](product-positioning.md)：范围与非目标。
3. [架构设计](architecture.md)：Java/JSP 分层、模块、请求链路与部署。
4. [设计规范](design.md)：品牌、视觉、组件、响应式与交互。
5. [技术栈与算法](tech-stack.md)：技术选型、关键算法与边界。
6. [API 契约](api.md)、[数据库设计](database.md)、[AI 架构](ai-architecture.md)。
7. [部署与发布](deployment.md)、[容量与并发上限](capacity.md)、[部署脚本说明](../deploy/README.md)、[数据库迁移说明](../database/README.md)。
8. [来源清单](heritage-sources.md)、[识别算法](recognition-algorithm.md)。

## 文档清单

| 文档 | 说明 |
| --- | --- |
| [README.md](../README.md) | 项目入口、功能地图、快速开始与文档入口 |
| [product-positioning.md](product-positioning.md) | 产品定位、范围与差异化 |
| [architecture.md](architecture.md) | 分层、模块、数据流与部署边界 |
| [tech-stack.md](tech-stack.md) | 技术栈、关键方法与算法 |
| [design.md](design.md) | 视觉、组件与交互规范 |
| [style-system.md](style-system.md) | 设计 token 速查与验收 |
| [api.md](api.md) | HTTP 接口、参数与错误码 |
| [database.md](database.md) | 数据库实体、计算口径与迁移 |
| [ai-architecture.md](ai-architecture.md) | Agent 工具契约、计划协议与权限边界 |
| [heritage-sources.md](heritage-sources.md) | 文化资料依据与素材真实性边界 |
| [deployment.md](deployment.md) | 本地与生产部署、备份与回滚 |
| [capacity.md](capacity.md) | 当前并发上限、过载行为与“最大访问量”口径 |
| [recognition-algorithm.md](recognition-algorithm.md) | 识别算法链路与边界 |
| [../training/recognition/README.md](../training/recognition/README.md) | 轻量纹样 CNN 的训练、权重与接入 |
| [../deploy/README.md](../deploy/README.md) | 部署脚本与模板 |
| [../database/README.md](../database/README.md) | SQL 迁移说明 |

## 维护规则

1. 一个事实一个所有者：架构、接口、数据库、设计、部署分别维护在对应文档。
2. 代码与 SQL 是执行事实；文档与实现不一致时先修代码或迁移，再更新文档。
3. 文内链接使用相对路径；部署主机、密钥、口令、内部 token 不进入文档。
4. 保留测量日期与适用边界，不把旧数据当作当前值。
5. 未验证就写未验证；不要把设计规划写成已实现能力。

## 与代码相关的快速索引

| 主题 | 文件 |
| --- | --- |
| 页面路由与 JSP 视图 | `src/main/java/cn/qingxiu/web/PageServlet.java`、`src/main/webapp/WEB-INF/views/` |
| 拦截链 | `SecurityFilter`、`CapacityFilter`、`PresenceFilter`、`WEB-INF/web.xml` |
| AI 运行与会话 | `AgentServlet`、`AiConversationService`、`ai-service/src/server.mjs` |
| AI 工具回环 | `AgentToolServlet`、`docs/ai-architecture.md` |
| 全站 AI 悬浮框 | `src/main/webapp/assets/js/ai-widget.js`、`assets/css/ai-widget.css` |
| 数据库迁移 | `database/001_schema.sql` 及后续增量；`database/migrate.sh` / `.ps1` |
| 部署脚本 | `deploy/`、`deploy/README.md`、`start.sh` / `start.ps1`、发布包 `install.sh`（Linux 服务器）与发布包本机 `start.sh` / `start.ps1` |
