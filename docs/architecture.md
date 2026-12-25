# 项目架构设计

版本：v2，2026-12-03；当前实现补充：2026-12-15。本文定义架构与实现边界；实际完成度见 [实施状态](../TASKS.md)。用户补充约束：Java/JSP 必须占主体，视觉 Demo 的前端临时实现不能直接作为最终架构交付。

## 1. 产品边界与验收主线

青绣知作（项目包名 `qingxiu-dna`）面向课程演示、非遗兴趣学习和纹样共创。核心产物是**有来源、可筛选、可编辑、可恢复的纹样作品**。

主线：数字展厅 → 纹样图鉴/图片入口 → 六维 DNA → 共创工坊 → 保存与版本恢复 → 数据洞察。游客可以使用临时空间；注册用户管理自己的作品；管理员审核内容和维护素材。三类权限必须通过服务端校验。

| 阶段 | 包含 | 不作为本阶段前提 |
| --- | --- | --- |
| A：架构基线 | 协作约定、架构、数据库 SQL、API 与视觉契约、可启动骨架 | 完整业务系统 |
| B：可演示闭环 | 图鉴、样例 DNA、主色提取、参数编辑、导出、演示存储、来源标记、联动图表 | 云服务、地图 Key、视觉模型 |
| C：真实持久化 | MySQL DAO、账号、作品与版本事务、权限、后台基础维护 | 分布式服务 |
| D：真实 AI | DeepSeek 文本解释与创意建议、任务状态、超时与重试、人工审核 | 自研模型、训练模型 |
| E：扩展 | 视觉模型、来源可靠的地域图、知识关系检索、作品广场 | 首轮演示阻塞条件 |

## 2. 技术栈与选择依据

