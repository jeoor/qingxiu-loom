# 《AI 驱动的“青绣纹样 DNA”智能解构与数字共创平台》完整项目设计书

## 项目定位、摘要与建设价值

### 项目名称

**中文正式名称：AI 驱动的青海非遗纹样智能识别、解构与数字共创 Web 平台——“青绣纹样 DNA 实验室”**

**英文建议名称：Qing Embroidery Pattern DNA Lab — AI-powered Recognition, Deconstruction and Digital Co-creation Web Platform**

**项目类型：**本科 Web 课程设计 / 毕业设计 / Java Web 综合实践项目。

**核心技术路线：**Java + JSP + Servlet + JDBC + MySQL + JavaScript/Ajax + Apache ECharts + SVG/Canvas + AI 视觉模型 API。

**一句话产品定位：**

> 用户上传一张青绣作品图片，系统通过 AI 辅助识别，将其转化为“类别—纹样元素—色彩—构图—文化寓意—地域”六维纹样 DNA，并允许用户进入在线数字工坊对纹样进行旋转、镜像、阵列、换色和组合设计；整个过程可保存、回滚、可视化分析并追溯数据来源。

这一定位严格继承了已上传首选方案中的核心闭环，即“现实非遗图片 → AI 数字理解 → 纹样 DNA 解构 → 在线再设计 → 数字作品留存”，而不是重新另立一个项目。原始材料同时明确要求 AI 识纹、纹样 DNA、SVG/Canvas 共创、地图、知识图谱、作品保存、后台管理和数据大屏等主要模块。fileciteturn1file1 fileciteturn1file0

### 项目摘要

本项目面向青海刺绣类非物质文化遗产数字传播与青年互动学习场景，构建一个具有**AI 辅助理解、文化知识关联、参数化纹样共创、动态数据可视化、作品版本管理和后台内容治理**能力的动态 Web 平台。

与传统非遗展示网站不同，本系统不把用户停留在“浏览文章、观看图片”的被动状态，而是形成一条完整可操作业务链：用户上传青绣图片后，系统创建 AI 异步识别任务；视觉模型返回结构化视觉特征；服务器结合本地知识库生成六维“纹样 DNA”；用户进一步查看相关地域、项目、技法与文化关系，并进入 SVG/Canvas 数字共创工坊，通过参数化操作完成纹样再设计；最终作品可以保存为设计 JSON、建立版本快照、恢复历史版本并导出预览图。数据大屏则通过 ECharts 对平台项目、纹样分类、地域分布、用户行为、AI 任务和作品生成趋势进行联动分析。

文化和旅游部已经发布 WH/T 99—2023《非物质文化遗产数字化保护 数字资源采集和著录》系列行业标准，其中包含传统美术和传统技艺等门类，说明非遗数字资源的规范采集、著录和管理已有正式标准基础。citeturn786489search18turn786489search14turn786489search19 2026 年文化和旅游部发布的非遗保护传承“十五五”规划继续强调科技赋能和数智化保护；同年“人工智能+文化和旅游”应用试点通知又明确提出可利用人工智能开展文化遗产信息记录、分析、智能化呈现和互动体验。citeturn786489search2turn786489search31 因此，本项目的技术方向不是简单“为使用 AI 而使用 AI”，而是符合当前文化数字化和人工智能应用发展趋势。

**关键词：**青绣；非物质文化遗产；Java Web；人工智能；纹样 DNA；SVG；ECharts；数据可视化；知识图谱；数字共创。

### 已有材料、既有研究与本轮新增内容的边界

为了避免将设计建议误写为既有事实，本项目统一采用以下三类标识：

| 类型 | 含义 | 示例 |
|---|---|---|
| **【材料已明确】** | 来自用户上传的原始首选方案 | 六维纹样 DNA、AI 识纹、SVG 共创、Java/JSP |
| **【此前研究结论】** | 上一轮方案已形成的工程建议 | AI 异步任务、版本管理、REST API、模拟数据标记 |
| **【本轮新增设计】** | 本项目设计书进一步工程化的内容 | 验收指标、UI Design Token、完整 ER 结构、答辩脚本 |

【材料已明确】的重点包括：使用 AI 辅助识别青绣类别、纹样元素、色彩、构图和寓意；将结果组织成六类纹样 DNA；使用 SVG/Canvas 实现旋转、镜像、缩放、阵列和配色；保存作品时同时保存预览图和参数 JSON；优先采用 Java/JSP/Servlet/JDBC/MySQL；AI 不可用时仍应有降级路径。fileciteturn1file4 fileciteturn1file6

