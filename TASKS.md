# 项目状态与待办（公开版）

更新：2026-12-25。这里是项目交付状态、已实现能力、验证证据和剩余边界；不包含服务器地址、密钥、个人路径或内部操作日志。

## 当前状态

- **形态**：Java 17 + Tomcat 10.1 + JSP + 原生 ES Modules + MySQL 8；AI 为独立 Node/Pi 服务（DeepSeek 文本/视觉，可替换）。
- **内容**：50 枚已核验纹样素材（16 枚真实取样 + 34 枚来源图版 AI 提取重绘；全部对应 H05 / AHP 36，CC BY-NC 3.0），每枚保留来源、页码/图号、摄影署名与许可。
- **页面**：数字展厅、纹样图鉴/档案、独立纹样识图页（`/recognize`）、数字共创工坊、共创展厅、AI 工作台、数据洞察、账户与站长后台。
- **核心能力**：
  - 纹样识别（2026-12-24 局部特征改造）：全局颜色/方向描述子 Top-8 与全库 ORB-lite 局部描述子投票 Top-8 取并集 → 五尺度 ORB-lite（最多 500 关键点，位掩码 FAST-9 候选 + 积分图 5×5 Harris 角点响应排序）/ 2 点 RANSAC 相似变换（至少 360、最多 800 次，置信度 0.995 自适应停止）→ 10 维逻辑回归 + 几何/双向覆盖/局部支持门槛（每条查询最多一个 EXACT）；支持画面只含部分花纹或花纹较小；
  - 独立识图页 `recognize.jsp` + `recognize.js` + `recognize.css`：桌面附件上传/拖拽；手机全屏相机（实时取景/相册/快门拍照，`×` 关闭，实时流不可用回退系统相机）；结果卡含纹样小记、六维 DNA、来源图版/摄影署名/许可；AI 用自身视觉对照“用户缩略图 + 候选纹样”拼图，先给出“支持/存疑/不支持/无法判断”的算法复核，再写鉴赏；
  - 6 维纹样 DNA 与来源/审核状态分离；
  - 工坊：画布/对象分离、撤销重做、版本快照/恢复、PNG 导出、3D 纸帽预览与 A4 纸样直接打印；画布加载使用平面“平针绣环”动画（无渐变/高光）；
  - 展厅：公开作品、点赞、评论/引用回复、通知偏好；
  - AI：自适应入口（主页胶囊、评论区 AI 回复拟稿）、只读工具 + 受控站点计划、人工确认、图片上传识别 + DeepSeek 视觉对照、历史加密保存；
  - 安全：会话/CSRF、BCrypt、角色与归属校验、容量限制、CSP；未配置数据库时明确 DEMO 模式。

## 验证摘要