| 层 | 选择 | 理由 |
| --- | --- | --- |
| 语言与构建 | Java 17 基线、Maven WAR | 符合 Java Web 课程，可外部 Tomcat 部署 |
| 容器与页面 | Tomcat 10.1、Jakarta Servlet 6、JSP 3.1 | 保留 Servlet / Filter / Session 教学结构 |
| 前端 | 原生 ES Modules、Fetch、CSS、SVG / Canvas；工坊局部 Three.js | 编辑反馈即时，3D 视图按需加载，不改变 Java Web 结构 |
| 可视化 | Apache ECharts，本地锁定发行文件 | 趋势、分类、色彩与关系图共用数据模型，离线演示不依赖 CDN |
| 数据访问 | JDBC、PreparedStatement、Service 事务 | SQL 与事务可直接讲解和验收 |
| 数据库 | MySQL 8.0.16+ / 建议 8.4 LTS、InnoDB、utf8mb4 | 支持外键、JSON、检查约束与事务 |
| JSON | Gson；领域 DTO 显式校验 | HTTP 和 AI JSON 边界统一，不将任意 Map 直接入库 |
| AI | Tomcat 内部适配器 → Pi Agent SDK 服务 → DeepSeek | 复用现成 Agent 循环、工具执行与模型适配，Tomcat 保持业务权威；统一创作架构见 [AI 架构 §9](ai-architecture.md#9-统一创作-agent-架构2026-12-07-设计) |
| 运行方式 | 嵌入式 Tomcat 本机开发；外部 Tomcat WAR | 共用业务代码，减少环境门槛 |

首版不用 Spring、ORM、前端框架、Redis 和消息队列。线程池完成课程规模的异步 AI 任务；需要跨实例运行时再替换任务执行器，不提前建设分布式调度。

### 2.1 Java/JSP 主体约束

 最终采用 **Servlet 控制器 → Java 页面模型/业务 Service → JSP 视图**，Java/JSP 同时承担页面和业务。业务页面已由 `PageServlet` 服务端渲染，`assets/js/site.js` 只做分页面增强；旧 `index.jsp + app.js` hash 路由已移除。下表规定各层职责与当前实现边界。

| 层 | 必须承担的实际工作 | 验收依据 |
| --- | --- | --- |
| JSP 视图 | 展厅、图鉴、纹样档案、工坊框架、作品、洞察、AI 工作台与个人中心；导航/页脚/来源状态等公共片段 | 查看初始 HTML 可见页面标题、主体结构及有数据页面的首批内容，不是空容器等待 JS 拼装整页 |
| Servlet / Filter | 页面路由、请求参数转换、页面模型装配、JSON 接口、会话/CSRF/权限、统一 HTTP 错误 | 页面和接口共用业务 Service；不能依赖前端隐藏按钮保证权限 |
| Java Service / DAO | 资料与证据查询、设计 Schema 校验、作品与版本事务、用户与偏好、统计聚合、上传校验、Agent 任务/授权/审计 | 浏览器绕过客户端校验仍受同样约束；Service 不依赖 Servlet |
| 浏览器 JS | 图片对象即时变换、撤销重做、Three.js、ECharts、上传预览、弹窗、异步刷新和本地导出 | 复用 Fabric/Three/ECharts；服务端再次校验保存的数据；不在 app.js 内保留整站业务和页面模板 |
| Pi 内部服务 | 复用 SDK 的模型适配、Agent 循环、工具调用与取消 | 不直连 MySQL，不成为作品/权限/文化证据的第二套业务权威；工具调用回 Java 服务 |

**规模辅助目标**：最终自有功能代码中 `Java + JSP/JSPF/tag` 至少占 `Java + JSP/JSPF/tag + JavaScript/TypeScript` 的 50%。这是本项目内部实施目标，并非已知的老师评分标准或当前结果。统计排除 vendor、第三方依赖、编译/生成文件、测试、纯 CSS、JSON/SQL 数据、空行/纯注释及重复或空壳代码；以同一格式化口径复核，记录工具与排除项。行数仅是辅助信号，职责验收为主；不能因原型压缩成单行而声称占比达标，也不能为了数字拆空类、复制模板或自行重写现成库。

**页面目录与路由目标**：公共片段放 `WEB-INF/views/fragments/`，业务 JSP 放 `WEB-INF/views/pages/`，由白名单路由 Servlet `forward`，不让请求参数直接拼接 JSP 路径。JSP 使用 EL 和转义输出；集合/条件优先标准标签，依赖版本在实施时核验后再加入 POM，不用大量 Java scriptlet。数据模型通过 request attribute 提供，密钥和内部凭据不进入页面。

| 页面目标 | 建议路径 | 服务端页面模型与浏览器增强 |
| --- | --- | --- |
| 展厅 / 图鉴 | `/`、`/catalog` | 展示素材、来源标签、首批内容/筛选结果；JS 提供即时筛选与快速档案 |
| 纹样档案 | `/patterns/{id}` | 六维条目与逐字段依据；JS 提供图像查看和添加到工坊 |
| 共创工坊 | `/studio` | 素材列表、工具/属性框架及受控初始设计；Fabric/Three 处理即时画布 |
| 作品 / 洞察 | `/works`、`/insights` | 服务端作品摘要/权限与聚合页面模型；JS 提供版本操作与 ECharts |
| AI / 个人中心 | `/assistant`、`/account` | 任务/来源/偏好页面；视觉阶段明确为演示，真实数据接入另行验收 |

**迁移顺序**：保留可启动 Demo → 用现有演示资料完成首个图鉴 `Servlet + Java ViewModel + JSP` 页面 → 提取公共片段并迁移其余页面 → 把入口收敛为分页面增强模块 → 视觉检查后落实 Service/DAO 和 Pi 工具。保留旧 `#/...` 链接到新页面的受控映射；跨页面离开工坊前保存/提示未保存稿，不能因迁移破坏旧稿、版本或导出。JSP 与 API 复用同一资料服务和 DTO，不能各自维护一套样例 JSON。每迁移一页做桌面/手机截图及已有操作回归，不一次性重写整站。

Java/JSP 视图迁移属于视觉实现的一部分；账号与作品/版本持久化已在后续阶段接入，但仍不引入付费模型前置依赖。Node/Pi 不设为视觉 Demo 启动前提。

### 2.2 全站交互补充（2026-12-15）

- **AI 入口**：`fragments/ai-widget.jsp` 由原生模块 `ai-widget.js` 挂载到每个页面；桌面默认印章球 + 情境气泡，移动端单行胶囊 + 滚动隐藏。对话通过 `POST /api/agent/runs` 与 SSE 流式返回，跨页状态放 `sessionStorage`。
- **站点级 AI 命令路由（2026-12-19）**：AI 通过 `submit_site_plan` 提交 route + actions，Java `SiteCommandService` 校验并持久化，浏览器 `site-commands.js` 统一导航/确认/执行/回执；旧 `navigate_page` 已移除。AI 纹样结果使用 `assetId`，不使用 MySQL 数字主键；旧 `/patterns/{数字}` 由 `PageServlet` 重定向到 asset 页面。
- **AI 工作台**：`/assistant` 在页面内直接对话并按时间分组显示历史会话，支持上传/粘贴/拖放图片；浏览器只发 384px JPEG 缩略图到局部+全局纹样识别接口，结果作为文本线索；会话标题由 AI 根据对话内容自动生成；该页不挂载全站悬浮球。
- **在线人数**：`PresenceFilter` + `PresenceService` 在 JVM 内存中统计最近 2 分钟的正常浏览器页面 Session；心跳不创建 Session，排除 Headless/API 探测；不建 WebSocket，不访问数据库。
- **图片与视觉边界**：图片在浏览器 Canvas 压缩为 384px JPEG 缩略图；本地识别为全局颜色/方向描述子 + 全库局部 ORB-lite 关键点投票的双通道召回，再做五尺度 ORB-lite/RANSAC 相似变换、10 维逻辑回归融合与几何/局部支持门槛（局部特征模式在 2026-12-24 加入，支持画面只含部分花纹）；同一缩略图经现有全局 DeepSeek（`DEEPSEEK_API_KEY`、`DEEPSEEK_MODEL=deepseek-flash`，走 `/api/agent/runs` → `ai-service`）作为图像输入做视觉对照/复核；不另设独立多模态视觉模型或第二套密钥。
- **部署**：线上 HTTPS Nginx → 外部 Tomcat（ROOT 上下文）→ MySQL；静态资源目录 `/var/www/qingxiu-assets`；AI 服务为独立 `qingxiu-ai` systemd 进程，只监听回环 8787。操作见 [部署与发布](deployment.md)。

## 3. 系统总图

```mermaid
flowchart TB
    Visitor[访客 / 用户 / 管理员] --> Browser[浏览器：JSP 服务端页面 + 局部 ES Modules]
    Browser --> Editor[Fabric 图片对象编辑 / Canvas 导出 / Three.js]
    Browser --> Charts[ECharts 与统一筛选状态]
    Browser -->|同源 Fetch / Session / CSRF| Filters[编码 / 会话 / CSRF / 权限 Filter]
    subgraph Tomcat[Tomcat 10.1 · 模块化单体]
        Filters --> Controllers[Servlet Controllers]
        Controllers --> Services[业务 Services / DTO 校验 / 事务]
        Controllers --> Views[JSP 业务视图 / 公共片段]
        Views --> Browser
        Services --> Repositories[DAO / Repository]
        Services --> TaskRunner[有界 AI 任务执行器]
        TaskRunner --> AIAdapter[Pi 服务适配器]
    end
    Repositories -->|JDBC| DB[(MySQL)]
    Repositories --> Demo[明确标注的演示 Repository]
    Services --> Files[webroot 外本地文件存储]
    AIAdapter --> Pi[Pi Agent SDK · 内部 Node 服务]
    Pi -->|HTTPS / 后端密钥| DeepSeek[DeepSeek API]
```

账号/作品等业务数据在启用 MySQL 时以 MySQL 为准，未配置 DB 时才是明确标注的演示/本地存储；启用了 MySQL 而运行期故障时返回 503，不把数据偷偷保存到另一套存储。**活动目录（catalog）是例外且行为统一**：JSP、REST、Agent 工具和识别索引都读取同一份已核验 manifest 的 `CatalogSnapshot`（见 §4.1），不会因 DB 开关在不同入口看到不同集合。AI 故障不阻断本地编辑与导出。

## 4. 模块职责与依赖方向

| 模块 | 责任 | 关键接口/对象 | 不负责 |
| --- | --- | --- | --- |
| identity | 注册登录、访客 principal、Session、角色 | `CurrentUser`、`AuthService`、`PasswordHasher` | 作品归属规则 |
| catalog | 项目、纹样、分类、地域、来源查询 | `CatalogService`、`CatalogRepository`、`CuratedCatalogRepository` | AI 推断事实；后台 pattern 表的未核验行 |
| dna | 六维结果、标签归一化、来源与审核 | `DnaService`、`DnaDocument` | 生成整张作品 |
| ai | 任务、配额、超时、文本解释与建议 | `AiTaskService`、`TextAiProvider` | 直接写文化事实表 |
| studio | 作品 JSON 校验、草稿、快照、恢复 | `WorkService`、`DesignDocument` | 浏览器逐帧渲染 |
| analytics | 筛选与聚合、统计来源、关系图数据 | `AnalyticsService`、`AnalyticsFilter` | 在各图表随机造数 |
| community | 收藏、点赞、作品发布与审核 | `CommunityService` | 绕过权限直接公开草稿 |
| admin | 项目/纹样维护、审核与审计 | `AdminService`、`AuditLog` | 对所有用户开放演示管理员 |
| storage | 上传校验、受控文件路径、资源读取 | `MediaService`、`FileStorage` | 执行或直接内联用户 SVG |

依赖从 HTTP → Service → Repository/外部适配器。当前已落地 `domain`（`CatalogEntry`/`CatalogSource`/`CatalogPlate`/`CatalogSnapshot`）与 `repository`（`CatalogRepository`、`CuratedCatalogRepository`、`WorkRepository`、`LegacyCatalogLookup`）包：Servlet 不再执行目录/作品 SQL（`ApiServlet` 仅保留健康检查连接探测），`WorkService.list`/删除和账号注销共用 `WorkRepository`，历史恢复重新走同一 `sanitizeDesign`。`AuthService`/`CommunityService`/`NotificationService` 等仍保留部分 JDBC，按同一端口方向渐进迁移；不为此建空壳 DAO 或重写为 Spring/微服务。Service 不依赖 Servlet API；Repository 不引用 HTTP Session；浏览器不直接连接数据库或第三方 AI。

初始演示可用一个薄 `ApiServlet` 分派路由，业务逐步落到上述 Service；业务增多后按模块拆 Servlet，不让单个控制器发展成混合业务的大文件。页面请求由独立 PageServlet 选择受控 JSP 并装配 ViewModel；JSON API 与页面共享 Service，不通过服务器 HTTP 自调用拼接数据。

### 4.1 目录事实源与迁移边界（2026-12-25）

- **当前唯一活动目录**：`CuratedCatalogRepository` 读取 `pattern-evidence.json`/`media-manifest.json`/`patterns.json`/`source-plates.json`，校验来源、许可、可展示变体与本地图片路径后生成不可变 `CatalogSnapshot`（含内容 hash `version`）。`CatalogService` 只做查询与统一 DTO 投影；`/api/catalog`、JSP 图鉴、Agent `search_motif_assets`/`get_pattern_dna` 与识别索引都从它取数，来源/许可不再由工具层写死。
- **MySQL `pattern` 表的定位**：目前是后台审核/统计投影，缺少逐条 `attribution`、`originEvidence`、展示变体与统一许可字段；因此**不把它直接当作活动目录**，避免 REST/JSP/Agent 静默切换成字段不完整的集合。
- **迁移方案（未静默切换）**：若将来改以 MySQL 为活动目录，先新增/回填 provenance、display variant、source/license 字段并编写 `JdbcCatalogRepository` 实现同一 `CatalogRepository`/`CatalogSnapshot` 契约；用同一组 DTO 契约测试验证 DEMO/MYSQL 项字段一致，再通过显式配置切换读取适配器。`LegacyCatalogLookup` 仅用于旧 `/patterns/{数字}` 链接重定向。

## 5. 工程目录

下面是目标目录与当前实现的对应关系。已建立 `config`、`domain`、`repository`、`service`、`tools`、`web`；`dto`/`demo`/`ai`/`storage` 等仍是目标，按实际需要逐步落地，不建空壳包。

```text
项目根目录/
├─ AGENTS.md                     # 唯一协作规则
├─ README.md                    # 环境、启动与配置
├─ pom.xml                      # Maven WAR 与锁定依赖
├─ start.ps1                    # 本机开发启动
├─ config/
│  ├─ application.example.properties
│  └─ local.properties          # 本地私有，忽略提交
├─ database/
│  ├─ 001_schema.sql            # 初始结构，不覆盖已有库
│  └─ 002_demo_seed.sql         # 明确标注的演示内容
├─ docs/
│  ├─ architecture.md / database.md / api.md
│  ├─ design.md / ../TASKS.md
│  └─ concepts/home-v1.png      # 生成式视觉参考，非成品 UI
├─ scripts/bootstrap.py        # 从 POM 准备依赖并编译
├─ src/main/java/cn/qingxiu/
│  ├─ Bootstrap.java
│  ├─ config/AppConfig.java
│  ├─ web/                      # Servlet、Filter、HTTP 错误映射
│  ├─ domain/                   # 当前：CatalogEntry/CatalogSource/CatalogPlate/CatalogSnapshot
│  ├─ service/                  # 业务、权限、事务边界（部分服务仍含 JDBC，渐进迁移）
│  ├─ repository/               # 当前：CatalogRepository/CuratedCatalogRepository/WorkRepository/LegacyCatalogLookup
│  ├─ dto/                      # 目标：请求/响应 DTO（当前目录 DTO 由 CatalogService.itemPayload 生成）
│  ├─ demo/                     # 目标：实现同一 Repository 契约的演示数据
│  ├─ ai/                       # 目标：DeepSeek 适配器、任务执行器（当前由 Node/Pi 承担）
│  └─ storage/                  # 目标：文件校验与受控存储（当前 ProfileService 本地路径）
├─ src/main/webapp/
│  ├─ index.jsp                 # 受控入口，仅做转跳/承载；业务页面在 WEB-INF/views
│  ├─ assets/css/               # tokens、基础、组件、页面
│  ├─ assets/js/                # 浏览器增强模块
│  │  ├─ site.js                # 全站导航、弹窗、收藏等增强
│  │  ├─ studio.js / editor-page.js / pattern-editor.js / arrangement*.js
│  │  ├─ raster-assets.js / work-store.js / hat-pattern.js（3D 纸帽 + A4 打印）
│  │  └─ insights.js / assistant.js / account.js / api.js
│  ├─ assets/vendor/            # 锁定 ECharts 与许可
│  └─ WEB-INF/
│     ├─ web.xml
│     └─ views/                 # 请求不能直接访问的 JSP 业务视图
│        ├─ pages/              # home / catalog / pattern / plate / studio / works / insights / assistant / account
│        └─ fragments/          # navigation / footer / sources / plate-grid / document-cards
├─ src/test/                    # 领域、事务、归属、API 测试
├─ tests/e2e/                   # 浏览器主线与响应式
├─ .tools/                      # 本项目依赖缓存，忽略提交
├─ .runtime/                    # Tomcat 临时数据 / 隔离验证，忽略提交
└─ target/                      # classes / WAR，忽略提交
```

正式上传目录通过 `UPLOAD_DIR` 指定，位于 webroot 外；部署默认值由后续存储模块确定。请求根路径从 JSP 上下文注入，禁止把接口与素材写死成站点根 `/api`，以兼容 `/qingxiu/`。

## 6. 关键数据流

### 6.1 图片与 DNA：区分观察和解释

首轮无需视觉模型的可验证路线：上传 → 校验/解码 → 浏览器或后端提取主色 → 用户选择纹样类别/构图 → 形成样例 DNA → 可选调用 DeepSeek 解释已提供的信息。主色提取不推导地域、族属或文化含义。

若进入“样例分析”，任务明确为 `DEMO_ANALYSIS`，输出 `SIMULATED`；不能用上传任意图片后固定返回牡丹 DNA 的方式声称真实识别。真实图像分析需要另一个 `VisionProvider`，其识别结果仍待文化来源校验。

六维 DNA 包括结构化 `dna_json`、关联标签、来源 ID、版本与审核状态。数据库字段和规范见 [数据库设计](database.md)。

### 6.2 DeepSeek 异步任务

```mermaid
sequenceDiagram
    participant UI as 浏览器
    participant API as Servlet
    participant Task as AiTaskService
    participant DB as Repository
    participant AI as DeepSeek
    UI->>API: POST /api/ai/tasks + CSRF + 输入
    API->>Task: 校验类型/长度/权限/配额
    Task->>DB: 持久化 QUEUED
    API-->>UI: 202 + taskId
    Task->>DB: 更新 RUNNING
    Task->>AI: 文本消息；不发送未经支持的图片
    loop 非终态时轮询，离开页面即停止
        UI->>API: GET /api/ai/tasks/{id}
        API-->>UI: 本会话可见的状态
    end
    AI-->>Task: 文本或 JSON
    Task->>Task: Schema、枚举、长度与内容校验
    Task->>DB: SUCCEEDED + AI_GENERATED + 待审结果
    UI->>API: GET task
    API-->>UI: 结构化解释/建议 + 来源提醒
```

任务状态：`QUEUED → RUNNING → SUCCEEDED / FAILED / TIMED_OUT / CANCELLED`。演示降级创建独立的演示任务并关联原任务，不把失败任务改成“真实 AI 成功”。

首版只读 Agent 实测：Node 服务并发 2、每会话同时 1 个、Node 55 秒/Java 75 秒、4 个模型回合/6 次工具；10 分钟 5 次提交限流、队列上限与持久化任务表仍未实现。付费 POST 不做透明自动重试，显式重试新建 runId；应用重启后内存运行状态丢失，UI 不把它写成已恢复。

### 6.3 工坊编辑与版本恢复

`DesignDocument` 包含 `schemaVersion`、基础纹样 ID、画布尺寸/背景、对象及变换、配色、阵列。资源使用受控 ID，不允许设计 JSON 注入任意 SVG、脚本或外部 URL。

当前视觉编辑器的 JSON 已升级为 `schemaVersion:3`：`canvas:{width,height,background}` 与 `objects:[{id,asset,left,top,width,angle,flipX,flipY}]` 分离，首版尺寸为正方形 300–1200 逻辑单位。平面、3D 和 PNG 合成器使用同一画布模型。旧稿的未核验对象保留到 `archivedObjects`，不绘制、不重新启用；旧版本记录不覆盖。服务端正式保存时还需按同一契约重新验来源、范围与归属，当前浏览器门禁不能代替该工作。

辅助排布属于用户可选建议：选中图案 → 调整数量/行列/间距 → 完整画布预览 → 确认应用 → 一个可撤销命令。保留其他对象，保持所选图案的朝向；为适应画布而缩小/移动排布中心时在预览说明。取消或预览失败不修改草稿。合格素材缺失时禁用入口，不用临时假图填充。

浏览器统一命令历史维护撤销/重做，连续拖动合并为一个命令；1 秒防抖自动保存，显式快照独立触发。请求附 `expectedRevision`，响应回写新 revision；旧响应不得覆盖新本地状态。

恢复历史采用事务：校验作品归属 → 锁定作品 → 校验 revision → 读取该作品历史快照 → 插入新快照并记录 `restored_from_id` → 更新工作副本/revision → 提交。版本序号和设计更新同事务分配。详见 [数据库事务](database.md#事务与一致性)。

### 6.4 可视化共享筛选

所有图表使用 `AnalyticsFilter { regionId, category, sourceType, from, to }`。时间边界用 UTC 半开区间 `[from,to)`；界面按 Asia/Shanghai 展示。变更筛选后 AbortController 取消旧请求，使用请求序号拒绝过期响应。

后端一次返回同一口径的 KPI、趋势、类别、地区、色彩和关系数据，附 `generatedAt`、`sourceBreakdown`、筛选条件、指标定义。图表点选回写 store 后统一刷新；保存筛选到 URL 便于演示复现。ECharts 容器用 ResizeObserver，自页面卸载时 dispose；无数据绘制空态，不造默认数字。

## 7. 部署、配置与故障策略

| 场景 | 行为 |
| --- | --- |
| 未设置 DB_URL | 开启显式 DEMO 模式；临时会话隔离；内存重启丢失须说明 |
| 设置 DB_URL 但连接失败 | 健康状态降级、业务 503；不静默切到内存 |
| 未设置 DeepSeek key | 保留图鉴/工坊/导出；AI 文本功能提示未配置并可主动选择样例 |
| DeepSeek 失败/限流 | 任务明确终态、重试操作与错误原因分类；不中断当前设计 |
| 地图数据/Key 不可用 | 使用地域列表与统计；未经核验不绘制“青海真实边界” |
| 保存冲突 | 返回 409；保留本地草稿，允许重新加载或另存 |
| 上传不合格 | 文件级提示；不创建成功资源记录 |
| 网络离线 | 编辑与本地导出继续；未同步状态可见，不伪装已保存 |

当前部署：HTTPS Nginx → 外部 Tomcat → MySQL；MySQL 不向浏览器暴露，应用账号只做 DML；数据库 schema 迁移由独立管理员执行。**活动图片随 WAR 由 Tomcat 本地提供（默认不需要图床/CDN）**；AI 为独立 Node/Pi 服务，模型调用只发生在 Node 侧——旧 `POST /api/ai/explain` 已下线并返回 410。Nginx 示例覆盖 `X-Real-IP`/`X-Forwarded-For` 为 `$remote_addr`；应用仅在 TCP 对端属于 `TRUSTED_PROXIES`（默认 `127.0.0.1/32,::1/128`）时读取转发头，直连客户端伪造的头不会改变游客身份或试用配额。发布与回滚步骤见 [部署与发布](deployment.md)。

## 8. 安全与非功能验收

资源归属、角色、CSRF、JSON/上传校验、SQL 参数化、XSS 和密钥隔离是业务边界，不只依赖页面隐藏。上传体积建议 ≤5 MiB、解码像素 ≤2000 万；列表 `pageSize` 限 1–50；AI 输入 ≤4000 字、输出长度限制；匿名主体和登录主体均做限流。精确常量后续在配置与验证器中集中维护。

性能目标而非当前实测：普通本机列表查询 p95 <500ms；编辑变换本地即时反馈；AI 状态创建 <1s 返回；首屏主要图片按实际显示尺寸压缩；浏览器隐藏页停止无用动画与轮询。测量与实际设备证据归实施状态，不能直接宣称已经达标。

## 9. 关键决策记录

| 日期 | 决策 | 依据与重访条件 |
| --- | --- | --- |
| 2026-12-03 | Tomcat 模块化单体 + JSP/Servlet/JDBC | 用户明确 Java Web 路线；课程规模无需服务拆分 |
| 2026-12-03 | 原生前端 + SVG / Canvas + ECharts | 快速演示且可解释交互与算法；已有需求不足以引入前端框架 |
| 2026-12-03 | MySQL 正式数据、演示存储独立切换 | 既能快速展示，又保证持久化结果可信；多实例时重访内存模式 |
| 2026-12-03 | DeepSeek 首先做文本解释与创意建议 | 用户指定接入；真实视觉能力需单独核验接入 |
| 2026-12-03 | 设计 JSON + 不可变历史快照 + revision | 支持再次编辑、恢复与并发冲突检测 |
| 2026-12-03 | 概念图只作为设计参考 | 生成图像不代表真实非遗资料，也不代表界面已实现 |
| 2026-12-03 | 用户后续纠正：优先直接复用 Pi SDK | 不自行实现通用 Agent 循环/工作流引擎；当前只交付视觉，AI 服务在视觉检查后接入；现有简短 HTTP 文本接口届时替换 |
| 2026-12-03 | Java/JSP 承担主体页面和业务，原型逐页迁移至 Servlet MVC | 用户强调 Java/JSP 占比；复用前端交互库，Pi 仅作内部 Agent 运行时；职责与辅助规模双重验收，禁止凑行数 |
| 2026-12-25 | 活动目录统一为 curated snapshot；MySQL pattern 表暂作后台投影 | 避免 JSP/REST/Agent/识别各取一套集合或静默切换字段不全的存储；迁移需先补 provenance/display 字段与同契约适配器 |
| 2026-12-25 | 下线 Java Servlet 直连 DeepSeek 的 `/api/ai/explain` | 统一走 `/api/agent/runs` → Node/Pi，保留游客试用、审计、超时与配额边界 |
| 2026-12-25 | 首管理员注册使用 MySQL 命名锁 + 单事务 | 空库并发注册只能产生一个 ADMIN；不依赖部署者人工抢占 |
| 2026-12-25 | 游客身份只信任受控代理的转发头 | 默认仅信任回环 Nginx；直连 Tomcat 时忽略客户端自带 `X-Forwarded-For` |
| 2026-12-25 | 识别降级可见、索引按目录内容版本缓存 | `diagnostics`/健康检查/响应暴露失败清单与模型 fallback；目录变更自动失效缓存 |

## 10. 已查询的官方资料

通过 Context7 查询 Tomcat、ECharts、DeepSeek 与 MySQL 后形成以上方案；具体业务架构是本项目的工程设计，不是官方强制要求。

- [Tomcat 10.1 文档](https://tomcat.apache.org/tomcat-10.1-doc/index.html)：容器及 Jakarta 版本。
- [ECharts 初始化](https://echarts.apache.org/handbook/en/get-started/)与[容器生命周期](https://echarts.apache.org/handbook/en/concepts/chart-size/)：初始化、resize、dispose。
- [DeepSeek 创建对话](https://api-docs.deepseek.com/api/create-chat-completion/)：后端 Bearer 认证、消息、模型参数与响应；模型 ID 可随账号和服务更新。
- [MySQL CREATE TABLE](https://dev.mysql.com/doc/refman/8.4/en/create-table.html)：InnoDB、索引与字段约束。


## 11. 当前实现边界与降错规则（2026-12-10）

### 11.1 请求与职责

| 入口 | Servlet / Service | 单一职责 |
| --- | --- | --- |
| 页面 | `PageServlet` → `CatalogService`/`CommunityService`/`AiConversationService` | 只装配页面模型，不直接执行写事务 |
| 账户 | `AuthServlet` → `AuthService` + `RememberService` | Session、记住令牌、密码哈希 |
| 资料/作品 | `WorkServlet` → `WorkService` | 作品、版本、owner 校验、发表/撤回 |
| 社区 | `CommunityServlet` → `CommunityService` | 公开读取、点赞、评论；不返回私密作品 |
| AI | `AgentServlet` → `Pi 服务` + `AiConversationService` | Java 持有会话/上下文/加密；Pi 只做模型与工具循环 |
| 安全设置 | `ProfileServlet` → `ProfileService`/`AccountSecurityService` | 昵称、头像、密码；邮件验证码暂缓 |

**认证唯一事实源是服务端 `HttpSession`。** 浏览器 `connect()`/`session.authenticated` 只用于显示和交互降级，不能作为权限判断；页面按钮隐藏不是权限。所有写接口继续由 `SecurityFilter` 校验 CSRF，Service 再校验 owner。

### 11.2 缓存与资源版本

- HTML 由 `SecurityFilter` 设置 `Cache-Control: no-store, no-cache, must-revalidate`，避免浏览器持有旧 JSP 壳。
- 静态资源使用 `?v=` 版本化；样式入口统一先加载 `assets/css/tokens.css`。
- `site.js` 只做分页面动态模块加载，页面模块不复制整页 HTML 模板；模块路径必须带版本。
- `scripts/check_project.py` 现在检查：
  - JSP 中 `${base}...css/js` 引用的文件是否存在；
  - `assets/js/*.js` 的静态/动态 ES import 是否存在；
  - JS 语法、文档链接、JSON/XML；
  - Java/JSP 规模门槛。

这不能替代浏览器验收，但可以在发布前直接拦住“路径写错/漏打包/旧版本”这类最常见的坏页面。

### 11.3 CSS 与组件

- 间距、控件高度、圆角、对话留白统一在 `assets/css/tokens.css`，使用 `--ui-space-*` 命名空间，避免和 `app.css` 已有的 `--space-6:24px` 冲突。
- 新组件优先引用 `--layout-gutter`、`--ui-space-*`、`--control-height`；禁止在组件内另起一套近似 padding。
- 账户设置输入/下拉、对话输入区已经开始使用 tokens；旧页面逐步迁移，不做一次性全局替换。

### 11.4 会话、上下文与隐私

- `ai_conversation` / `ai_message` 按用户隔离；正文和滚动摘要 AES-256-GCM 密文入库，密钥只在服务器环境变量。
- 上下文 = 摘要 + 最近 6 条，硬预算 3000 字符；未压缩达到 10 条后由独立单线程生成 ≤300 字摘要。
- 邮箱换绑/验证码不在当前 UI 露出；需要 SMTP 授权码后再启用，不能把“已设计”说成“已上线”。

### 11.5 回归清单

每次改动后至少检查：

1. 未登录/登录两种 `works` 页面：服务端头像、账户按钮、发表按钮状态一致；
2. 登录用户发表→公共展厅出现→点赞/评论→撤回；
3. AI 对话：新对话、历史载入、上下文不重复、失败不持久化错误答案；
4. 账户设置：昵称、底色、密码修改；旧记住令牌失效；
5. 桌面/手机：输入、下拉、按钮左右留白，无横向溢出；
6. `python -S scripts/check_project.py` + `python -S scripts/bootstrap.py`。


## 缓存分层与 immutable 边界

- HTML/JSP：`no-store, no-cache, must-revalidate`，确保新结构不被旧页面壳覆盖。
- `/assets/data/` 清单与字典 JSON：`no-cache, must-revalidate`，变化时立即协商；前端同时使用版本参数和 `fetch(..., {cache:'no-cache'})`。
- `/assets/css/`、`/assets/js/`：`public, max-age=0, must-revalidate`，依靠 JSP 中的 `?v=` 版本参数更新。
- 图片、字体、vendor：无内容哈希文件名时使用 `public, max-age=3600`，不使用 immutable。
- 只有文件名包含内容哈希的构建产物才允许 `immutable` 长缓存；当前原生 JSP 项目不满足该条件。
- Nginx 静态目录固定为 `/var/www/qingxiu-assets`，部署 WAR 后执行 `/usr/local/sbin/qingxiu-sync-assets`，避免 ROOT 解包窗口导致样式丢失。


## 编辑态会话恢复

- `SecurityFilter` 对 CSRF 失效返回 `403 + code=CSRF_INVALID`。
- 前端 `api()` 收到该代码时，先 GET `/api/session` 无感刷新 CSRF，再自动重试原请求一次；`apiUpload` 同样处理。
- 会话已彻底失效时，提示重新登录，不再提示刷新页面。
- 保存前和保存失败后都先写一次 localStorage 草稿；刷新或重新进入时由 `getDraft()` 恢复。
- 本机制只对 CSRF 失败重试一次，不做无限重试；自动恢复失败不销毁画布。