【此前研究结论】进一步提出了 AI 异步任务、作品版本表、Analytics API、地图联动、知识图谱、统一 `REAL / SIMULATED / AI_GENERATED` 数据源标签，以及“动态网页应表现为局部刷新、状态变化和图表联动，而不是每次整页刷新”等实现原则。fileciteturn1file3

【本轮新增设计】主要围绕可开发性、页面级信息架构、数据大屏指标、错误状态、测试标准、视觉体系、版本冲突、安全治理和答辩演示进行完整化。

## 产品目标、创新机制与需求分析

### 建设目标

本项目并不追求训练一个科研级刺绣识别模型，而是实现一个**工程闭环完整、交互体验鲜明、技术模块丰富且本科生能够完成**的 Web 产品。最终系统应能够证明以下能力同时存在于同一套工程中：

用户系统与权限、数据库动态查询、文件上传、AI API 调用、异步任务状态、REST 接口、Ajax 局部刷新、SVG 图形编辑、作品保存与版本管理、ECharts 数据可视化、地图联动、知识关系可视化、后台 CRUD、数据导入导出和异常降级。

项目核心目标可概括为四个方面。

第一，**让 AI 成为主业务链的一环，而不是独立聊天框。** AI 的输出直接形成纹样 DNA，并驱动相似纹样推荐、知识关联和编辑器初始化。

第二，**让非遗数据可计算。** 传统文字介绍被转化为类别、元素、地域、技法、寓意、颜色等可查询字段，进一步形成图表和关系网络。

第三，**让用户真正“参与创造”。** 使用 SVG/Canvas 参数化变换，而不是让用户只点击“生成一张 AI 图片”。

第四，**让整个过程可追溯。** AI 结果、资料来源、作品参数、历史版本和数据来源类型均有记录。

### 用户角色与应用场景

系统划分为三类主要角色。

**访客 VISITOR**：查看图鉴、项目详情、地图、知识图谱和公共可视化；体验一次 AI 识纹；进入数字共创工坊进行临时编辑，但未登录时只在浏览器保留临时草稿。

**注册用户 USER**：拥有访客全部权限，并可保存作品、创建版本、恢复版本、发布作品、收藏纹样、继续编辑和导出 PNG/JSON。

**管理员 ADMIN**：维护非遗项目、纹样、DNA 标签、资料来源、作品审核、AI 任务日志、模拟数据以及可视化数据。

权限必须在服务器 Filter / Servlet / Service 侧执行，不能仅通过前端隐藏按钮实现。

### 重点创新点及可验证效果

本项目的创新不能写成“采用 AI、提升用户体验”这样的口号，而应能在答辩现场直接验证。

**创新点一：六维“纹样 DNA”中间表示。**

创新机制：将视觉模型返回的非结构化描述转换为六类统一字段：

```text
非遗类别
纹样元素
主体色彩
构图形式
文化寓意
地域来源
```

实现方式：AI 返回 JSON → Java Schema 校验 → 标签标准化 → 本地知识库匹配 → `pattern_dna` 入库。

验证方式：同一张图片在 DNA 页面中同时展示六维标签、主色、关联项目和相似纹样；点击任一标签，知识图谱和列表同步筛选。

**创新点二：AI 识别不是终点，而是编辑器入口。**

传统系统往往“上传图片 → AI 给答案 → 结束”；本项目为：

```text
上传
→ AI识纹
→ DNA
→ 关联知识
→ 进入共创
→ 参数化编辑
→ 保存版本
```

验证方式：答辩现场完成上传后，直接点击“使用该纹样再设计”，编辑器自动载入对应纹样并应用推荐配色。

**创新点三：可逆的参数化数字共创。**

系统不只输出 PNG，而将作品保存为结构化 `design_json`。上传材料已经明确要求保存参数以支持再次编辑。fileciteturn1file0

例如：

```json
{
  "patternId": 12,
  "rotation": 45,
  "scale": 1.2,
  "flipX": false,
  "repeat": {
    "type": "RADIAL",
    "count": 8
  },
  "colors": ["#A84035", "#D8B35A"]
}
```

验证方式：保存作品 → 修改配色 → 创建版本 → 再修改 → 打开历史版本 → 一键回滚，画布立即恢复。

**创新点四：AI 异步任务状态可视化。**

