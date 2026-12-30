# 青绣知作 · Qingxiu Loom

> 一个以青海民间刺绣资料为起点的 **Java Web 数字博物馆、纹样共创工坊与受控 AI 操作平台**。
> 从可核验的原件与来源出发，读纹样、做构图、保存版本、进入公共展厅，并让 AI 在受控资料与受控动作范围内真正“操作网页”。

[![License](https://img.shields.io/badge/license-MIT-b1834f)](LICENSE)
[![Java](https://img.shields.io/badge/Java-17-172b3a)](pom.xml)
[![Tomcat](https://img.shields.io/badge/Tomcat-10.1-172b3a)](pom.xml)
[![MySQL](https://img.shields.io/badge/MySQL-8.0.16%2B-172b3a)](database/README.md)
[![Node](https://img.shields.io/badge/Node-22.19%2B-172b3a)](ai-service/package.json)

**在线体验**：<https://qxzz.kayro.cn> · **源码**：<https://github.com/jeoor/qingxiu-loom> · **文档索引**：[docs/README.md](docs/README.md) · **部署**：[deploy/README.md](deploy/README.md)

> **English summary**: Qingxiu Loom is a Java 17 / Tomcat / MySQL digital museum and co-creation studio for Qinghai folk embroidery. It connects verified heritage sources, six-dimensional motif DNA, an editable layered canvas with version history, a public gallery with comments/likes/notifications, and an AI agent that can read curated data, ask the user with clickable options, and execute allow-listed page actions only after validation and human confirmation.

<p align="center">
  <img src="docs/assets/screenshots/home-1440.png" alt="首页：一针一线，皆有来处" width="88%">
</p>
<p align="center">
  <img src="docs/assets/screenshots/catalog-1440.png" alt="纹样图鉴：原件与 AI 展示复绘对照" width="44%">
  <img src="docs/assets/screenshots/community-1440.png" alt="共创展厅：公开作品与共创展示" width="44%">
</p>
<p align="center">
  <img src="docs/assets/screenshots/studio-1440.png" alt="数字共创工坊：可编辑画布与图案属性" width="44%">
  <img src="docs/assets/screenshots/studio-3d-1440.png" alt="工坊 3D 纸帽成品预览" width="44%">
</p>
<p align="center">
  <img src="docs/assets/screenshots/insights-1440.png" alt="数据洞察：资料构成与原图素材类别" width="44%">
  <img src="docs/assets/screenshots/assistant-1440.png" alt="AI 工作台：会话档案与提问" width="44%">
</p>
<p align="center">
  <img src="docs/assets/screenshots/recognize-1440.png" alt="纹样识图：上传照片识别纹样" width="88%">
</p>
<p align="center">
  <img src="docs/assets/screenshots/home-390.png" alt="手机首页" width="30%">
  <img src="docs/assets/screenshots/catalog-390.png" alt="手机纹样图鉴" width="30%">
  <img src="docs/assets/screenshots/studio-390.png" alt="手机工坊 3D 预览" width="30%">
</p>
<p align="center"><sub>界面截图来自 2026-12-26 真实数据（桌面 1440×900 / 手机 390×844）；更多设计说明见 <a href="docs/design.md">docs/design.md</a>。</sub></p>

---

## 为什么值得看

- **来源先于装饰**：活动素材逐张对应原件、来源与许可；AI 提取重绘不是新的传统原件；5 组缺陷图保持隔离。素材口径见 [来源清单](docs/heritage-sources.md)。
- **AI 是主入口，不是外挂聊天框**：悬浮框、`/assistant`、工坊面板共享同一套回答/选项/计划/确认协议；AI 能发布、撤回、恢复、删除作品，评论/回复、删除自己的评论、点赞、开关提醒——但每一步都落在 Java 审计过的白名单动作上。
- **把“停下来问”做成产品能力**：对象不明确或需要选拟稿时，AI 结束本轮并给出可点击选项；按钮直接显示**完整草稿/候选内容**，点击后以自包含 prompt 续聊，不依赖历史、刷新或入口。
- **可恢复的创作**：作品以版本化 `design_json` 为真相；`revision` 乐观并发、事务内快照、历史恢复新增快照；画布对象即时编辑、撤销/重做、按需 3D、ECharts 数据洞察。
- **加载、空、失败状态是一套系统**：`ui-state.css` + `ui-state.js` 统一 `.ui-loading` / spinner / 骨架 / 按钮 busy / 错误重试；首屏内容不再晚隐藏，路由用顶部绣线进度线；图片、画布、评论、作品、账户、AI、图表、通知与 400/403/404/500 全部纳入（见 [设计规范 §7.5](docs/design.md)）。
- **可部署**：Java 17 + Tomcat 10.1 + MySQL 8；独立 Node/Pi Agent 服务；本地 Windows/Unix 启动、远程部署脚本、SQL 迁移与备份回滚都随仓库提供。

## 功能地图

| 模块 | 已实现能力 |
| --- | --- |
| 数字展厅 / 图鉴 | 服务端渲染首页、纹样图鉴、纹样档案与原图版；只展示同时具备原件与当前可用展示复绘的 50 枚活动素材（16 枚保留原图局部对照 + 34 枚 AI 提取重绘；5 组缺陷图隔离） |
| 纹样 DNA | 六维（类别、元素、色彩、构图、寓意、地域）与逐字段来源；来源/视觉观察/推测分栏记录与审核状态 |
| 纹样识别 | 独立 `/recognize` 页：桌面端是纯附件上传/拖拽，手机端是全屏取景相机（右上 `×` 关闭、相册键选文件、快门拍照并上传；实时摄像头不可用时回退系统相机）；浏览器只发 384px JPEG 缩略图（原图不上传/不落盘）；服务端为**全局 + 局部双通道**：Lab 颜色/梯度方向描述子与全库 ORB-lite 局部描述子投票各自取候选后合并，再做五尺度 ORB-lite + RANSAC 相似变换、10 维逻辑回归融合与几何/局部支持门槛（`EXACT / SIMILAR / UNKNOWN` + 证据，每条查询最多一个 EXACT），画面只含部分花纹也能识别；另有本地训练的 **51 类 tiny CNN**（50 素材 + `__unknown__` 拒识，64×64，权重 `recognition-cnn.json` 随仓库/WAR 发布，纯 Java 推理）：快速通道未命中时参与候选，`__unknown__` 直接无匹配，已知类仍优先采用几何结果；结果同时给出纹样小记、六维 DNA、来源图版/摄影署名/许可，并由 AI 使用自身视觉能力对照“用户缩略图 + 候选纹样”拼图复核算法结果（支持 / 存疑 / 不支持 / 无法判断）后再写鉴赏；旧 16 位 hash 兼容回退；详见 [识别算法](docs/recognition-algorithm.md) |
| 数字共创工坊 | 独立画布与图案对象、移动/缩放/旋转/镜像、图层、撤销重做、草稿恢复、版本保存与恢复、PNG 导出；**3D 预览即当前创作的桶形纸帽**；顶部“打印纸模”直接生成 `3 页 A4` 并打开打印（无单独预览弹层；只含花纹/裁切线和梯形涂胶搭边，无文字）；布局提案经审查后确认应用 |
| 作品与版本 | MySQL 保存、作品同步、`revision` 冲突保护、历史快照与恢复、发布/撤回、删除二次确认；游客本地空间与账户作品隔离 |
| 共创展厅 | 公开作品、点赞、评论/引用回复、评论删除自己的评论；软删除占位保留回复；通知直达评论；新作品/评论/回复/点赞四类提醒偏好 |
| 账户与安全 | 注册/登录/登出、BCrypt cost 12（旧 PBKDF2 机会式升级）、会话/CSRF、头像上传、消息提醒、账户安全；密码/会话规则在服务端执行 |
| AI 协作 | 只读资料/作品/评论工具、受控 `propose_design_edit`、**23 个站点动作**（含工坊清空、环绕/行列排布、导出 JSON、纸模直接打印等）；作品管理、评论/回复/删除、点赞、提醒设置；需要确认的动作走确认框；选项按钮直显候选/草稿；SSE 流式回答、超时/忙/无答案降级 |
| AI 三个入口 | 全站自适应 AI 入口（主页/通用页为织纹胶囊，按页面换“问纹样 / 识图 / 问作品 / 读数据”等文案；评论区弹窗内变为“✦ AI 回复”按钮并展开纸色拟稿卡，只填入评论框不自动发表）、`/assistant` AI 工作台、工坊 AI 面板；`/assistant`、`/studio`、`/recognize` 不重复挂载全站入口；共享 `site-commands.js` 确认/claim/result 运行时；图片上传/粘贴先做局部+全局纹样识别，**同时把 384px JPEG 缩略图作为图像输入交给 `deepseek-flash`（支持 vision）**，让模型把视觉观察与算法结果对照后回答；对话气泡显示图片，登录用户历史加密保存缩略图（原图不上传、不训练） |
| 管理 | 站长后台、审核、用户与内容维护；**用户角色下拉支持 USER/ADMIN 修改**（不能改自己、至少保留一名启用管理员、事务锁与令牌吊销）；权限在服务端校验 |
| 数据洞察 | 目录/色彩/分类/来源等聚合与 ECharts；在线人数为最近 2 分钟浏览器 Session 窗口计数 |

## 技术栈

| 层 | 选型 |
| --- | --- |
| 后端主体 | **Java 17**、**Tomcat 10.1.63**、Jakarta Servlet 6 / JSP 3.1 / JSTL 3.0、JDBC、**MySQL 8.0.16+**、HikariCP 5.1.0、Gson 2.13.2、jBCrypt 0.4 |
| 前端 | JSP 服务端渲染 + 原生 ES Modules/Fetch；本地 vendor：Fabric、Three.js + OrbitControls、ECharts、GSAP/ScrollTrigger、Lenis、PhotoSwipe、Rough Notation、Lucide |
| AI Agent | 独立 **Node.js ≥22.19** 服务，Pi 1.8.0 / TypeBox 1.3.27，DeepSeek 默认 `deepseek-flash`；SSE；HMAC-SHA256 内部工具鉴权 |
| 构建 | `scripts/bootstrap.py`（读 POM 下载锁定依赖并编译，无需 Maven） |
| 部署 | Unix/Windows 本机启动（源码或发布包）；Linux 服务器用部署脚本 + systemd + Nginx/HTTPS；SQL 迁移、备份回滚（见 [deploy/README.md](deploy/README.md)、[docs/deployment.md](docs/deployment.md)） |

更完整的版本、选择理由与边界见 [docs/tech-stack.md](docs/tech-stack.md) 与 [docs/architecture.md](docs/architecture.md)。本项目**不是 Spring Boot**：Filter 负责会话/CSRF/容量/在线人数，Servlet 是控制器，Service 用同一 JDBC 连接手动事务。

### 方法与算法速览

- **AI 三协议**：读（只读工具）→ 说（`submit_answer`，可带 `{label,prompt}` 选项）→ 做（`submit_site_plan`：单目标路由 + 白名单动作 + 计划 TTL/单次 claim/result）。详见 [AI 架构 §15–§16](docs/ai-architecture.md)。
- **人类在环**：对象不明确/拟稿 → “需要你确认”选项，按钮直显草稿/候选全文；公开与不可恢复动作 → 确认弹层；作品/评论删除 → 红色警告 + “我已知晓：删除后无法恢复”复选框；注销/改密/退出/管理员/审核不开放给 AI。
- **权限与安全**：模型只选择动作/填参，不生成任意 URL/DOM/JS/SQL/Shell；Java 校验 owner/公开性/版本/父评论/评论归属；业务 API 再校验登录、CSRF、revision；工作区/账户/评论/通知权限都在服务端。
- **版本化作品**：`design_json` 是真相，`expectedRevision` 乐观并发，事务内版本快照 + 工作副本更新；历史恢复新增恢复快照，不删旧历史。
- **纹样识别（2026-12-24 局部特征改造；2026-12-25 tiny CNN）**：浏览器只发 384px JPEG 缩略图（原图不上传）；服务端全局（Lab 颜色 + 梯度方向，8 个旋转/镜像变体）与局部（全库 ORB-lite 描述子投票）双通道召回后取并集，再经五尺度 ORB-lite（FAST 候选 + 5×5 Harris 角点响应排序）+ 自适应 RANSAC 相似变换（360–800 次、置信度 0.995）、10 维逻辑回归融合与几何/局部支持门槛判定（`EXACT/SIMILAR/UNKNOWN` + 证据，每条查询最多一个 EXACT）；画面只含部分花纹、或花纹只占画面一小块时也能命中候选；快速通道未命中时，可选 tiny CNN（51 类含 `__unknown__`，权重随 WAR 发布）补充候选，`__unknown__` 直接无匹配、已知类仍优先几何结果；旧 16 位 hash 走 legacy 回退。看图理解与复核**直接复用全局 DeepSeek**（`DEEPSEEK_API_KEY`、`DEEPSEEK_MODEL=deepseek-flash`，同一 Agent 服务，不另设多模态模型或第二套密钥）：同一缩略图随 `/api/agent/runs` 作为图像输入，让模型把视觉观察与算法结果对照后回答，识图页则用“用户图 + 候选图”对照复核。当前评测：完整帧 held-out（100 queries）Top-1/正确 EXACT 均 98%；局部裁剪（200 queries：center52/center38/tilted55/small55）Top-1 95%、EXACT 89%、错误 EXACT 0、局部负样本 EXACT 0/60；CNN 权重内嵌同源增强测试已知 Top-1 96.5%、unknownTest 93.9%（不是手机实拍）；详见 [算法](docs/recognition-algorithm.md)。
- **评论线程**：`parent_id/root_id/depth`（≤12）；软删除保留有活后代的“已删除”占位；计数只算未删除；删除只允许本人（登录用户/当前游客设备）。
- **通知与在线**：偏好过滤四类通知；`NEW_WORK` 仅真实从非 PUBLIC 变 PUBLIC 时触发；在线人数为有界内存窗口（45s 心跳/2 分钟），不是累计访问量。
- **AI 会话加密**：登录用户消息 AES-GCM（`CHAT_ENCRYPTION_KEY`）；内部工具 HMAC-SHA256 + 时间戳 ±60s；密码 BCrypt cost 12。

> 详细算法/实现状态/未实现边界见 [docs/tech-stack.md](docs/tech-stack.md) 与 [docs/recognition-algorithm.md](docs/recognition-algorithm.md)；不要把设计写成已上线。

## 架构一览

```text
浏览器（JSP SSR + 原生 ES Modules + Canvas / 3D / ECharts）
  → Nginx（HTTPS、静态资源，生产）
  → SecurityFilter（会话/CSRF/安全头/CSP）→ CapacityFilter → PresenceFilter
  → Servlet 控制器（Page / Api / Work / Community / Profile / Agent ...）
  → Service（资料、工坊、账户、社区、AI 会话、在线人数、计划）
  → JDBC + HikariCP → MySQL 8

AI 链路：
  AgentServlet → Node/Pi ai-service（仅回环 8787/本地 8877）→ DeepSeek
      ↳ 只读工具/计划工具通过 HMAC 回环调用 Java 内部接口（不直连 MySQL）
  site-commands.js：canonical plan → 确认 → claim → 页面 handler → 业务 API → result
```

AI 核心架构、HITL 选项协议、权限矩阵与扩展指南见 [docs/ai-architecture.md §16](docs/ai-architecture.md)；请求/字段/错误码见 [docs/api.md](docs/api.md)；数据模型与迁移见 [docs/database.md](docs/database.md) 与 [database/README.md](database/README.md)。

## 快速开始

### Docker Compose 本机运行

在仓库根目录一条命令启动 MySQL、迁移和 Web；首次运行自动生成 `.env`（随机口令），已有 `.env` 时保留：

```powershell
.\start-docker.ps1            # Windows；也可双击 启动Docker.cmd
```

```bash
./start-docker.sh             # Linux / macOS / Git Bash
```

打开 <http://127.0.0.1:8080/>。首次注册的账号为管理员。需要 AI 时先在 `.env` 填 `DEEPSEEK_API_KEY`，再加 `-WithAI` / `--with-ai`。停止用 `.\stop-docker.ps1` / `./stop-docker.sh`（保留 MySQL 与头像数据卷）；端口用 `-Port 18080` / `--port 18080`，也可改 `.env` 的 `WEB_PORT`。手动等价命令见 [Docker Compose 部署](docs/deployment.md#45-docker-compose)。

### 本机直接运行的环境要求

- **JDK 17+**（含 `javac`/`jar`）、**Python 3**（标准库）
- **Node.js 22.19+**（仅 AI 服务；`ai-service/package.json` 要求）；首次需 `npm ci`
- **MySQL 8.0.16+**（完整数据/生产；未配置数据库时明确进入 DEMO/本地模式，不静默伪装成功）
- 生产/远程部署：Linux + systemd + Nginx + `ssh`/`scp`；本地脚本 Windows 用 PowerShell 7，Unix 用 bash 3.2+

### Windows 本地

```powershell
.\start.ps1                 # 编译 + 启动嵌入式 Tomcat；首次下载依赖到 .tools/
.\start.ps1 -NoBrowser      # 不打开浏览器
.\start.ps1 -Port 9000      # 8080 被占用/保留时换端口
.\stop.ps1
.\status.ps1
```

默认地址 `http://localhost:8080/`；健康检查 `GET /api/health`。若本机 8080 被系统保留（`TcpListener` 权限错误），用 `-Port 9000`；同时把 AI 的 `AI_PORT` 与 `PI_SERVICE_URL` 配成同一个端口（见下文）。

### Unix / macOS / Linux 本地

```bash
./start.sh                  # 编译 + 启动嵌入式 Tomcat
./start.sh --port 9000 --no-browser
./status.sh
./stop.sh
```

脚本把状态/日志放入 `.runtime/`（被 Git 忽略）。Windows 的 `启动演示.cmd` 也可直接双击启动。

### 数据库初始化 / 迁移

```bash
# 全新库（先看 dry-run；002_demo_seed.sql 是隔离的 SIMULATED 演示种子，不要导入项目库）
MYSQL_PWD='***' ./database/migrate.sh --dry-run --database qingxiu_dna --user root
MYSQL_PWD='***' ./database/migrate.sh --database qingxiu_dna --user root --create-database --backup-dir .runtime/backups

# 已有库首次纳入迁移记录（仅登记，不执行）：确认 schema 与迁移文件一致后
MYSQL_PWD='***' ./database/migrate.sh --database qingxiu_dna --user root --baseline --yes
```

```powershell
$env:MYSQL_PWD = '***'
.\database\migrate.ps1 -DryRun -Database qingxiu_dna -User root
.\database\migrate.ps1 -Database qingxiu_dna -User root -CreateDatabase -BackupDir .runtime\backups
```

迁移器按 `001→021` 顺序应用并记录到 `schema_migrations`（记录 SHA-256 校验和，检测漂移）；**002 手工种子被有意排除**。全新库顺序初始化已修复 004/005/017 的兼容问题；细节、各文件用途、baseline/回滚策略见 [database/README.md](database/README.md)。数据库口令不要写进命令行/日志；用 `MYSQL_PWD`、`--defaults-file` 或交互提示。

### 配置

复制 [config/application.example.properties](config/application.example.properties) 为被 Git 忽略的 `config/local.properties`，或使用同名环境变量（环境变量优先）。**绝不提交真实密钥、口令、内部 token、SSH 私钥。**

| 配置 | 作用 |
| --- | --- |
| `DB_URL` / `DB_USER` / `DB_PASSWORD` | MySQL 连接；未配置进入 DEMO，配置了连接失败返回 503，不静默切内存 |
| `DEEPSEEK_API_KEY` / `DEEPSEEK_BASE_URL` / `DEEPSEEK_MODEL` | 仅后端/AI 服务读取；默认 `deepseek-flash` |
| `AGENT_ENABLED` | 设为 `true` 才开放 `/api/agent/*` |
| `AGENT_INTERNAL_TOKEN` | Java 与 ai-service 共用的随机 64 位十六进制串（HMAC） |
| `PI_SERVICE_URL` / `AI_PORT` | AI 服务地址与本地监听端口，默认 `127.0.0.1:8787`；端口被保留时成对改成例如 `8877` |
| `CHAT_ENCRYPTION_KEY` | 登录用户 AI 会话落库的 AES-GCM 密钥（32 字节随机数 Base64）；缺失拒绝落库 |
| `AVATAR_DIR` | 头像目录，必须位于 webroot 之外 |
| `PORT` | 嵌入式 Tomcat 端口；`start.ps1 -Port` / `start.sh --port` 优先 |
| `SMTP_*` | 预留邮件能力；当前账户安全未启用邮件验证 |

### AI 服务

```powershell
cd ai-service
npm ci
cd ..
# 配好 DEEPSEEK_API_KEY / AGENT_INTERNAL_TOKEN / AGENT_ENABLED=true 后：
.\ai-service\start.ps1
```

```bash
cd ai-service && npm ci && cd ..
./ai-service/start.sh
```

AI 服务只监听回环、不持有 MySQL 凭据；Java 就绪后 `start.ps1`/`start.sh` 会自动拉起 AI。公共接口：`POST /api/agent/runs`、`GET /api/agent/runs/{runId}`、`GET /api/agent/runs/{runId}/stream`、`POST /api/agent/runs/{runId}/cancel`；更多见 [docs/api.md](docs/api.md) 与 [AI 架构](docs/ai-architecture.md)。

## 部署

多种路径的完整步骤、环境变量、systemd/Nginx/Windows 示例、备份/回滚与排障见 [deploy/README.md](deploy/README.md) 与 [docs/deployment.md](docs/deployment.md)：

| 场景 | 入口 |
| --- | --- |
| Unix 本地开发 | `./start.sh` / `./stop.sh` / `./status.sh` |
| Docker Compose 本机（Web + MySQL，可选 AI） | `.\start-docker.ps1`（Windows，可双击 `启动Docker.cmd`）或 `./start-docker.sh`（Linux/macOS）；首次自动生成 `.env`；停止用 `stop-docker.*` |
| Windows 本地开发 | `.\start.ps1` / `.\stop.ps1` / `.\status.ps1` |
| 从 Unix 客户端发布 Linux 服务器 | `cp deploy/deploy.env.example deploy/deploy.env` → 编辑 → `./deploy/deploy.sh`（`--dry-run` / `--build-only` / `--skip-build` / `--skip-db` / `--rollback`） |
| 从 Windows 客户端发布 Linux 服务器 | `Copy-Item deploy\deploy.env.example deploy\deploy.env` → 编辑 → `.\deploy\deploy.ps1`（`-DryRun` / `-BuildOnly` / `-SkipBuild` / `-SkipDb` / `-Rollback`） |
| 发布包本机启动（Linux/Windows） | 解压 `qingxiu-loom-*-deploy.zip` → `bash start.sh` 或 `.\start.ps1`；首次解压 WAR，无需 Maven/Python/外部 Tomcat；AI 需 Node 并 `npm ci` |
| 服务器端 | `deploy/remote-install.sh`：备份旧库/WAR/server → 可选迁移 → 安装 → 同步静态 → 重启 systemd → 健康检查/失败回滚；模板 `deploy/systemd/*.service` |
| 从已有库接入 | `database/migrate.sh --baseline --yes`（先确认 schema 一致）；之后 `deploy.sh` 不再重复执行已记录迁移 |
| 发布 GitHub Release | Actions → Release → Run workflow，填写版本号与 Release 说明（需先把 `pom.xml` 版本改成相同值）；产出 `qingxiu-loom-<version>-deploy.zip`（网站，含 Docker 一键启动）、`qingxiu-loom-<version>-database.sql`（全新数据库）、`qingxiu-loom-<version>-database-migrations.zip`（数据库迁移源文件与文档）三个文件 |

完整本机 MySQL 复刻（发布包解压、`config/local.properties`、`database/migrate.ps1` 执行 SQL、启动）见 [docs/deployment.md §4.4.1](docs/deployment.md#441-最短本机复刻mysql) 和发布包内 `README.md` 的「最短复刻」章节。

部署脚本不硬编码主机、IP、账号或密钥；`deploy/deploy.env` 被 Git 忽略。生产建议：Nginx 终止 HTTPS → 外部 Tomcat（ROOT 上下文）→ MySQL；AI 服务独立 systemd 只监听回环。**部署前备份，生产完整写路径请用临时账号验收后清理。**

## 仓库结构

```text
src/main/java/cn/qingxiu/   Java：web（Servlet/Filter）/ service（业务、计划、事务、AI 会话）
src/main/webapp/            JSP 页面与片段、CSS、ES Modules、本地 vendor、图片/数据
ai-service/                 Node/Pi Agent 服务（server.mjs、package.json、Unix/Windows 启动、smoke）
database/                   001–021 SQL（缺 006）、migrate.sh/.ps1、README
deploy/                     Linux 服务器部署、remote-install、systemd/Nginx 模板、本机启动源脚本、README
docs/                       技术栈/方法/算法、架构、API、数据库、AI、设计、部署、来源
scripts/                    依赖下载与编译入口（bootstrap.py）
```

## 边界

- **识别算法**是自研“全局 + 局部”双通道特征 + 轻量逻辑回归，另有可选的 51 类 tiny CNN（含 `__unknown__` 拒识，权重随 WAR）；已有同源增强、局部裁剪和论文原始照片评测，但仍无独立手机实拍集、无强透视单应、无匹配框；局部裁剪 center38 Top-1 86% 仍是短板。
- 看图与 AI 复核直接复用全局 `deepseek-flash` 的 vision（不另设独立多模态模型/密钥），只传 384px JPEG 缩略图；AI 模型偶发 `AGENT_NO_ANSWER`；部分 3D/图片行为需真实浏览器验收。

## 文档地图

- [docs/README.md](docs/README.md)：阅读顺序、文档所有权与维护规则
- [docs/tech-stack.md](docs/tech-stack.md)：**技术栈、方法与算法总览**（含已实现/设计边界）
- [docs/architecture.md](docs/architecture.md) · [docs/ai-architecture.md](docs/ai-architecture.md)（§15 计划协议、§16 AI 核心架构）· [docs/api.md](docs/api.md) · [docs/database.md](docs/database.md)
- [docs/design.md](docs/design.md) · [docs/recognition-algorithm.md](docs/recognition-algorithm.md) · [docs/heritage-sources.md](docs/heritage-sources.md)
- [training/recognition/README.md](training/recognition/README.md)：本地 51 类 tiny CNN 的训练数据、权重与接入
- [deploy/README.md](deploy/README.md) · [docs/deployment.md](docs/deployment.md) · [database/README.md](database/README.md)
- [docs/capacity.md](docs/capacity.md)：当前 Tomcat/API/识别/AI/数据库并发上限与“最大访问量”口径
- [CONTRIBUTING.md](CONTRIBUTING.md) · [SECURITY.md](SECURITY.md) · [LICENSE](LICENSE)

## 贡献与安全

欢迎 issue / PR：先读 [CONTRIBUTING.md](CONTRIBUTING.md)。改 AI 动作、权限、数据事务、来源口径或部署脚本时，请同时更新对应文档。安全漏洞请不要公开贴密钥或利用细节，按 [SECURITY.md](SECURITY.md) 私密报告。

## 许可

代码与文档以 [MIT License](LICENSE) 开源。第三方前端库保留各自许可文件（见 `src/main/webapp/assets/vendor/`）；青绣图版/来源素材的许可与使用条件见 [docs/heritage-sources.md](docs/heritage-sources.md)，**不因代码 MIT 而自动变为可自由商用**。

> 本项目为课程设计/研究型开源作品；线上站点为演示环境，不保证可用性 SLA。请勿用此项目对真实非遗作品、传承人或文化属性做未经核验的认定。