- 契约测试：JS 52/52 通过；Java 8 个纯契约类（含 `AssetProvenanceCheck`、`RecognitionSmokeTest`、并发/恢复/列表/信任/限流/诊断）与 5 个隔离 MySQL 集成类共 13/13 通过（`scripts/run_db_tests.ps1` 使用临时 MySQL，不触碰 `qingxiu_dna`）。
- CI：JDK 17 编译、JS 语法、52 项 JS 契约测试、`check_project.py`（含 CSS 结构检查）、Java 契约测试、`RecognitionPartialEval --assert` 离线门禁、AI 服务语法；工作流见 `.github/workflows/ci.yml`。
- 识别评测（2026-12-24，脚本与数据均为同源，不是独立手机实拍；34/50 gallery 为 AI 重绘）：
  - 完整帧 held-out（`RecognitionRuntimeEval`，100 queries）：Top-1 **98%**、Top-3 **98%**、正确 EXACT **98%**、错误 EXACT **0**；本地热身后 mean 97.1ms / p50 93.4ms / p95 158.4ms；
  - 局部裁剪（`RecognitionPartialEval`，200 queries：center52/center38/tilted55/small55）：Top-1 **95%**、Top-3 **95%**、正确 EXACT **89%**、错误 EXACT **0**；分项 center52 98%/94%、center38 86%/68%、tilted55 98%/96%、small55 98%/98%（Top-1/正确 EXACT）；
  - 局部负样本：30 张未收录论文图版 × 2 种裁剪 = 60 条，任何 EXACT **0/60**（14/60 SIMILAR、46/60 全 UNKNOWN）；
  - 核心校验：`RecognitionSmokeTest` 12 项检查全部通过（完整帧/固定角度快速通道/部分裁剪回退/center52/center38/tilted55/small55、局部标记与外接框、空白纸面、未收录图版负样本）；本地真实浏览器上传 center52 局部图得到 EXACT 与局部提示；
  - Context7 `/opencv/opencv` 文档核对（恢复后查询）：确认 ORB 默认 500 特征/1.2×/8 层、用 Harris 角点响应挑选 FAST 候选、二值描述子 Hamming、cross-check 与 ratio test 的关系、`estimateAffinePartial2D` 的 2 点/4 DOF/RANSAC 语义；据此将 RANSAC 改为至少 360、最多 800 次、置信度 0.995 自适应停止，并把关键点排序改为 5×5 Harris 响应（局部 Top-1 90%→95%、EXACT 85%→89%、`center38` Top-1 66%→86%）。七尺度、始终互近邻等试验经同数据评测未采用，详情见 [识别算法 §9](docs/recognition-algorithm.md#9-context7-文档核对与对照实验2026-12-24)；
  - 性能—效果优化：位掩码 FAST-9 环检测、积分图 O(1) Harris 查询、自适应 RANSAC；完整帧 mean 125.2ms→97.1ms（p95 185.5ms→158.4ms，约 -22%），局部 200 queries 平均 137.0ms→107.9ms，局部/完整帧指标与零错误 EXACT 不回退。归一化 320/352px、Top6 候选、cell 级 Harris 等探索因效果或错误 EXACT 回退未采用；参数与设计见 [识别算法 §10](docs/recognition-algorithm.md#10-性能与参数设计2026-12-24)；
  - 历史（2026-12-21，三尺度整图）Top-1 94%、Top-3 96%、True-in-Top-8 97%、EXACT 召回 86%、负候选误接受 0/703 仅作对照。
- P0 算法选型（同评测）：3 点仿射召回 87% 但误接受 0.28%；4 点单应误接受 3.13%；相似/仿射 MSAC 无收益；NCC 原型正负不可分。结论：保留 2 点相似 RANSAC，只把融合器改为全 Top-8 负样本重训（1604 训练对 / 800 测试对），阈值 0.90/0.20。
- 组件消融（2026-12-21 历史数据）：去颜色使 Top-8 降至 53%；单尺度 ORB 使 EXACT 召回降至 36%；去互近邻回退 79%；确定性融合 74%；去 pHash 同源测试更高，本轮已用于候选排序，pHash 保留为融合特征且模型未重训。
- 浏览器/部署：本地与生产已完成主要页面、图片显示、AI 视觉对照、评论区 AI 拟稿、工坊 3D/打印等验证；生产使用仓库内本地资源，不依赖原运营者图床。
- 画布加载动画：`studio.jsp` SSR 与 `studio.js` 动态切换均改为平针绣环（细金绣绷、循环平针虚线、中心法国结，无渐变/发光），延迟 `/api/workbench` 验证加载态、错误态与 3D/平面切换；`studio-papercraft-contract.test.mjs` 守护。
- 文案与平面风格：识图页去掉侧栏说明、标题下的长说明、底部缩略图提示与多余注脚，只保留短标签；画布加载只保留一行状态；识图页全部表面改为纯色平面（无渐变/高光/阴影，结果图不再走 shimmer 遮罩），AI 复核/来源/空态/错误态同步精简。
- 全站动效：`main` 360ms 入场/150ms 离场（位移+缩放+淡入）、首页首屏 40ms 错峰、卡片/按钮/菜单/弹窗/识图结果微动效；顶部绣线进度条改纯色；图片加载改纯色 + opacity/scale 淡入，骨架改纯色呼吸，去掉 blur 与渐变扫光；`tests/motion-contract.test.mjs` 守护。
- 独立识图页：桌面附件上传、手机 390×844 相机取景/相册/模拟实时流拍照并自动识别、结果卡来源与 AI 视觉复核、关闭返回均已用真实浏览器验证；EXACT/SIMILAR/无匹配/服务错误各有独立视图；AI 复核对照图（80KB 内）与“支持/存疑/不支持/无法判断”解析已用模拟 Agent 响应验证。生产真实 DeepSeek 视觉复核：层瓣花卉（桌面）与枕端花卉（手机）均输出“复核结论：支持”并给出左右对照的视觉理由；同一游客第二次识别显示“本设备的 AI 试用已用完，登录后可以继续”并给出登录入口。
- 手机相机修复：发现生产 `Permissions-Policy: camera=()` 直接禁用相机，导致 `getUserMedia` 失败、快门跳到系统相机；已改为仅 `/recognize` 输出 `camera=(self)`（其余页面仍 `camera=()`）。相机改为用户手势中申请/重试，点快门后授权成功会自动拍照，绝不自动打开系统相机（仅显式“使用系统相机”走 `capture="environment"`）；底部三键改为相册/快门/切换镜头等距布局，无摄像头时显示“相机未开启 / 开启相机 / 使用系统相机”；延迟授权、实时流、无摄像头三路径均已浏览器验证，生产以 Android UA + 模拟媒体流走“点快门→授权→自动拍照→EXACT”通过，原生相机打开计数 0。
- 相机排版与移动页头：相机壳改用 `visualViewport.height`/`innerHeight` 写入 `--app-height`（回退 `100vh`），修复不支持 `dvh` 的 Android 浏览器“取景与三键挤在顶部、下方大片空白”的排布；390×844 下三键纵向 748–828（视口 844），居中/贴底正常。移动页头通知去掉外圈圆环，改为 44px 纯铃铛 + 右上角未读角标，347/390 宽度下铃铛/头像/在线人数/菜单中心均为 32px（页头中心 33px）。
- 相机动态排布：不再写死高度/边距；`layoutCamera()` 实测可视视口、顶栏底边、三键顶边后解算取景框边长与中心（`min(宽×0.86, 可用高×0.92, 430)`，下限 180），顶栏贴顶/取景框动态居中/三键贴底；resize、orientation、visualViewport resize/scroll、字体加载均重算；七组视口实测全部通过（含 740×360 自动缩至 180px）。资源版本统一升至 `?v=20261222c`，避免手机沿用旧缓存。
- 相机构图上移：取景框中心从几何中点改为 `顶栏下 + 可用高×0.46`（上移 4%），生产 390×844 中心 402→375px；其余视口仍满足“顶栏–取景框–三键”无重叠、贴底、无横向溢出。
- 镜头缩放修复：查看 W3C Media Capture and Streams 约束语义（Context7 `/websites/w3_tr_mediacapture-streams`）确认 `ideal` 仅尽量满足；原方形 1600×1600 请求会让 Android 相机裁剪/数码变焦，且中心方形裁切预览更显“大”。现仅请求 `facingMode ideal` 的原生全视场，取景框按 `videoWidth/videoHeight` 等比适配（1280×720 → 335×188），拍照截取完整视频帧；资源升 `?v=20261222d`。模拟 1280×720 流实测完整帧识别 EXACT。
- 视觉能力统一：不另设独立多模态视觉模型/第二套密钥；带图提问与识图页 AI 视觉复核都走现有全局 `deepseek-flash`（`DEEPSEEK_API_KEY` / `DEEPSEEK_MODEL`，`/api/agent/runs` → `ai-service`），图片只以 384px 缩略图/用户图+候选图拼图的形式随请求发送。
- 论文原始照片评测（`RecognitionPaperEval.java`，2026-12-24 复评）：16 个真实取样的论文区域裁切 Top-1/Top-3/EXACT 均 16/16，错误 EXACT 0；29 张整图版 Top-1/EXACT 为 11/29、10/29（整页≠单纹样），错误 EXACT 0；30 张未收录论文图版负样本 0 EXACT、23/30 UNKNOWN、7/30 SIMILAR。是真实照片补充证据，但与 gallery 同源，不等于全新独立实拍。
- 检查（2026-12-25 修复后）：`scripts/check_project.py` 通过；Java/JSP 13059 行、JS 7054、CSS 4024（server/JS 64.93%，含 CSS 54.10%）。

## 架构审查修复批次（2026-12-25）

依据 [架构审查报告](docs/architecture/review/2026-12-25-qingxiu-codebase-architecture.html) 与原始证据逐项收敛；以下为最终状态（详见本轮交付说明）：

| 编号 | 状态 | 证据/说明 |
| --- | --- | --- |
| F1 | 已修复 | `site.js` 离场 `preventDefault` + 可取消 timer + `pagehide`/`pageshow` 重置；真实浏览器 1440×900 返回与 390×844 结果关闭回到 `/`，无 BFCache 弹回（`docs/architecture/review/browser-verify-2026-12-25.json`） |
| F2 | 已修复 | 新增 `domain`/`repository` 包；Servlet 已无目录/作品 SQL；全部 Service 的直接 SQL/JDBC 已迁入 Repository（作品、账户、社区、站点计划、AI 对话、个人资料、管理台、通知、记住登录、游客试用）；Service 保留连接、事务、权限与状态机，Repository 不引用 Servlet/Session；真实 MySQL 13 个 Java 测试类全部通过 |
| F3 | 已修复 | 活动目录统一 `CuratedCatalogRepository` 快照；JSP/REST/Agent/识别同源；MySQL pattern 表定位与迁移方案写入 `docs/architecture.md §4.1`（未静默切换） |
| F4 | 已修复 | `/api/ai/explain` 下线返回 `410 AI_LEGACY_REMOVED`；Java 不再含直连模型代码；API 自动化验证通过 |
| F5 | 已修复 | 历史恢复重新校验 `schemaVersion`/canvas/objects/资产归属；非法/归档资产返回 400 `INVALID_ASSET`；真实 MySQL 恢复/拒绝用例通过 |
| F6 | 已修复 | 首管理员注册改为单事务 + `GET_LOCK('qingxiu_first_admin')`；真实 MySQL 并发 8 线程仅 1 个 ADMIN |
| F7 | 已修复 | 移动 dock 6 列单行；390×844 实测 6 键同排、无溢出/覆盖，底部预留 84px 覆盖 69px dock；`studio.jsp` 短标签单行 |
| F8 | 已修复 | 作品依赖删除收敛到 `WorkRepository.deleteWorkDependents`，按叶子→父循环删除 RESTORE 链再删快照；真实 MySQL 含多级 RESTORE→RESTORE 链注销成功 |
| F9 | 已修复 | `WorkRepository.list` 用固定 5 条批量/聚合查询（版本、点赞、评论、likedBy）；12 作品查询计数测试通过且计数正确 |
| F10 | 已修复 | `BoundedExecutor`（2 线程/64 队列/AbortPolicy）+ 拒绝时释放游客试用 + prune/取消打断 Future、从队列移除并通知 Node（取消线程池饱和时同步兜底）；队列满 429；单测通过，健康检查暴露 `agentQueue` |
| F11 | 已修复 | `LoginAttemptGuard` 有界 LRU（4096）+ 过期清理 + ip+account/ip/account 计数；鉴权前只按 ip+account/ip 拦截，避免跨 IP 账号锁死；AuthServlet 接入；纯契约测试通过 |
| F12 | 已修复 | `ClientIpPolicy` 仅信任 `TRUSTED_PROXIES`（默认回环），直连伪造 `X-Forwarded-For` 无效；Nginx 示例覆盖头；`GuestTrialService` 等移除 Servlet 依赖；测试通过 |
| F13 | 已修复 | 识别索引/模型失败记录日志、暴露于 `/api/health` 与 `/api/recognize` 的 `recognition`/`recognitionDegraded`；模型校验 version/features/weights 长度与阈值范围，`engine`/`model` 随实际加载 JSON 生成；诊断快照原子发布；测试通过 |
| F14 | 已修复 | CI 增加 JS 新契约测试、`check_project.py`（必需）、Java 契约测试（含 `AssetProvenanceCheck`/Smoke）、`RecognitionPartialEval --assert`；不依赖 DeepSeek/MySQL/生产。评测/训练类仍在 `src/main`（WAR）作为后续独立 benchmark 源集优化，受 Java/JSP 占比门禁约束 |
| F15 | 已修复 | `/api/catalog` 固定 DTO 字段（含 project/license/sourceIds/referenceImage/displayImage/attribution/dna 等）；Agent 工具从目录取来源/许可，去除 H05/CC 硬编码 |
| F16 | 已修复 | 更新 architecture/api/design/deployment/ai-architecture/tech-stack 与配置示例；移除 `ASSET_CDN_ORIGIN` 残留支持；事实所有者同步 |
| F17 | 已修复 | `recognize.css` 两处多余 `)` 删除；`scripts/css_syntax.py` 接入 `check_project.py`；坏 CSS 回归测试通过 |
| F18 | 已修复 | AI 引导气泡移到印章球上方（`bottom:92px`）；仅首页顶部每次会话自动显示一次，其余页面悬停/聚焦显示，滚动隐藏；1440×900 insights/community/account 默认不遮挡，截图见 review/screenshots |
| F19 | 已修复 | 目录版本哈希覆盖全部条目/来源/图版/assetFigures 字段；识别索引缓存以目录哈希为版本，变更自动重建；Agent 来源/许可来自目录；`/api/catalog` 与 JSP/Agent 集合一致。原地替换同路径图片而不改 manifest 时需重启或调用 `invalidateIndex()` |
| F20 | 已修复 | `localExact` 与 EXACT 条件统一（`support>=8 && exactGeometry`）；结果卡局部提示仅由 EXACT + coverage/area 阈值决定；极端低覆盖 EXACT 契约测试通过 |

验证命令：`python -S scripts/check_project.py`；`node --test tests/*.test.mjs`；`python -S scripts/run_java_tests.py`；`pwsh -File scripts/run_db_tests.ps1`；`node scripts/browser-verify.mjs`；识别评测 `RecognitionSmokeTest`、`RecognitionPartialEval --assert`、`RecognitionRuntimeEval --assert`、`RecognitionPaperEval`。真实浏览器报告：`docs/architecture/review/browser-verify-2026-12-25.json`。浏览器脚本允许游客 AI 复核在试用用尽时返回一次 `/api/agent/runs` 429（并记入报告）；其他 4xx/5xx 仍按失败处理，核心识别结果与返回/关闭流程必须继续通过。

## 已知边界

- 识别评测是同源增强/局部裁剪/同一批论文图版；无独立手机实拍集、无强透视单应、无前端匹配框（仅 API 返回归一化内点外接框）。
- 局部裁剪 center38 Top-1 86%、低分辨率真实取样和高度重复几何纹样仍是短板；局部负样本 14/60 返回 SIMILAR（不误报 EXACT）。
- 50 张 gallery 中 34 张是 AI 提取重绘；EXACT 只表示与 gallery 强几何对应，不认定原件、民族、地域或寓意。
- 来源图版为 H05（Aila Pullinen, 2015, AHP 36）；使用条件为 CC BY-NC 3.0（署名/非商业），不用于商业再分发。
- AI 需配置 `DEEPSEEK_API_KEY` 等环境变量；未配置时知识问答不可用，不影响本地图鉴/工坊基础浏览。
- 部署脚本面向标准 Linux + Tomcat + MySQL + systemd + Nginx 环境；真实生产域名/密钥/SSH 配置不入库。
- 完整部署步骤见 [deploy/README.md](deploy/README.md) 与 [docs/deployment.md](docs/deployment.md)；本地启动见 [README.md](README.md)。

## 待办 / 后续

1. 独立手机实拍评测集（含真实负样本、不同光照/角度/背景；局部裁剪与论文真实照片评测已完成，见上，但仍与 gallery 同源）。
2. 去 pHash 的独立复验（候选排序已移除 pHash，模型特征仍保留）。
3. 用真实强透视样本评估是否需要仿射/单应。
4. 更低误接受的 SIMILAR 校准或前端匹配区域可视化（API 已返回内点外接框）。
5. 可选的部署者自有 CDN 说明（仓库默认全部本地资源，不提供任何个人图床地址）。
6. F2 已完成：Service 层不再直接执行 SQL/JDBC，`WorkService`、`AuthService`、`CommunityService`、`SiteCommandService`、`AiConversationService` 与设置类服务均通过 Repository 访问数据库；事务、归属、管理员锁、`revision` 冲突与单次计划语义保留，并由真实 MySQL 集成测试覆盖。
7. 纹样识别算法审查（2026-12-25）：P0-1 已改为先用 `ImageReader` 校验头部尺寸与总像素再解码（2048px / 4,194,304 像素上限）；P0-3 已加识别接口独立 4 并发许可、500ms 等待、429 `RECOGNIZE_BUSY`；P0-2 已新增固定角度 `icon` 快速通道（`mode=auto|icon|photo`，pHash/dHash/4×4×4 颜色/方向硬门槛，纯特征查询本机约 1.15ms，部分裁剪自动回退完整链路）；拍照/局部 photo 链路仍约 68–76ms，不含解码；P1（模型重训/颜色门槛/匹配缓存/热刷新）仍待评估。详见 [审查记录](docs/architecture/review/2026-12-25-recognition-algorithm-review.md)。
8. 轻量 CNN 已训练并接入（2026-12-25）：`training/recognition/train_tiny_cnn.py` 以 50 个素材的 gallery、cutout 与已审核展示重绘为三个视图，增加第 51 类 `__unknown__`（44 张训练图库外图版、2–4 枚纹样拼贴难负样本、随机纹理/背景、纯色块与随机噪声；11 张图版留作未知验证/测试），训练 64×64、约 8.4 万参数的小模型；增强包含任意角度旋转、真实透视、布料/桌面/纸张背景、软阴影、侧光/暗角、反光、白平衡偏移、运动/失焦模糊、噪声、手指边缘遮挡与 JPEG 压缩，并提供 `--preview-only` 预览实际 64px 训练图。当前 51 类权重：known test Top-1 93.33%、Top-3 99.25%，unknown test 召回 92.2%；本地 `mode=photo` 实测已知原图 94%、工坊重绘 84%、随机合成图 30 张仅 1 张返回匹配。`RecognitionCnn.java` 负责纯 Java 推理，按 `fastRecognize → tiny CNN → ORB/RANSAC` 顺序接入；CNN 明确判为 unknown 时直接返回无匹配，不再让 ORB 兜底，已知类低置信度或模型缺失时仍回退 ORB。模型缺失/损坏时自动回退原有链路；说明见 `training/recognition/README.md`。

## 公开仓库清理与部署验证（2026-12-22）

- **移除的无用/过程文件**：`docs/concepts`（含 AI 生成记录）、`docs/archive`（旧版资源与移除凭据）、`docs/benchmarks`、`docs/ai-redraw-prompt.md`、`docs/brand-logo-prompts.md`、未使用的 CNN 权重/训练脚本（`recognition-cnn.json`、`training/`）、个人图床映射（`imagebed-map.json`）、`derivatives/archive` 被拒图、内部审计/重绘/重试 JSON、根目录历史设计书、未使用的 `hoop-preview` 资源、依赖上述过程文件的内部脚本。仓库从 697 个跟踪文件收敛到 **626 个**。
- **隐私/密钥处理**：移除文档、页面、脚本、数据中的个人域名/邮箱/IP/本机路径与原图床地址；页脚与隐私页改为通用文案；`TASKS.md` 改为公开状态摘要（生产操作日志本地留存、不入库）；所有示例配置只留占位符，未发现真实 API key/密码/私钥；`.gitignore` 增补 env/pem/key/.codex 保护。
- **本地资源**：`raster-assets.js` 去掉图床映射与 CDN 分支，始终使用仓库内 `/assets/`；仓库不再含任何外部图片映射；生产已清空 `ASSET_CDN_ORIGIN`、禁用 Nginx imagebed sub_filter、删除静态目录中的 `imagebed-map.json`/`recognition-cnn.json` 并同步本地资源；50 枚素材的 104 个 manifest 资源路径全部 200，浏览器首页请求仅同源 `/assets/`。
- **从 GitHub 导出的全新副本验证**：`git archive HEAD` 得到 632 个文件 → `python -S scripts/bootstrap.py` 重新下载依赖并编译通过 → 37/37 契约测试通过 → `npm ci` + `npm run check` 通过 → `start.ps1` 在空配置下 DEMO 模式启动，`/api/health` 200、首页 200、本地图片/模型 200 → `deploy/deploy.ps1 -BuildOnly` 成功产出 96.7MB 发布包。
- **GitHub / 生产状态**：清理提交 `5638924` 已推送，CI `50939784595` success；生产已部署该版本并同步静态资源；`/api/health` 200，层瓣花卉识别 `EXACT 99`（inliers 160，modelScore 0.986），衍生图 `SIMILAR 20`；临时部署文件已清理。