AI 调用不是“页面卡住几秒”，而显示状态机：

```text
排队中 → 分析中 → DNA生成中 → 完成
                  ↘ 失败 → 降级模式
```

此前研究已经明确建议 AI 任务采用异步轮询，并通过 `taskId` 查询状态。fileciteturn1file5

验证方式：前端显示动态进度卡；可主动开启“AI 故障演示”，证明系统自动进入人工选择 + 本地主色提取模式。

**创新点五：数据图表、地图和知识图谱共享筛选上下文。**

用户在数据大屏选择“地区 + 类别 + 时间段”后，KPI、柱状图、趋势图、地图和知识图谱同步改变，而不是几张彼此孤立的图表。ECharts 提供 `dataset`、数据转换及多类图表组合能力，可支撑这种交互。citeturn786489search15turn786489search21turn786489search41

**创新点六：真实数据、模拟数据、AI 生成内容明确分层。**

系统所有统计和内容均带数据源类型：

```text
REAL
SIMULATED
AI_GENERATED
```

凡没有真实统计依据的展示数据，图表始终显示“模拟数据，仅用于课程演示”。这是此前方案明确提出的工程原则。fileciteturn1file3

### 功能与非功能需求

核心功能需求如下：

| 编号 | 需求 | 优先级 |
|---|---|---|
| F01 | 注册、登录、退出、角色鉴权 | P0 |
| F02 | 非遗项目图鉴动态筛选与分页 | P0 |
| F03 | 图片上传与 AI 识纹 | P0 |
| F04 | 六维纹样 DNA 展示 | P0 |
| F05 | SVG/Canvas 参数化共创 | P0 |
| F06 | 草稿自动保存 | P0 |
| F07 | 作品版本创建与回滚 | P0 |
| F08 | 后台项目/纹样 CRUD | P0 |
| F09 | ECharts 数据大屏 | P0 |
| F10 | 地图寻绣 | P1 |
| F11 | 纹样知识图谱 | P1 |
| F12 | AI 创意说明 | P1 |
| F13 | 用户作品广场 | P2 |
| F14 | 语音讲解 | P2 |

非功能需求包括：普通页面动态请求应有加载和错误状态；编辑器拖动、旋转等操作必须本地即时响应；数据库列表全部分页；AI 调用超时不得导致整个页面不可操作；系统应具备上传校验、参数校验、SQL 注入防护、XSS 防护和权限校验；主要页面适配桌面和移动端。

## 信息架构、业务流程与核心交互

### 完整页面清单

| 页面/路由 | 核心内容 | 动态特征 |
|---|---|---|
| `/` | 首页数字展厅 | 指标数字滚动、纹样轮播 |
| `/heritage` | 非遗图鉴 | 分类/地域/关键词 Ajax 筛选 |
| `/heritage/{id}` | 项目详情 | 相关纹样、地图、关联知识 |
| `/ai-recognize` | AI 识纹 | 上传、异步状态、结果实时更新 |
| `/dna/{id}` | 纹样 DNA | 六维 DNA、相似纹样、关系图 |
| `/studio` | 数字共创工坊 | SVG 实时变换、Undo/Redo |
| `/map` | 地图寻绣 | Marker、行政区、列表联动 |
| `/dashboard` | 数据可视化中心 | KPI、图表联动、筛选器 |
| `/works` | 作品广场 | 动态排序、点赞、筛选 |
| `/user/works` | 我的作品 | 草稿、版本、恢复 |
| `/admin/projects` | 项目管理 | CRUD |
| `/admin/patterns` | 纹样管理 | 上传 SVG、标签维护 |
| `/admin/ai-tasks` | AI 日志 | 状态统计、错误查看 |
| `/admin/analytics` | 数据管理 | 模拟数据开关、数据源管理 |

上传方案和此前研究已经明确了首页、图鉴、AI 识纹、DNA、共创、地图、大屏、作品和后台的主要产品边界。fileciteturn1file9

### 核心用户旅程

```text
首页
 ↓
浏览图鉴 / 直接上传图片
 ↓
创建 AI 识纹任务
 ↓
实时查看任务状态
 ↓
六维纹样 DNA
 ↓
查看相似纹样 / 地域 / 文化关系
 ↓
进入数字共创工坊
 ↓
旋转 / 镜像 / 阵列 / 配色
 ↓
自动保存草稿
 ↓
创建作品版本
 ↓
导出 PNG / JSON
```

管理员旅程则为：

```text
登录后台
→ 导入/维护非遗项目
→ 上传基础 SVG
→ 维护标签和来源
→ 审核 AI 结果
→ 查看平台数据
→ 审核用户作品
```

### AI 识纹业务流程

建议 AI 任务使用异步处理。

```text
POST /api/ai/tasks
        ↓
创建 taskId
status = QUEUED
        ↓
status = RUNNING
        ↓
调用 VLM
        ↓
结构化 JSON 校验
        ↓
DNA 标准化
        ↓
status = DONE
```

浏览器每 1.5—2 秒请求：

```http
GET /api/ai/tasks/{taskId}
```

这种设计比浏览器一直等待 AI 接口返回更适合动态展示，也方便模拟错误和恢复。

阿里云百炼官方当前支持 Qwen-VL 系列视觉理解，并提供 OpenAI 兼容接口；官方说明视觉模型支持图像描述、视觉问答、目标定位等任务，因此使用标准 HTTP JSON 从 Java 后端调用是可行方案。citeturn758995search0turn758995search1

建议模型输出严格约束为：

```json
{
  "category": "候选类别",
  "elements": ["花卉", "几何"],
  "colors": [
    {"hex": "#A94039", "ratio": 0.31}
  ],
  "composition": ["中心对称"],
  "cultureKeywords": ["吉祥"],
  "regionSuggestion": "候选地域",
  "summary": "AI辅助视觉分析"
}
```

模型输出中的类别、地域和寓意不能直接视为文化事实，必须经过本地数据匹配，并显示“AI 辅助判断”。

### 数字共创工坊

编辑器是整套项目最容易在答辩中产生视觉效果的部分。

建议采用：

```text
SVG = 可编辑对象
Canvas = 最终合成/导出
```

页面布局：

```text
┌──────────┬──────────────────────────┬────────────┐
│ 素材面板 │                          │ 参数面板   │
│ 纹样     │       实时画布           │ 旋转       │
│ 收藏     │                          │ 缩放       │
│ 图层     │                          │ 镜像       │
│          │                          │ 阵列       │
│          │                          │ 配色       │
└──────────┴──────────────────────────┴────────────┘
                   ↓
       撤销 / 重做 / 保存版本 / 导出
```

必须支持：

平移、缩放、旋转、水平镜像、垂直镜像、配色、径向阵列、网格阵列、图层排序、背景设置、Undo/Redo、草稿自动保存和版本创建。

编辑器每次连续拖动不应立即请求服务器，而应使用 `debounce`，用户停止操作约 1 秒后自动保存。

### 地图寻绣

地图建议使用高德 JS API 2.0；官方 API 提供行政区查询和 Polygon 边界绘制，可用于“青海省 → 市州 → 区县”筛选。citeturn758995search6

地图点击地区后，应同时更新右侧项目列表：

```text
点击区域
→ dashboardFilter.region = 当前地区
→ 请求 /api/map/projects
→ 更新 Marker
→ 更新项目列表
```

若答辩现场地图 Key 或网络异常，可以切换到本地 GeoJSON + ECharts 地图作为降级方案。需要注意 ECharts 官方目前并不直接提供地图数据下载，因此项目应自行合法准备 GeoJSON，而不能假设 ECharts 自动包含行政区数据。citeturn786489search29

### 作品版本回滚

作品分为两个概念：

`design_work`：当前工作副本。

`work_version`：历史版本快照。

用户点击“创建版本”时，复制当前 `design_json`：

```text
V1 初始构图
V2 蓝色方案
V3 径向八重复
V4 最终版
```

点击“恢复 V2”后不删除 V3/V4，而是将 V2 内容复制成新的当前版本，以避免历史丢失。

## 系统架构、数据库、API 与 AI 降级

### 总体技术架构

【材料已明确】优先采用 Java/JSP/Servlet/JDBC/MySQL。fileciteturn1file6

推荐正式技术组合：

```text
JDK 17
Apache Tomcat 10.1
JSP + JSTL
Servlet + Filter
DAO + JDBC
MySQL 8.x
HTML5 / CSS3 / JavaScript
Fetch / Ajax
Apache ECharts
SVG / Canvas
高德 JS API
AI VLM API
```

Tomcat 10.1 官方文档显示其实现 Jakarta Servlet 6.0 和 Jakarta Pages 3.1，并要求 Java 11 或以上，因此 JDK 17 是合理的课程项目选择。citeturn786489search0turn786489search3 如果教师现有教学代码大量使用 `javax.servlet.*`，也可以改用 Tomcat 9；官方版本说明显示 Tomcat 9 对应 Servlet 4.0 / JSP 2.3。citeturn786489search1

整体分层：

```text
Browser
  │
  ├─ JSP View
  ├─ JavaScript / Fetch
  ├─ ECharts
  └─ SVG / Canvas
         │
         ▼
Tomcat
  ├─ Filter
  ├─ Servlet Controller
  ├─ Service
  ├─ AIService
  ├─ AnalyticsService
  └─ DAO / JDBC
         │
         ├──────── MySQL
         ├──────── 文件存储
         └──────── AI API
```

### 数据库概念设计

建议核心实体关系为：

```text
USER
 │
 ├── AI_TASK
 └── DESIGN_WORK ── WORK_VERSION

HERITAGE_PROJECT
 │
 ├── PATTERN
 │     └── PATTERN_DNA
 │
 └── MEDIA_RESOURCE

PATTERN
 ├── PATTERN_TAG
 └── KNOWLEDGE_RELATION

VISIT_LOG
DATA_SOURCE
```

核心表：

| 表 | 主要字段 |
|---|---|
| `user` | id, username, password_hash, role, status, created_at |
| `heritage_project` | id, name, category, level, region_code, intro, source_url, lng, lat |
| `pattern` | id, project_id, name, svg_path, preview_path, description |
| `pattern_dna` | id, pattern_id, dna_json, dna_version, source_type, review_status |
| `pattern_tag` | id, pattern_id, tag_type, tag_value, weight |
| `ai_task` | id, user_id, status, provider, model, result_json, error_code |
| `design_work` | id, user_id, title, design_json, preview_url, current_version |
| `work_version` | id, work_id, version_no, design_json, created_at |
| `knowledge_relation` | id, source_type, source_id, relation, target_type, target_id |
| `visit_log` | id, session_id, user_id, path, event_type, created_at |
| `data_source` | id, source_type, source_name, source_url, verified_at |

WH/T 99 系列标准明确用于规范非遗数字资源采集与著录，因此项目表保留类别、地域、来源、说明和审核状态等字段具有现实标准依据。citeturn786489search18turn786489search51

### REST API

统一响应结构：

```json
{
  "code": 0,
  "message": "success",
  "data": {},
  "meta": {}
}
```

核心接口：

| 方法 | API | 用途 |
|---|---|---|
| POST | `/api/auth/login` | 登录 |
| GET | `/api/heritage` | 项目筛选 |
| GET | `/api/heritage/{id}` | 项目详情 |
| POST | `/api/ai/tasks` | 创建 AI 任务 |
| GET | `/api/ai/tasks/{id}` | 查看任务状态 |
| GET | `/api/dna/{id}` | DNA 详情 |
| GET | `/api/dna/{id}/similar` | 相似纹样 |
| GET | `/api/map/projects` | 地图点位 |
| POST | `/api/works` | 创建作品 |
| PUT | `/api/works/{id}/draft` | 自动保存 |
| POST | `/api/works/{id}/versions` | 创建版本 |
| GET | `/api/works/{id}/versions` | 版本历史 |
| POST | `/api/works/{id}/rollback` | 回滚 |
| GET | `/api/analytics/overview` | KPI |
| GET | `/api/analytics/trends` | 趋势 |
| GET | `/api/analytics/distribution` | 分类/地域 |
| GET | `/api/graph` | 知识关系 |
| POST | `/api/admin/import` | CSV 导入 |

### AI 服务与降级机制

主方案：

```text
Java Web
→ HTTPS
→ Qwen-VL 类视觉模型
```

百炼官方明确提供 OpenAI 兼容视觉接口，因此不需要在 JSP 项目中直接加载 AI 模型。citeturn758995search0turn758995search2

AI 服务状态：

```text
QUEUED
RUNNING
VALIDATING
DONE
FAILED
FALLBACK
```

降级策略：

```text
AI 在线：
图片 → VLM → DNA

AI 不在线：
图片
→ 浏览器本地主色提取
→ 用户选择候选类别
→ MySQL 标签规则匹配
→ DNA
```

因此，即使答辩教室断网，项目仍能演示数据库、DNA、知识图谱、编辑器、版本管理和数据大屏。

## 动态数据可视化、UI 视觉与交互规范

### 数据大屏总体布局

建议 `/dashboard` 使用全宽动态分析页面。

```text
┌─────────────────────────────────────────────┐
│ 青绣纹样 DNA 数据中心                       │
│ 时间 ▼  地区 ▼  类别 ▼   [模拟数据标识]     │
├──────────┬──────────┬──────────┬───────────┤
│ 项目数   │ 纹样数   │ AI任务数 │ 作品数     │
├────────────────────┬────────────────────────┤
│ 纹样分类分布       │ 青海地域分布           │
├────────────────────┼────────────────────────┤
│ AI/访问/作品趋势   │ 热门纹样排行           │
├─────────────────────────────────────────────┤
│ 项目—纹样—元素—寓意—地域 知识关系图         │
└─────────────────────────────────────────────┘
```

Apache ECharts 官方提供二十余种内置图表及 `dataset`、视觉映射等能力，能够覆盖柱状图、折线图、关系图和地图等需求。citeturn786489search41turn786489search15turn786489search30

### 指标体系

允许真实统计的系统内部指标：

```text
非遗项目记录数
纹样记录数
AI 任务数
AI 成功/失败任务数
作品数
公开作品数
访问事件数
平均 AI 任务耗时
```

这些值来自系统自身数据库，可以真实统计。

不得虚构的指标包括：

```text
“青海全省用户数”
“非遗保护成效提高 80%”
“AI 准确率 96%”
“社会传播人数 10 万”
```

除非项目实际有可靠数据来源和实验，否则不得展示。

### 图表设计

**分类分布：**横向条形图。

```sql
SELECT category, COUNT(*)
FROM pattern
GROUP BY category;
```

**地域分布：**青海地图 + Marker。

**趋势：**折线图：

```text
访问次数
AI任务数
作品生成数
```

**任务状态：**环形图：

```text
DONE / FAILED / FALLBACK
```

**知识图谱：**ECharts `graph`：

```text
PROJECT
PATTERN
TECHNIQUE
ELEMENT
MEANING
REGION
```

关系：

```text
HAS_PATTERN
USES_TECHNIQUE
HAS_ELEMENT
SYMBOLIZES
LOCATED_IN
```

### 图表联动

统一保存前端筛选状态：

```js
const dashboardFilter = {
  region: "ALL",
  category: "ALL",
  from: "...",
  to: "..."
};
```

用户点击“海东”地图区域：

```text
region = 海东
→ KPI刷新
→ 分类图刷新
→ 趋势图刷新
→ 知识图谱刷新
```

这比单纯展示多张 ECharts 图更能够体现“动态 Web”。

### 模拟数据治理

此前研究已明确提出 `REAL / SIMULATED / AI_GENERATED` 分类。fileciteturn1file3

建议任何 Analytics API 均返回：

```json
{
  "meta": {
    "containsSimulatedData": true,
    "label": "本图包含模拟数据，仅用于课程演示"
  }
}
```

页面右上角持续显示：

**● 模拟数据**

而不是只在说明文档中写一次。

### UI 视觉概念

建议整个项目采用“**高原青 + 绣线红 + 金线黄 + 宣纸白**”作为文化视觉概念，但色值属于本轮设计建议，并非传统文化的权威色彩规范。

建议设计 Token：

```css
--qing-blue: #285B66;
--embroidery-red: #A8463A;
--gold-thread: #C69A4B;
--paper: #F4EFE5;
--ink: #22282A;
--muted: #7D827D;
```

视觉关键词：

```text
克制
纹样感
织物质感
非“大红大金”政务模板
非“科技蓝大屏”模板
```

首页 Hero 可将 SVG 纹样以低透明度缓慢旋转，鼠标移动时产生轻微视差。卡片边框可引用刺绣针脚的虚线视觉，但不要让所有模块都变成复杂民族花纹。

字体建议优先使用系统中文字体，不依赖用户设备额外字体资源。

### 核心页面视觉设计

AI 识纹页：

```text
左侧：上传图片
右侧：任务状态

         AI辅助识别
       ╱   │   │   ╲
   类别   元素 色彩 构图
        寓意   地域

[查看纹样DNA] [进入共创]
```

DNA 页面采用六节点环状布局，中间为纹样缩略图。点击“元素”展开关系图。

编辑器采用深色工具栏 + 浅色画布，让纹样成为视觉中心。

数据大屏不建议做传统深蓝“驾驶舱”，可以继续沿用文化产品视觉，使其与主站保持统一。

### 响应式与可用性

桌面端优先完成 1440px 与 1920px 展示；移动端将编辑器参数面板收纳为 Bottom Sheet。

所有可点击操作至少有 hover/focus 状态；颜色选择同时显示文字或图标，避免仅以颜色传达含义；AI 状态不仅用进度条，还同步显示文字：

```text
正在分析纹样结构……
```

动画遵循“辅助理解而非装饰”，同时支持减少动画的浏览器设置。

## 安全治理、开发计划、测试与验收

### 安全、隐私与版权

密码不得明文存储，使用 BCrypt 或 Argon2。

所有 SQL 采用 `PreparedStatement`。

上传图片限制 MIME、扩展名、文件大小，文件保存时随机重命名。

AI API Key 仅保存在服务器环境变量中，不进入 JSP 或 JavaScript。

用户内容在 JSP 输出时必须进行 HTML 转义。

管理员接口必须进行服务器端 ADMIN 校验。

AI 服务设置用户级频率限制，避免重复点击产生大量费用。

用户上传的图像在页面明确提示用途，并提供删除作品或原始上传的能力。

### 文化知识准确性治理

这是项目与普通 AI 应用相比非常重要的一点。

系统数据库至少保存：

```text
source_name
source_url
source_type
review_status
reviewed_by
reviewed_at
```

AI 生成内容状态：

```text
AI_DRAFT
      ↓
管理员核验
      ↓
VERIFIED
```

AI 不能直接覆盖人工核验后的文化资料。

《非物质文化遗产法》本身强调保护、传承、调查和相关文化信息，因此数字平台设计中保留来源与审核链路具有充分合理性。citeturn786489search33

### 开发环境与部署

推荐开发：

```text
IntelliJ IDEA
JDK 17
Tomcat 10.1
MySQL 8.x
Git
Maven
Chrome
Postman
```

Tomcat 10.1 的官方开发文档明确面向 Servlet/JSP Web 应用部署，适合本课程技术栈。citeturn786489search22turn786489search23

部署分两套：

**答辩稳定版：**

```text
本机
Tomcat
MySQL
本地静态资源
云 AI 可切换
```

**公网展示版：**

```text
轻量云服务器
Nginx（可选）
Tomcat
MySQL
对象存储（可选）
```

### 十六周开发计划

| 周次 | 工作 |
|---|---|
| 1–2 | 需求、原型、数据模型、UI 规范 |
| 3 | MySQL、JDBC、DAO |
| 4 | 登录、权限 |
| 5 | 图鉴、项目详情 |
| 6 | 后台 CRUD |
| 7 | ECharts 数据大屏 |
| 8 | 图片上传、AIService |
| 9 | AI 识纹异步任务 |
| 10 | 纹样 DNA |
| 11 | SVG 编辑器基础 |
| 12 | 阵列、配色、Undo/Redo |
| 13 | 作品保存、版本回滚 |
| 14 | 地图、知识图谱 |
| 15 | 测试、AI 降级、UI 优化 |
| 16 | 答辩演练、部署、文档 |

上传材料本身也建议将用户系统、非遗数据库、AI 识纹、纹样 DNA、共创编辑器和后台管理设为最高优先级，而将地图、语音、社区等作为增强项。fileciteturn1file4

### 测试方案

必须覆盖以下高风险场景：

```text
错误账号密码
普通用户访问管理员接口
上传非图片文件
超大图片
AI超时
AI返回非法JSON
AI返回未知类别
数据库无匹配纹样
连续快速保存
两个浏览器同时修改一个作品
版本回滚
删除后的作品访问
空图表
模拟数据标识
地图加载失败
```

### 验收指标

建议采用可测试、不过度承诺的指标：

| 验收项 | 合格标准 |
|---|---|
| 主业务链 | 上传→DNA→编辑→保存完整跑通 |
| 动态页面 | 至少 5 处 Ajax 局部刷新 |
| 数据库 | 不少于 8 个核心业务表 |
| AI | 能真实调用至少一个视觉模型 |
| 降级 | AI 故障后主流程仍可继续 |
| 编辑器 | ≥6 种参数化操作 |
| 版本管理 | 可查看与恢复历史版本 |
| 图表 | ≥4 类动态图表 |
| 联动 | 至少地图/分类/趋势三者可联动 |
| 权限 | USER/ADMIN 服务端鉴权 |
| 数据治理 | 模拟数据持续标识 |
| 响应式 | PC + 手机基本可用 |

这些是“系统实现完成度指标”，不是所谓真实用户增长或文化传播成效，因此不会虚构项目效果。

### 主要风险

最主要风险不是 Java，而是范围失控。

应坚持：

```text
必须做好：
AI识纹
DNA
SVG共创
作品保存
版本管理
数据大屏

时间足够再做：
地图
知识图谱
AI创意说明

最后再做：
社区
语音
复杂推荐
```

不自行训练大型视觉模型；不自行开发图形引擎；不以“AI 生成整张图片”替代共创编辑器。

## 答辩演示脚本、预期成果与扩展方向

### 推荐现场演示流程

开场可以直接定义项目：

> “传统非遗网站解决的是‘看见’，我们希望继续解决‘看懂、拆解和参与创造’。所以本系统用 AI 识纹作为入口，把图片转成六维纹样 DNA，再让用户基于这一 DNA 进行可逆的参数化数字共创。”

随后直接进入系统，不先花大量时间浏览首页。

**第一幕：AI 识纹。**

上传事先准备好的青绣图片。

页面显示：

```text
图片上传成功
↓
正在创建识别任务
↓
正在分析纹样结构
↓
正在匹配本地知识
↓
识别完成
```

随后六张 DNA 卡片动态出现。

强调：

> “这里的类别和文化含义是 AI 辅助判断，不把它包装成科研级准确率。”

**第二幕：纹样 DNA。**

点击“花卉元素”。

关系图即时展开：

```text
当前纹样
├─ 花卉
├─ 某类刺绣
├─ 某地域
└─ 某文化关键词
```

再点击地域节点，打开对应地图区域。

**第三幕：数字共创。**

点击：

**“用这个纹样再设计”**

进行现场操作：

```text
旋转 0° → 30°
单图 → 径向阵列
数量 4 → 8
镜像
更换主色
调整背景
```

画布实时变化。

**第四幕：版本管理。**

点击“创建版本”。

再修改颜色并保存 V2。

打开版本面板：

```text
V1 原始
V2 新配色
```

点击 V1，恢复画布。

这一步非常能体现“不是画图 Demo，而是真正的动态 Web 系统”。

**第五幕：数据可视化。**

打开 Dashboard。

选择一个地区，展示：

```text
地图变化
KPI变化
柱状图变化
趋势图变化
知识图谱变化
```

如果使用模拟行为数据，页面明显显示：

**“模拟数据，仅用于课程演示”**

**第六幕：故障降级。**

在管理员设置中开启：

```text
模拟 AI 服务故障
```

重新上传图片。

页面提示：

```text
AI服务暂时不可用
已进入离线辅助模式
```

用户手动选择类别后，系统仍然进入 DNA 和编辑器。

这个演示可以直接证明系统并不是“一个 JSP 页面套了 AI API”。

### 预期交付成果

课程最终至少交付：

```text
完整 Java Web 源代码
MySQL 建库 SQL
真实基础资料 SQL
模拟演示数据 SQL
系统部署说明
REST API 文档
数据库 ER 图
系统架构图
页面原型
测试报告
项目设计书
答辩 PPT
演示视频
```

产品层面完成：

```text
10+ 页面
8+ 数据表
20+ REST 接口
AI 异步任务
SVG 共创编辑器
版本管理
ECharts 数据中心
地图
知识关系图
后台管理
AI 降级模式
```

### 后续扩展方向

后续若作为毕业设计继续扩展，可以逐步增加真实标注数据集、更加规范的纹样相似度算法、本地视觉模型、检索增强文化知识问答、声音讲解、更多青海非遗门类和面向教育场景的学习任务。

但本科阶段不建议把成功标准定义为“识别全国所有刺绣”或“训练自己的生成模型”。当前最合理的工程边界仍是：

> **Java/JSP 提供完整动态 Web 业务底座，AI 负责视觉辅助理解，纹样 DNA 负责知识结构化，SVG 负责可控共创，ECharts 和地图负责动态数据表达，MySQL 负责真实业务和版本留存。**

这既完整继承了上传方案中最有辨识度的“识别 → 解构 → 再设计 → 留档”产品链路，fileciteturn1file7 又把动态网页、数据库、AI、Ajax、图形交互、数据可视化、异步任务、知识图谱和版本回滚统一成了一套**现场能展示、代码能落地、工作量可控、答辩辨识度高**的本科 Web 项目。