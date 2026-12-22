# 当前交付与续接任务

更新：2026-12-20。唯一活动任务表。用户发送“继续”时从这里恢复，不停在计划或阶段汇报。

## 最新交付检查点（2026-12-21 第十三增量，CI 修复 + 算法设计 P0 选型与诚实重评）

- **CI 修复（先做）**：`scripts/bootstrap.py` 增加 429/5xx/网络异常指数退避重试（尊重 Retry-After）、Maven Central 双镜像切换、并发从 5 降到 3、单文件最小体积校验；`.github/workflows/ci.yml` 增加 `.tools/lib` 缓存（key 含 `pom.xml` 哈希），并把 Action 升级到 Node 24 线（checkout@v5、setup-java@v5、setup-python@v6、setup-node@v5、cache@v6）。本地模拟 429 两次后第 3 次成功验证；推送提交 `faf03dc` 后 CI `50759417364` **success**。
- **P0 候选对比（同 100 held-out queries / 运行时全部 Top-8 候选，703 负对）**：
  - 2 点相似 RANSAC（当前）：Top-1 94%、Top-3 97%、EXACT 精确率 100%、召回 86%、误接受 0/703；
  - 3 点仿射：召回 87%（+1），但精确率 97.75%、误接受 2/703（0.28%）→ 拒绝；
  - 4 点单应：精确率 79.05%、误接受 22/703（3.13%）→ 拒绝；
  - 相似/仿射/单应 + MSAC：无收益或仍误接受 → 拒绝；
  - 低纹理 NCC 原型（64×64 梯度幅值、8 变体、无平移/尺度搜索）：Top-1 31%、Top-3 41%，真值 NCC 中位 0.15 vs 最佳负候选 0.216，不可分 → 不采用；
  - 结论：**保留 2 点相似 RANSAC**；瓶颈是重复/几何纹样 ORB 内点 0–5，不是变换自由度不足。
- **组件消融（同一评测，除基线外共用同一融合模型、未逐项重训）**：去颜色 Top-8 仅 53%、EXACT 召回 51%（颜色关键）；单尺度 ORB 召回 36%（三尺度关键）；去互近邻回退召回 79%（+7 来自回退）；确定性融合召回 74%（+12 来自 logistic）；去 pHash 在同源测试上更高（Top-1 100%、召回 88%、True-in-Top-8 100%、负候选 UNKNOWN 99.86%），但未重训/未独立复验，暂不删 pHash，列为待验证项；去梯度方向召回 86%、Top-1 96%，不单独删。
- **本轮真正的算法改进**：`RecognitionTrainer` 训练/评测改为运行时真实全部 Top-8 候选（不再只抽 3 负样本、不再把 Top-8 外真值补回评测），训练 1604 对 / 测试 800 对；在零误接受约束下重训 10 维逻辑回归，得到 `exactThreshold=0.90`、`similarThreshold=0.20`、同一几何门槛（minInliers 6、ratio 0.25、coverage 0.0625）。新模型：Top-1 **94%**、Top-3 **96%**、True-in-Top-8 **97%**、EXACT 精确率 **100%**（86 真/0 假）、EXACT 召回 **86%**、负候选误接受 EXACT **0/703**、负候选 UNKNOWN 61.7% / SIMILAR 38.3%；14 条未达 EXACT：11 条 ORB 内点不足 + 3 条真值未进 Top-8。
- **口径更正**：旧记录的 97/100/100/88/0 来自“只抽 3 负样本 + 评测时补回 Top-8 外真值 + 错误计算 True-in-Top-8”；本次已作废并修正 `RecognitionTrainer`、`docs/recognition-evaluation.md`、`README.md`、`docs/tech-stack.md`、`docs/highlights.md`、`docs/recognition-algorithm.md` 与契约测试。
- **代码/文档**：新增 `RecognitionP0.java`（离线对比实验，不参与运行时）与 `.runtime/recognition-p0.json` 结果；`OrbLite` 抽出可复用的 `match(..., mutualFallback)` 与多尺度 `extract` 重载（运行路径保持默认）；`PatternRecognitionService` 仅增加离线消融用确定性打分方法；新模型写入 `recognition-model.json`。
- **验证**：本地 `RecognitionTrainer` 输出 1604/800 与上述指标；P0 12 个配置全部跑完；全部契约测试 **29/29 PASS**；生产已部署（备份 `pre-20261221-084311`）并同步 `/var/www/qingxiu-assets/assets`；生产 `/api/recognize` 层瓣花卉 `EXACT 99`（inliers 160，modelScore 0.986），衍生图仍 `SIMILAR 20`；健康检查 200。
- **提交/CI**：CI 修复 `faf03dc`（CI `50759417364` success）；算法设计/重训/诚实重评提交 `33d9161` 已推送，CI `50937612885` **success**；全部契约测试 29/29；`check_project` 48.59%（Java/JSP 9835；JS 6407；CSS 3999；`server/JS` 60.55%，仍低于含 CSS 的 50% 内部目标，如实记录）。

## 上一检查点（2026-12-21 第十二增量，自适应 AI 入口：主页胶囊 / 评论区 AI 回复 / 拟稿卡片）

> 注：本检查点之后，2026-12-21 第十三增量对纹样识别做了 P0 选型与诚实重评，旧指标 97/100/100/88/0 不再有效；以顶部“第十三增量”和 `docs/recognition-evaluation.md` 为准。

- **用户要求**：AI 键要动态变换、自然融入网页——主页保持胶囊；评论区变成 AI 回复按钮；有设计感。
- **主页/通用页胶囊**：`ai-widget.jsp` 把原圆形 orb 改为织纹胶囊（徽记 + “青绣 AI” + 上下文短句 + 在线人数 + ↗）；默认 `minimized:true`，点击胶囊展开面板，最小化回到胶囊；按页面动态换文案：主页“问纹样 · 找来源”、图鉴“识图 · 比对馆藏”、纹样“问这枚纹样”、共创展厅“问作品 · 聊赏析”、数据洞察“问 AI 读数据”等；引导气泡左移让出胶囊宽度（276px）。
- **评论区 AI 回复**：`community.jsp` 评论表单操作行新增纸墨描边的“✦ AI 回复”胶囊按钮与 `#community-ai-draft` 拟稿区；`community.js` 实现 `toggleAiDraft/generateAiDraft/cleanAiDraftText`：调用真实 `/api/agent/runs`（`page=community`，把作品标题/作者/回复目标写入 prompt），轮询后渲染草稿；有 loading/error/retry/“换个角度”/“插入评论框”状态；**只填入 textarea，不自动发表**；打开评论弹窗时全局胶囊隐藏（`body.dialog-open .ai-widget` 淡出禁用），关闭弹窗恢复；拟稿区自动滚入视野。
- **设计语言**：沿用靛青/纸白/绣线金/朱红；胶囊暗底金边、活动人数绿点；评论区按钮纸白底、展开后墨底金字；拟稿卡为纸色渐变 + 左上织角 + 圆形“✦”印；移动端胶囊收紧、隐藏人数，按钮 44px 高，评论区按钮与草稿可换行；动效 180–260ms、`cubic-bezier(.23,1,.32,1)`，保留 `prefers-reduced-motion` 之外的项目既有规则。
- **真实生产验证**：生产部署（备份 `pre-20261220-161129`）、同步静态资源；真实浏览器：主页胶囊 `208×52`、面板默认隐藏、点击展开 460px；共创展厅打开评论弹窗后全局 widget opacity 0/pointer none、AI 回复按钮可见；点击后真实 DeepSeek 生成评论草稿（约 130 字，结合“青绣创作”画面与版面节奏），点击“插入评论框”后 textarea 填入、草稿收起、评论数保持 3（未自动发表）；关闭弹窗后胶囊恢复 opacity 1；无 console/network/exception。截图：`.runtime/site-e2e/screenshots/ai-capsule-home-desktop.png`、`ai-capsule-home-mobile.png`、`ai-key-community-draft-prod.png`。
- **草稿清洁**：发现模型会在正文后追加“（约 130 字，为评论草稿；未引用作品简介…如需代你发表…）”元说明；已增强 prompt 禁止字数/括号备注/免责声明，并加 `cleanAiDraftText` 去除尾部元说明与包裹引号，再截 500 字。
- **测试**：新增 `tests/adaptive-ai-trigger-contract.test.mjs`（2 项：胶囊/上下文/弹窗让位；评论区 AI 按钮/拟稿 API/只填不发表/关闭清理/错误重试/去元说明）；全部契约测试 **29/29 PASS**；`check_project` 48.59%（Java/JSP 9835；JS 6407；CSS 3999；`server/JS` 60.55%，含 CSS 仍低于 50% 内部目标）。
- **本地训练实验（2026-12-21）**：用 uv + CPU PyTorch 本机训练约 8.4 万参数小 CNN（50 类 × 96 增强 = 4800 训练；独立增强测试 1200）：Top-1 90.0%、Top-3 94.75%；但开放集置信度分离不足（正确样本中位数 0.254，非图鉴图版 OOD 最大 0.672），**未启用**、不参与 EXACT/SIMILAR 判定，状态标记 `experimental-not-enabled`；权重 `recognition-cnn.json` 与脚本 `training/recognition/` 已提交并随 WAR 到生产静态目录；详见 `docs/recognition-evaluation.md §7` 与 `training/recognition/README.md`。- **限制**：评论拟稿是独立的 /api/agent/runs 草稿流，不进入全站 AI 会话历史；草稿不会自动发表，需用户编辑后点“发表评论”；模型偶发 `AGENT_NO_ANSWER` 时显示重试；其他页面仍为胶囊，未逐页做更多内联入口。

## 下一步计划（2026-12-21，纯算法升级；不做 CNN、不训练视觉模型）

用户 2026-12-21 明确：没有要求训练 CNN，要求的是**设计算法**；CNN 实验只是我的误解，不再投入。下一步按以下顺序继续，从“几何验证升级”开始，不新增训练数据、不引入 OpenCV/ONNX/GPU，不改 AI 入口与数据库：

**先做选择实验，不预设结论（P0）**：在 100 条 held-out 查询和 300 负候选上离线对比候选方案，再决定实现哪个；候选包括：① 现有 2 点相似 RANSAC；② 3 点仿射 RANSAC；③ 4 点单应 RANSAC；④ 同一匹配集上的 MSAC/LO-RANSAC 评分改进；⑤ 64×64 梯度/边缘图上的 NCC 模板相关兜底；⑥ phaseCorrelate/ECC 类稠密对齐（仅作对照，预计纯 Java 成本高）。判据：EXACT 召回、负候选误接受 EXACT、Top-1/Top-3、2 核 p95 延迟、内存增量、无新依赖；胜出者才进入实现，不达标不启用。

**算法设计加分项交付物（P0 同步产出）**：① 候选算法对比表（能力/失败模式/2 核延迟/内存/依赖/淘汰理由）；② 当前算法的严格逐项消融表（去掉 pHash/颜色/方向、三尺度、互近邻、逻辑回归各测一次）；③ 失败案例分类与边界；④ 答辩可讲述的“为什么这样设计”叙事。全部写入 `docs/recognition-algorithm.md`、`docs/recognition-evaluation.md`、`docs/highlights.md`，不把设想写成已实现。

1. **几何验证升级（P1，先做）**
   - 在 `OrbLite` 中把/补充 2 点相似变换为 **3 点仿射 RANSAC**（旋转+缩放+剪切+平移，6 参数），强透视再评估是否上 **4 点单应 DLT + RANSAC**；保留相似变换作为低内点回退；
   - 采样/重投影误差/内点统计沿用现有口径（360 次采样、≤5.5px、内点≥6、ratio≥0.25、coverage≥1/16），输出 `transform` 证据；不放松误接受；
   - 用同一套 `RecognitionTrainer` held-out（100 queries/400 pairs）对比：Top-1、Top-3、EXACT 精确率/召回率、负候选误接受 EXACT；不低于当前（97/100/100/88/0）才保留。

2. **低纹理/重复纹样兜底验证（P2）**
   - 只针对 ORB 几何失败的候选（当前 12 条漏检：鞋垫格纹、竹片针法、领口带等）；
   - 用 **64×64 灰度梯度方向/幅值粗网格** 做模板相关（8 个粗变体 + 小范围平移/缩放搜索，无训练），得到 `textureScore`/`textureMargin`；
   - 仅当“召回一致 + textureScore/Margin 高于在负样本上校准的阈值”才允许升级关系；目标 EXACT 召回 90%+ 且负候选误接受 EXACT 仍为 0；不达标不启用。

3. **评测与上线门槛（P3）**
   - 同一套 held-out + 新随机种子独立增强集；目标：EXACT 精确率 ≥99%、误接受 ≤1%（优先 0）、Top-3 ≥99%、热身后 <120ms；不达标不上线；
   - 更新 `docs/recognition-algorithm.md`、`docs/recognition-evaluation.md`、`docs/highlights.md`、`TASKS.md`；新增/更新契约测试；部署后同步 `/var/www/qingxiu-assets/assets` 并验证。

4. **边界与清理**
   - 不启用 CNN：`recognition-cnn.json` 保持 `experimental-not-enabled`，不进入识别链路；若用户确认不需要，可随后移除权重/训练脚本/实验记录，当前不擅自删除；
   - 衍生图/重绘图不混入原件 gallery；若要做衍生图参考索引，只能标 SIMILAR，另行评估，不阻塞 P1/P2。

**明天续接入口**：读本段与顶部检查点，先运行 `python -S scripts/check_project.py` 和现有契约测试，确认工作区干净后从 P1（`OrbLite` 仿射 RANSAC）开始；不要重新启动 CNN 训练。

## 上一检查点（2026-12-20 第十一增量，带图提问：图片显示 + DeepSeek 视觉对照）

- **用户问题**：截图里只显示 `[上传图片：image.png；浏览器图样识别：...]` 文本，图片未正常显示；希望有图片输入时，AI 用视觉能力把图片与算法结果对照后再回答。
- **深度模型确认**：`ai-service/node_modules/@earendil-works/pi-ai/dist/providers/data/deepseek.json` 中 `deepseek-flash` 声明 `"input":["text","image"]`（DeepSeek V4.1 Flash），Pi 的 `PromptOptions.images` 支持 `{type:"image",data,mimeType}`；不需要新模型或新依赖。
- **浏览器**：`assistant.js`、`ai-widget.js` 附件增加 `thumb`（384px JPEG data URL）；发送时 `body.image` 随 `/api/agent/runs` 发送；用户消息气泡渲染 `.assistant-chat-image` / `.ai-widget-image` 图片；历史消息映射保留 image；附件条发送后清空。
- **Java**：`AgentServlet` body 上限 16KB→300KB，校验 `image`（jpeg/png/webp、≤160KB）、写入 `Run.image` 并转发 Node；`/api/agent/runs` 接受 image；`AiConversationService.Message` 增加 image 字段，所有 `ai_message` 查询读取 image，`append(..., rawImage)` 加密保存；`messageView` 返回 image；迁移 `021_ai_message_image.sql` 增加 `ai_message.image MEDIUMTEXT NULL`。
- **Node**：`readJson` 上限 64KB→300KB；`/v1/runs` 校验并解析 image；`runAgent` 通过 `session.prompt(prompt, {images:[...]})` 把图片交给模型；系统提示与 run prompt 明确要求“先观察图片，再与算法识别结果对照；一致可确认，不一致或 UNKNOWN/SIMILAR 时要指出视觉差异；仍不得认定原件/民族/地域/寓意”。
- **隐私**：`privacy.jsp`、docs/ai-architecture、docs/design、docs/api、README 更新：原图仍不上传；384px 缩略图会发给模型服务商并在登录用户历史中加密保存；游客仅当前浏览器显示；不用于训练。
- **本地与生产验证**：本地真实 DeepSeek 视觉测试返回了对画面（深色底、玫红层瓣、黑色勾边、黄绿叶片）的详细观察，并与算法 EXACT 对照；登录用户历史 `image` 字段存在且刷新可显示。生产已部署（备份 `pre-20261220-152828`）并同步 `/var/www/qingxiu-assets/assets`、应用 DB 迁移 021；生产用临时账号真实上传 `minhe-layered-flower` 提问“这张图是什么花纹？请用你的视觉观察与算法识别结果对照后回答”：图片气泡正常显示（`imageCount=1`）、识别为 `层瓣花卉局部` EXACT、AI 回答同时描述画面细节、确认视觉与算法一致、并引用图鉴资料（研究图9实物照片裁取/民和/花卉）；历史消息返回 `image`（`historyImageCount=1`）；无 console/network 异常；临时账号已清理。
- **测试**：新增 `tests/ai-image-vision-contract.test.mjs`（3 项，Java 转发/加密/迁移、Node 图像输入与对照指令、双入口 UI/历史/隐私）；全部契约测试 **29/29 PASS**；`check_project` 47.74%（Java/JSP 9336；JS 6265；CSS 3955；`server/JS` 59.84%，含 CSS 仍低于 50% 内部目标）。
- **提交/CI**：提交 `6fa2ac6` 已推送；CI `50644224015` **success**；生产已于 23:27 部署新 WAR/AI（备份 `pre-20261220-152828`）、同步静态目录并应用迁移 021。- **限制**：历史消息中的旧图片不会重新送入模型（仅本轮图像作视觉输入）；只传 384px 缩略图，不传原图；模型偶发 `AGENT_NO_ANSWER` 仍存在；本地 `start.ps1` 在 9000 端口时 AI→Java 工具地址仍可能用 8080 导致工具 fetch failed（生产 8080/8787 正常）；生产部署脚本仍因旧 `known_hosts` 主机键警告返回 exit 1，但远端安装/重启/健康检查成功。

## 上一检查点（2026-12-20 第十增量，纹样识别两阶段算法 + 轻量融合模型 + 亮点总表）

- **问题**：用户询问纹样识别现状，要求改成“快速缩小搜索范围”的算法；训练大模型不现实，但可训练轻量、服务器能跑的小模型；算法要设计好，全部亮点/加分项要写入文档。
- **识别实现（纯 Java，无 OpenCV/BoofCV/GPU/外部推理）**：
  - 浏览器只发最长边 384px 的 JPEG 缩略图（`#F7F5EF` 纸色底；原图不上传、不落盘）；旧 16 位 hash 仍走 legacy dHash 回退。
  - 第一层快速召回：63-bit DCT pHash + 4×4×4 CIELAB 直方图 + 12 维梯度方向直方图（循环移位余弦）+ 参考 8 个旋转/镜像粗变体 → 加权分 Top-8；只有 Top-8 进入第二层。
  - 第二层 `OrbLite`：最长边 256px 灰度、三尺度金字塔 1.0/0.65/0.42、FAST-9 角点、强度质心方向、旋转 256-bit BRIEF、Hamming+Lowe ratio、两点 RANSAC 相似变换 + 最小二乘精化；输出 matches/inliers/inlierRatio/coverage/meanError。
  - 第三层轻量模型：`RecognitionTrainer` 离线对 50 枚素材做 6 个确定性增强（前 4 训练/后 2 测试），训练 10 维逻辑回归（`assets/data/recognition-model.json`，10 权重 + bias）；在线 10 次乘加 + sigmoid；无模型时回退确定性融合；`ApiServlet.init` 启动后台预热索引/模型。
  - 判定：几何门槛 + `score≥0.80` → EXACT；`score≥0.50`/recall 达标 → SIMILAR；否则 UNKNOWN；返回 `relation`、`confidence`、`evidence`、`engine`；legacy 保留。
- **评测（held-out，100 queries/400 pairs，详见 `docs/recognition-evaluation.md`）**：Top-1 **96%**、Top-3 **99%**、True-in-Top-8 **100%**、EXACT 精确率 **100%**（81 真/0 假）、EXACT 召回 **81%**、负候选误接受 EXACT **0%**、负候选 UNKNOWN 54% / SIMILAR 46%；本地浏览器原图 EXACT 100（inliers 155，edgeSim 0.997）、旋转 16°+缩放 0.82+裁剪 14% EXACT 99、随机负样本 UNKNOWN；启动预热后首请求 182ms（含浏览器压缩+网络），纯识别热身后约 56–67ms；此前首请求约 6.2s，已由后台预热消除（预热未完成时仍会等待）。
- **修复**：orientation 相似度由 L1 直方图点积改为余弦归一化，`edgeSim` 从 0.087 修复到 0.997；ORB 由单尺度改为三尺度金字塔，held-out Top-1 从 70% 提升到 96%、EXACT 召回从 20% 提升到 81%；透明素材统一纸色底合成。
- **隐私与 AI**：`privacy.jsp`、`ai-service` 提示词更新：识别结果只作文本线索，不把缩略图交给模型；AI 不得声称看过原图；EXACT 仍不能认定原件/民族/地域/寓意。
- **文档**：新增 `docs/highlights.md`（12 类亮点/加分项唯一总表 + 证据/验证/边界）、`docs/recognition-evaluation.md`；重写 `docs/recognition-algorithm.md` 为已实现链路与限制；更新 README、docs/README、tech-stack、api、architecture、highlights 链接。
- **测试与检查**：新增 `tests/recognition-contract.test.mjs`（3 项）；全部契约测试 **29/29 PASS**；`check_project` 现为 **47.30%**（Java/JSP 9339；JS 6407；CSS 3999；`server/JS` 59.31%，仍低于含 CSS 的 50% 内部目标，如实记录）；本地浏览器验证 `compressChatImage` 产出 `data:image/jpeg;base64`（约 20KB）、hash 回退、两阶段 EXACT/UNKNOWN，无 console/network 异常。
- **生产发布（2026-12-20 22:45–23:00）**：使用 `.runtime/ssh/qingxiu_deploy_rsa` + `ubuntu@82.157.113.3` 完成 WAR + AI `server.mjs` 安装（备份 `/opt/qingxiu/backups/pre-20261220-144511`，部署包 `qingxiu-20261220-144422-f5714ae.tar.gz`）；`deploy.ps1` 因旧 `known_hosts` 主机键警告返回 exit 1，但远端安装/重启/健康检查完整成功。**关键根因修复**：生产 Nginx 的 `/assets/` 实际从 `/var/www/qingxiu-assets` 静态目录提供，本次部署未同步该目录，导致浏览器仍加载旧 `chat-image.js`/`assistant.js`/`studio.js`（旧 dHash 识别、旧纸模弹窗，用户上传图片显示“没有足够接近的记录”，3D 也异常）；已从新 WAR 提取 `assets/` 同步到 `/var/www/qingxiu-assets/assets`（`recognitionScale` 已确认存在、`assistant.js?v=20261220e`、模型文件 22:27）并 `chown qingxiu:qingxiu`。同步后生产验证：`minhe-layered-flower` gallery → **EXACT 100**（inliers 160，engine `recall+orb-lite+fusion-v1`）；随机渐变负样本 → UNKNOWN；工坊 3D → `.studio-hat-stage` ready、四视角、无绣绷，直接打印调用 `window.print` 1 次、打印根 3 页/0 文字；`/api/health` 200，`qingxiu`/`qingxiu-ai` active，WAR/server mtime 22:45，AI `CLEAR_CANVAS` 存在。**后续部署必须配置 `QINGXIU_SYNC_ASSETS_CMD`**（或手工同步 WAR 的 `assets/` 到 `/var/www/qingxiu-assets/assets`），否则 Nginx 会继续提供旧 JS/CSS。
- **准确率/轻量迭代（2026-12-20 23:10–23:18）**：针对 19 条 held-out EXACT 漏检（全部几何验证未过门，集中在重复/几何纹样的强缩放+裁切增强），在 ORB 匹配中增加**互近邻回退**（Lowe ratio 候选 <10 时加入 mutual-nearest，RANSAC 提纯），保持 `minInlierRatio=0.25`、`exactThreshold=0.80` 不放宽；重训后 held-out：Top-1 **97%**、Top-3 **100%**、True-in-Top-8 100%、EXACT 精确率 100%、EXACT 召回 **88%**（TP 88/FN 12/FP 0/TN 300，F1 0.936）、负候选误接受 EXACT 0%；剩余 12 条漏检为重复/几何纹样（鞋垫格/竹片/领口带等）在强缩放下 ORB 仅 0–5 个内点，仍召回但不误报 EXACT。轻量性不变：纯 Java、10 权重 ~1KB、热身后约 56–80ms。生产已于 23:17 部署新 WAR（备份 `pre-20261220-151716`），`/api/recognize` 生产验证层瓣花卉 `EXACT` 98、名称 `层瓣花卉局部`、health 200、`qingxiu`/`qingxiu-ai` active；工坊 3D/打印此前已复测通过。
- **Context7**：早先两次查询因网络 `fetch failed` 失败；2026-12-20 23:10 网络恢复后已通过 Context7 查阅 OpenCV ORB/2-NN ratio/RANSAC 与 scikit-learn precision/recall/F1/confusion matrix 文档，写入 `docs/recognition-evaluation.md §6`；对照确认我们遵循 ORB + ratio + RANSAC inlier 标准路线，差异是使用 2 点相似变换而非 4 点单应；评测补齐混淆矩阵/F1；无新增第三方运行依赖。
- **名称更正（2026-12-20 23:05）**：`minhe-layered-flower` 的 `sa层瓣花卉` 改为 **`层瓣花卉局部`**；更新 `patterns.json`、`media-manifest.json`、`redraw-report.json`、衍生图 JSON、`embroidery-review.jsp`、`data/curation/*`；遵守“不改已应用迁移”约定，未改 `017`，新增幂等迁移 `database/020_rename_layered_flower.sql`；生产已同步到 `/opt/tomcat/webapps/ROOT/assets/data`、`/var/www/qingxiu-assets/assets/data`、衍生图 JSON 与 JSP，并直接执行 DB `pattern.name` 更新（`minhe-layered-flower → 层瓣花卉局部`）、重启 `qingxiu`；生产验证 `/patterns/minhe-layered-flower`、`/assets/data/patterns.json`、`/api/recognize` 返回名称均为 `层瓣花卉局部`，无 `sa层瓣` 残留；测试 24/24 PASS（recognition-contract 新增名称/迁移断言）。

## 上一检查点（2026-12-20 第九增量，3D 纸帽替换预览弹层 + 站长改角色）

- **3D 预览改为纸帽**：工坊“平面编辑 / 3D 预览”的 3D 视图不再使用原 `hoop-preview.js` 绣绷，而是实时渲染当前创作的桶形纸帽（正面/侧面/俯视/内部，懒加载 Three.js，共用纹样合成与圆顶内衬）；`studio.js` 的 `setMode('3d')` 改为 `createStudioHatPreview`，提示改为“纸帽 3D 成品预览”。原 `hoop-preview.js` 文件保留但不再被引用。
- **打印不再需要预览**：移除 `hat-pattern-dialog` 弹窗、3D/A4 预览页签和 `studio.preview_papercraft` 动作；顶部按钮改为“打印纸模”，手机 dock 改为“打印/纸模”，点击后 `printHatPattern(design)` 直接生成 3 页 A4 纸样并调用 `window.print()`；AI 的 `studio.print_papercraft` 同样直接打印；AI “看 3D 纸帽”改走 `studio.switch_view {view:'3d'}`。站点动作从 24 调整为 **23**；`studio.print_papercraft`/`studio.export_json`/`studio.arrange` 保留。
- **实测**：本地浏览器 3D tab 渲染 `.studio-hat-stage canvas`（4 个视角按钮），无绣绷/弹窗；点击“打印纸模”后 `window.print` 调用 1 次、无对话框、打印根 3 页且纸面 0 文字、无 console/network 异常。
- **站长修改角色**：`AdminService.setUserRole`（ADMIN 二次校验、事务 `FOR UPDATE`、禁止改自己、仅允许 USER/ADMIN、降级时校验至少保留一名启用管理员、成功后吊销目标记住令牌）；`AdminServlet` 新增 `POST /api/admin/users/{id}/role`；`PageServlet` 传 `adminSelfId`；`admin.jsp` 角色列改为下拉（自己的下拉禁用、操作列显示“当前账号”）；`admin.js` change 后确认、POST、失败恢复原值、成功刷新。本地临时账号实测：USER→ADMIN 成功、ADMIN→USER 成功、改自己 400 `CANNOT_CHANGE_OWN_ROLE`、非法角色 400 `BAD_ROLE`、停用自己 400 `CANNOT_DISABLE_SELF`；临时账号已清理，未改动现有用户。新增 `tests/admin-role-contract.test.mjs`（2 项）。
- **回归**：全部契约测试 **20/20 PASS**（editor 3、work-store 3、site-command 5、studio-papercraft 3、studio-ai-clear 2、studio-ai-full 2、admin-role 2）；`check_project` 为 **44.64%**（Java/JSP 8209；JS 6228；CSS 3951；`server/JS` 56.86%，仍过 55% 门槛；含 CSS 低于 50% 为已知项）。- **交付/验证状态**：提交 `23e36ea` 已推送；CI GitHub Actions `50625320308` success（JDK17 编译 + JS 语法 + 20 项契约 + AI 语法 + 文档检查）。发布包含 `qingxiu-20261220-122830-153e73b.tar.gz`（SHA-256 `ed62c368...`）已本地构建。
- **生产未更新**：当前会话没有可用 `deploy/deploy.env`，SSH 探测 `82.157.113.3`/`qxzz.kayro.cn` 报 `Permission denied (publickey)`，且该主机已知主机键已变化；未擅自绕过主机键校验，因此线上仍为上一版本。需要部署时请提供/配置 `deploy/deploy.env` 后执行 `.\deploy\deploy.ps1 -SkipDb`（本包仅含 WAR/JS/Java 与 AI `server.mjs`，无 DB 迁移）。
- **待办/未验证**：生产部署与真实浏览器回归、AI 完整工具链在生产的真实模型复测、实际物理打印/纸帽粘合、admin 角色变更的生产账号实测（生产不创建测试账号）；`site-commands.js` 仍保留未使用的 `studio.preview_papercraft` 文案分支（无服务端动作，不影响运行）。

## 上一检查点（2026-12-20 第八增量，AI 工坊操作补全；预览动作已由第九增量移除）

- **问题**：用户要求“清空画布然后随便设计最后打印”，AI 只能给出 SET_BACKGROUND + ADD_MOTIF，旧图案不会被删，且没有纸模打印动作；用户指出“AI 要都可以做（除账号相关）”。
- **清空能力**：`propose_design_edit` 新增设计动作 `CLEAR_CANVAS`（Node schema/校验/摘要 + Java `DESIGN_ACTION_TYPES` + 浏览器 `reviewProposal`），只清空 objects、不改画布尺寸/底色，置于其余动作前；`SET_BACKGROUND`/`ADD_MOTIF` 不再被当作清空。AI 提示词明确要求用户说清空/重新开始时使用 CLEAR_CANVAS。
- **工坊 AI 动作补全**：站点动作从 20 增至 **24**（第九增量移除 `studio.preview_papercraft` 后为 **23**）：新增 `studio.preview_papercraft`（已被移除）、`studio.print_papercraft`（生成 3 页 A4 纸模并打开系统打印框）、`studio.export_json`（导出设计参数 JSON）、`studio.arrange {objectId, kind: ring|grid, count?, rows?, columns?, gap?}`（需确认；调用共享 `proposeArrangement`，按素材真实宽高比排布，只替换所选图案）；Java 校验整数/排布范围、`site-commands` 确认集/文案、`studio.js` 处理器、Node 提示词与 `submit_site_plan` 描述全部同步；配合已有 apply_proposal/switch_view/undo/redo/save_design/export_png，工坊 AI 覆盖清空、增删改、复制、图层、画布/底色、撤销重做、保存/另存、导出 PNG/JSON、3D/平面、纸模打印、环绕/行列排布。账号相关（打开设置/开关提醒）保持既有最小能力；改密/退出/注销/管理员仍不开放。
- **回归验证**：新增 `tests/studio-ai-full-contract.test.mjs`（2 项：24 动作/处理器/提示词/确认覆盖 + `proposeArrangement` 环绕/行列几何与其他图层保留）、`tests/studio-ai-clear-contract.test.mjs`（2 项）；全部契约测试 18/18 PASS；本地浏览器验证 `reviewProposal([CLEAR_CANVAS, SET_BACKGROUND, ADD_MOTIF])` 通过并应用（2 枚→1 枚）、`preview()` 打开 3 页预览、`print()` 调用 `window.print` 且打印根 3 页/0 文字、对话框保持；无 console/network 异常。AI 服务的真实模型复测与生产发布见下一记录。
- **说明**：AI “操作要全”以**业务动作**为边界：页面导航、工坊编辑/排布/保存/导出/预览打印、作品管理、展厅筛选/互动、洞察聚焦、助手新会话；账号与管理员操作不开放；选择图层、拖动/缩放交互、图片放大/下载等瞬态 UI 操作不作为站点动作。

## 上一检查点（2026-12-20 第七增量，工坊纸模预览与 A4 打印接入）

- **新功能**：工坊顶部“预览与打印”和手机 dock“纸模”入口，弹窗含“成品预览 / A4 纸样 · 3 页”两页签。成品预览用**当前设计**在浏览器实时生成 3D 桶形纸帽（正面/侧面/俯视/内部，懒加载 Three.js）；纸样页显示 3 张 A4 预览；点击“打印 / 另存 PDF”只打印纸模。纸样不含任何文字/页码：帽子 600×130 mm、帽口带 30 mm、圆顶半径 600/(2π)=95.49 mm；第 1 页帽身 0–275 mm、第 2 页帽身 275–550 mm + 横放的 50 mm 尾段、第 3 页只有整圆帽顶；梯形涂胶搭边用于页间、收口和顶边粘圆顶。纹样来自当前创作（`composeCanvas`）；对话框标注“当代桶形手工示意，非民族传统帽型”，来源/许可见作品署名；不改数据库、不改作品、不增加服务端常驻计算。
- **实现文件**：新增 `src/main/webapp/assets/js/hat-pattern.js`（当前设计合成、3D 纸帽、3 页 SVG、圆顶内衬/帽口带/内部视角、懒加载 Three.js、独立打印根）；新增 `assets/css/hat-pattern.css`（弹窗/预览 + `@page A4 landscape 6mm` 打印，`body > *:not(#hat-pattern-print-root)` 隐藏站点）；`studio.jsp` 增顶部按钮、手机 dock 和弹窗；`site.js` 在工坊挂载；`layout.jsp` 仅 studio 加载 CSS 并 bump 版本（site.js `20261220h`、hat-pattern.js `20261220c`）。未改 AI 动作白名单/服务端计划逻辑。
- **真实浏览器验证（本地 `9000`，当前创作=已选枕端花卉，深靛背景）**：工坊打开弹窗后 `dialogOpen=true`、3D canvas 就绪、`previewSheets=3`、`previewImages=4`、`printSheets=3`、`printImages=4`、`printText=0`、打印按钮可用；打印模拟下 `#hat-pattern-print-root` 可见，三个 `.hat-print-sheet` 均 285×198 mm；Chrome 生成 PDF **3 页、A4 横向（MediaBox 841.92×594.96 pt）、748,399 bytes**，第 1 页帽身花纹、第 3 页整圆帽顶；无 console/network 异常。
- **回归中修复**：预览与打印同时存在于同一文档时，SVG `clipPath`/`pattern` id 重复导致打印页圆顶的图案方形外溢；现给预览/打印分别加 `hat-preview`/`hat-print` 前缀，圆顶按圆裁切正常（第 3 页已渲染核验）。
- **测试**：新增 `tests/studio-papercraft-contract.test.mjs`（3 项，纯 Node/CI）：600×130/600/(2π)/页面与搭边几何、3 页且纸面无文字/预览与打印 id 隔离/A4 横向打印 CSS、工坊入口-弹窗-懒加载-当前设计接线；连同既有 editor 3 + work-store 3 + site-command 5 共 **14/14 PASS**；`check_project` 44.49%（Java/JSP 8138；JS 6179；CSS 3976；`server/JS` 56.84% 仍过 55%，含 CSS 低于 50% 属已知项）。已加入 CI/README/CONTRIBUTING/tech-stack 测试命令。
- **生产发布与多端验证**：部署 `qingxiu-20261220-studio-papercraft.war`（备份 `ROOT-before-studio-papercraft-*`），`/api/health` 200；生产 `/studio` 含 `studio-pattern-open`、`hat-pattern.css?v=20261220a`、`hat-pattern.js` 200；真实 Chrome 生产测试：当前创作 1 枚枕端花卉，弹窗打开、3D 就绪、预览 3 页/4 图、打印根 3 页/4 图/0 文字、PDF 3 页 A4 横向 748,399 bytes，无 console/network 异常；移动端 390×844：弹窗 352×820、3D canvas 正常、页签可用、无横向溢出（截图 `.runtime/site-e2e/screenshots/studio-hat-mobile-*.png`）；桌面截图 `studio-hat-preview-{3d,sheets,inside}.png`。CI 成功（run 50618797533，33s）。
- **待补/限制**：当前纸模固定成人通用码（成品帽围 600 mm）、无帽檐、无流苏/银铃；纸面是纸模搭边不是缝纫缝份；3D 是成品示意，不替代实物粘合验证；打印需 A4 横向 100%（关闭“适合页面”），实际物理打印机未测；纸模图案由当前设计平铺/取圆，复杂创作在筒身接缝与圆顶边缘可能被裁切；`hat-pattern.js` 懒加载 Three.js，只影响工坊弹窗，不进首页。

## 上一检查点（2026-12-20 第六增量，站点级 AI 命令路由回归与本地化修复）

- **目标核对**：站点级 AI 命令路由已具备共享能力注册（`SiteCommandService` 10 路由/23 动作 + `site-commands.js` 页面宿主）、服务端计划校验/持久化（`018_site_command_plan`、claim/result 状态机、归属/过期/单次消费）、三入口统一运行时（`handleAgentPlan` → 跨页 pending → `initSiteCommands` claim/确认/执行/回执）、确认与破坏性二次确认、幂等/并发保护、结果审计字段和 8 个带动作页面宿主（catalog/pattern/community/assistant/insights/studio/works/account）；home/plate 仅导航，无动作宿主。
- **真实浏览器 runtime 回归（本地，2026-12-20）**：修复测试夹具对工坊全站悬浮框的旧假设（工坊已改自带 AI 面板）后，`run-runtime.mjs` **16/16 PASS**：跨页 quick view、同页展厅筛选、同页参考图、空动作跨页、同页洞察聚焦、提案跨页取消、同页提案确认、确认兜底与保存取消、工坊撤销/重做/3D、处理器失败中止后续、缺失处理器、过期、归属不符、重复 claim 回放、in-flight 防重、非法路径/畸形计划；计划 claim/result 均真实落库，截图/证据在 `.runtime/site-e2e/`（本地产物）。
- **回归中发现的真实问题并修复**：
  1. `site.webmanifest` 图标用了 `assets/images/...`，相对 manifest 解析成 `/assets/assets/images/...` 404；改为 `images/icon-192.png` / `images/icon-512.png` / `images/maskable-512.png`。
  2. 本地未配置 `ASSET_CDN_ORIGIN` 时，`raster-assets.js` 仍读取历史 `imagebed-map.json` 把工坊图案指到 `assets.kayro.cn`，被新 CSP 拦截；现在 `SecurityFilter` 将已校验的 `ASSET_CDN_ORIGIN` 作为请求属性输出到 `<meta name="qingxiu-asset-cdn">`，`raster-assets.js` 仅在该 origin 与映射 URL 同源时使用 CDN，否则全部走仓库本地资源；生产仍保留图床配置。
- **CI 回归守卫**：新增 `tests/site-command-contract.test.mjs`（5 项，纯 Node，无需 MySQL/DeepSeek）：服务端 10 路由/23 动作唯一清单、确认/鉴权策略与浏览器 `CONFIRM_REQUIRED_ACTIONS`/`DESTRUCTIVE_ACTIONS` 一致、每个动作在目标页面模块有注册处理器、三入口均调用 `handleAgentPlan` 且 `initSiteCommands` 在页面挂载后执行、Node 工具/Java 内部工具/公开 claim-result API/迁移表接线；已加入 CI 与 README/CONTRIBUTING/tech-stack 测试命令。
- **验证**：`node --test tests/site-command-contract.test.mjs` 5/5；`run-runtime.mjs` 16/16；本地重新启动后无 CDN 请求/无 CSP 拦截；生产发布与 CI 见下一次记录。既有服务端隔离测试（331+12、208 等）与真实 DeepSeek 写操作 E2E 证据沿用 `.runtime`，本轮未改 AI 工具/动作语义，仅修复资源解析与测试夹具。
- **生产发布与最终验证**：部署 `qingxiu-20261220-ai-routing-regression.war`（备份 `ROOT-before-ai-routing-regression-*`）；生产 `/api/health` 200；`/studio` 的 `qingxiu-asset-cdn` meta 为 `https://assets.kayro.cn`、`site.webmanifest` 为 `images/icon-*` 且三个图标 200；真实 Chrome 打开工坊：50 枚素材全部来自 `https://assets.kayro.cn`、0 坏图、0 CSP/console/network 错误、`#ai-widget=false`、`#studio-ai-open=true`；本地纯 JS 契约 11/11（editor 3 + work-store 3 + site-command 5）；`run-runtime.mjs` 16/16；CI 结果见本次推送。`check_project` 为 44.49%（Java/JSP 8138 行；JS 6179；CSS 3976；`server/JS` 56.84%；含 CSS 仍低于 50% 的已知项）。
- **待补/限制**：`home`/`plate` 无页面动作（只支持导航）；`catalog.p`/`community.work` 越界回退限制沿用 §15.7；真实 DeepSeek 本轮未重新调用（只读/写操作真实模型路径沿用第六增量之前的证据；本轮只修复资源解析与测试夹具，未改 AI 工具/动作语义）；现有 Java 隔离测试仍依赖 MySQL 环境，CI 只跑纯契约测试。

## 上一检查点（2026-12-20 第五增量，全站统一加载/错误状态与错误页）

- **统一状态系统**：新增 `assets/css/ui-state.css` + `assets/js/ui-state.js`（`.ui-loading` / `--inline/--compact/--dark/--error`、`.ui-spinner`、`.ui-skeleton`、`button.ui-busy`、`.ui-route-progress`；`setLoading/setError/clearState/setBusy/withBusy`；`role=status/alert`、`aria-busy`；英文 `Failed to fetch` 统一转为中文网络提示）。设计规范新增 `docs/design.md §7.5`，并按 7.5 逐项覆盖页面/元素。
- **首屏/离场不再白一下**：`motion.js` 只为初始视口之外的内容添加 `motion-reveal`（首屏不晚隐藏）；`motion.css` 取消 `body` 淡到透明，改为 `main` 轻降至 .78 + 顶部 2px 绣线进度线 + `aria-busy`，`pageshow` 复位；链接离场实测 `leaving=true, main≈.79, progress≈.55`，导航后恢复 1/0。
- **逐页统一**：作品页 SSR 骨架 + 错误重试/预览 spinner/全部异步按钮 busy；个人中心数据面板/日历/作品网格（共享 spinner+shimmer）+ 错误/重试 + 偏好/密码/注销/退出/登录按钮 busy；展厅预览 shimmer、详情/评论加载与失败重试、点赞/删除/下载/发表 busy（图标按钮只禁用 + aria-busy）；AI 工作台历史/会话加载+失败重试、回答 pending 气泡 spinner、附件识别状态、发送 aria-busy；AI 悬浮框/工坊 AI 状态 spinner + 发送 aria-busy；洞察 6 张图表统一加载 + 失败重试；通知先开弹层再加载/失败重试/全部已读 busy；辅助排布预览加载/失败重试；站长操作 busy；图片加载器扩展到 quick-view/弹层/排布/上传预览，动态 `src`/`hidden` 重新挂 shimmer。
- **错误页统一**：新增 `ErrorServlet` + `pages/error.jsp`，web.xml 将 400/403/404/500 映射到 `/error`，复用站点布局与 `.ui-loading--error` 语言（含返回展厅/图鉴/工坊）；删除无样式 `not-found.html`；404 实测返回 404 状态并展示统一错误页。
- **验证**：本地 + 生产真实 Chrome，1440 与 390 各 8 页（首页/图鉴/展厅/作品/AI 工作台/个人中心/洞察/工坊）加载后 0 残留 loader、0 坏图、0 横向溢出、0 console/network/exception；`.hero-copy`/`.page-heading`/`.studio-top`/`.kpi-row`/`.chart-panel` 等首屏 opacity 恒 1 且无 `motion-reveal`；生产评论接口阻断→统一错误+重试→恢复 3 条评论（重试已验证）；快速查看图片 `.media-frame.media-loaded` 且 overlay 移除；本地 404 浏览器检查通过。尚未重跑真实 DeepSeek 写操作 E2E（本轮未改 AI 协议/后端工具，只改前端状态与错误复制）；未测 Safari/Firefox/真机；登录态作品/账户/历史会话的加载态只做了代码审计与生产游客路径验证。
- **Java/JSP 占比（用户要求关注）**：当前 `scripts/check_project.py` 为 **44.49%**（Java/JSP 8138 行；JS 6179；CSS 3976；`server/JS` 56.84% 已过 55% 门槛；含 CSS 44.49% 仍低于 50% 内部目标）。本轮把加载/错误/空态标记尽量放在 JSP，并新增 `ErrorServlet`、`ReviewServlet`、`error.jsp`、把 107KB 的 `embroidery-review` 页面转为服务端 JSP（+539 服务端行），未用空壳代码或格式技巧凑数；`check_project` 仍如实失败。GitHub Linguist 本来就将 JSP 归入 Java（所以语言条不单列 JSP）；此前 HTML 13.8% 不是 JSP，而是两份生成的 review HTML：已把站点对照页改为 `WEB-INF/views/pages/embroidery-review.jsp`，移除 `output/` 重复生成物并忽略，仓库不再跟踪任何 `.html` 文件；`.gitattributes` 不再做无用的 linguist 覆盖。
- **文件整理（用户要求，不重复/后缀正确）**：`src/main/webapp/embroidery-review.html` → `WEB-INF/views/pages/embroidery-review.jsp`，新增 `ReviewServlet` 映射 `/embroidery-review` 与旧 `/embroidery-review.html` 别名，链接同步（图鉴、工坊）；`scripts/build_embroidery_collection.py` 改为输出 JSP；`output/`（26 个生成文件：review 复制页、品牌过程稿、生成文本）整体移出公开仓库并加入 `.gitignore`；`not-found.html` 已由 `ErrorServlet + error.jsp` 取代；docs 中 `output/` 引用改为“本地生成物、已忽略”；`favicon.svg` 等引用核对存在。`data/raw` 与 `assets/images` 中 65 组相同哈希是“原始证据 + 站点发布副本”的有意保留（来源审计需要），不是冗余生成物。当前仓库 `git ls-files "*.html"` 为空。
- **生产发布（最终包）**：构建并部署 `qingxiu-20261220-review-jsp.war`（含统一加载/错误状态、`ErrorServlet`、`ReviewServlet`、review 页 JSP 化；备份 `ROOT-before-review-jsp-*`，前序 `unified-loading*` 也已备份）；生产 `/api/health` 200；`/embroidery-review` 与旧 `/embroidery-review.html` 均 200（50 组对照、无旧 HTML 引用）；`/no-such-page` 404 统一错误页；评论接口阻断→“评论暂时无法读取 / 网络连接中断，请检查网络后重试。/ 重试”→解除后恢复 3 条评论；快速查看图片 `media-frame media-loaded` 且 overlay 移除；8 页生产审计 0 残留 loader/0 坏图/0 溢出/0 console/network/exception。`check_project` 为 **44.49%**（仅既有比例门禁失败；`server/JS` 56.84% 通过）；GitHub 远端树已确认 0 个跟踪 `.html`、0 个 `output/`；语言统计 API 仍返回旧缓存（HTML 220,379 / Java 488,547），已再次推送触发异步重算；当前 JSP 文件页标注为 “Java Server Pages”，归类 Java，重算后以仓库 Languages 为准。

## 上一检查点（2026-12-20 第四增量，视觉收口、开源工程化与发布）

- **画布加载态 & 工坊 AI 去重（用户反馈后）**：`studio.jsp` 加载占位改为整块画布尺寸（靛青底 + 金色环形加载 + 主/副文案），`polish.css` 覆盖 `.canvas-preparing` 全尺寸（原为 115×360 窄条）；`editor-page.js` 并行发起 workbench/studio 模块加载，阶段文案“加载工坊素材→读取草稿→生成画布”，失败在画布内显示错误；`studio.js` 平面/3D 切换共用同一加载态并移除 `is-loading`；`.canvas-hint` 预留高度避免就绪时上下跳动。`layout.jsp` 不再在 `/studio` 挂载全站 AI 悬浮框/引导气泡（`/assistant` 原本就不挂载），工坊只保留自带 AI 协作面板与移动 dock AI。本地浏览器验证：无 JS 占位 `#studio-canvas` 与 `.canvas-preparing` 同为 454×454（移动 320×320）、就绪前后 y 同为 310、`widget=false`/`guide=false`/`fab=false`、点击 AI 协作正常打开、无 console/network 错误；资源版本 `polish.css/site.js/editor-page.js/studio.js` → `20261220c`（其余 ai-widget/studio-ai 为 b，site-commands 为 a）。**闪白修复**：用户截图显示加载中先显示工坊 → 整页空白 → 淡入 → 完成；根因是 `motion.js` 在首屏已显示后才给 `.studio-top/.studio-layout/...` 注入 `motion-reveal`（opacity:0），再经 IntersectionObserver 淡入。`motion.js` 已移除工坊选择器（工坊自带画布加载态），`polish.css` 增加 `body[data-page="studio"] .motion-reveal{opacity:1!important;transform:none!important;transition:none!important}` 兜底；本地 Chrome 采样 `.studio-top/.studio-layout` opacity 恒为 1、无 console/network 错误；`motion.js`/`site.js`/`polish.css` 版本升到 `20261220d`。生产已发布 `qingxiu-20261220-noflash.war`（备份 `ROOT-before-noflash-*`）：线上 `site.js/polish.css` 为 `20261220d`、工坊无 `ai-widget`；真实 Chrome 采样 `.studio-top/.studio-layout` opacity 恒为 1、无 console/network 错误；无 JS 占位 454×454/移动 320×320、就绪 y 同为 310、AI 协作弹层正常。生产已部署 `qingxiu-20261220-studio-loader2.war`（备份 `ROOT-before-studio-loader-*`）：健康 200；真实 Chrome 验证无 JS 占位 454×454/移动 320×320、就绪前后 y 同为 310、`widget=false/guide=false/fab=false`、AI 协作弹层正常、无 console/network 错误。部署时发现：手工构建把 `.tools/lib` 中旧/新两套 `tomcat-embed-*` 一并打进 WAR（10.1.57+10.1.63），外部 Tomcat 报重复 `org_apache_jasper_el` fragment 导致 404；已清理旧 jar、WAR 排除容器提供的 `tomcat-embed-*/ecj-*/jakarta.annotation-api-*`（10 jars，107MB），并同步修复 `deploy/deploy.sh`/`deploy.ps1` 的打包过滤。
- **设计师子代理视觉收口（task-24）**：新增 `src/main/webapp/assets/css/polish.css`（318 行）+ `layout.jsp` 最后加载 1 行；不改 JS/Java/文案/数据/AI 协议/字体栈。修复移动工坊 dock 被 AI 胶囊 5/5 遮挡、首页 701–900px 导览条/图注/气泡重叠、移动工坊 sheet 包含块错位；剪布/贴布叶角语言延伸到弹窗、首页主图、纹样档案、社区错落悬挂、我的作品、洞察数据展签、工作台、速览；纸白小字金/红对比 `--gold-ink`/`--red-ink`（低对比探针 14→0）；目录首屏首卡提前约 100px（548→448@1440）；390/320 触控目标 124→0；`#works-notice:empty` 隐藏；眉标改朱砂菱形。48 视口审计 0 横向溢出/0 console/network 错误/0 坏图；after 39 张 + 交互 18 + 登录态 13 截图；报告 `.runtime/design-polish/REPORT.md`（本地产物）。字体未接入：设计子代理准备的霞鹜文楷/马善政/Cormorant 提案移至 `.runtime/design-polish/font-proposal/`（OFL，供用户以后决定）。
- **开源工程化（task-25）**：新增 `LICENSE`（MIT）、`README.md`（开源入口：能力/技术栈/算法速览/快速开始/部署/文档）、`docs/tech-stack.md`（技术栈/方法/算法/实现边界）、`CONTRIBUTING.md`、`SECURITY.md`、`.gitattributes`、`.github/workflows/ci.yml`（JDK17 编译 + JS 语法/契约 + AI 服务检查 + advisory 检查）、`docs/assets/screenshots/`；移除无关个人 PDF。
- **部署与 SQL**：新增 `deploy/`（`check-env.sh/.ps1`、`deploy.sh/.ps1`、`remote-install.sh`、`remote-rollback.sh`、`deploy.env.example`、`systemd/*.service`、`nginx/*.example`、`env/*.example`、`README.md`）、`database/README.md`、`database/migrate.sh/.ps1`（`schema_migrations` + SHA-256 漂移检测）、根 `start.sh`/`stop.sh`/`status.sh`、`ai-service/start.sh`；重写 `docs/deployment.md`（Unix/Windows 本地与远程、环境变量、SQL、systemd/Nginx、备份回滚、排障、安全）。SQL 兼容修复（经 lead 同意）：`004_profile.sql` 幂等加列；`005_extra_patterns.sql` 动态解析/空库安全跳过；`017_all_creation_assets.sql` 自包含来源/地域/项目；全新库 001→019 全部成功（27 表/50 素材+DNA/17 行迁移记录/无演示数据）、重复执行幂等、既有库克隆行哈希不变。**`pom.xml` 补齐 HikariCP 5.1.0 / slf4j-api 2.0.16 / slf4j-nop 2.0.16**，修复全新环境 bootstrap/Maven 缺运行依赖。
- **开源前本地化/安全**：默认资源改回本地 `/assets/`（生产演示可选自有 CDN）；移除 `layout.jsp` 对原图床的 `preconnect`；`site.webmanifest` 图标改本地 PNG；`SecurityFilter` CSP 由 `ASSET_CDN_ORIGIN` 显式配置（默认仅同源，生产 `/etc/qingxiu/app.env` 设为 `https://assets.kayro.cn` 保留图床）；文档说明不要把复刻部署指向他人图床。工作树/历史密钥扫描未发现真实密钥；不发布 `.runtime/.tools/target/config/local.properties/deploy/deploy.env`。
- **验证**：`bootstrap` 通过；`editor-contract` 3/3、`work-store` 3/3（更新为当前登录/草稿契约）；`check_project.py` 仅既有 Java/JSP 占比 **44.77% < 50%** 失败（其余链接/语法通过）；`bash -n` 全部 shell 通过、3 个 PS1 解析通过；`check-env.sh --local`/`check-env.ps1 -Local` 各 23 pass；`deploy.sh --dry-run/--build-only`、`deploy.ps1 -DryRun/-BuildOnly` 成功；remote-install/rollback 沙箱（建库/迁移/备份/健康失败回滚/同步失败回滚/`--skip-db`）通过；`start.sh/status.sh/stop.sh` 隔离端口验证；设计 48 视口审计 + 对比度/触控/遮挡复测。真实 Linux/systemd/外部 Tomcat/Nginx/真实 SSH 上传未实测（沙箱模拟）；JDK 17 实机未验证（本机 JDK 25）；设计仅 Windows headless Chrome。
- **依赖安全修复（GitHub Dependabot 提示后）**：`pom.xml` 内嵌 Tomcat 由 10.1.57 升级到可用的 **10.1.63**（10.1.58 未发布到 Maven Central；10.1.59+ 已含修复），`bootstrap.py` 重新下载并编译通过；`ai-service/package.json` 增加 `overrides` 将传递依赖 `semver` 提到 7.8.6、`minimatch` 提到 11.0.19（Pi 1.8.0 仍正常解析，`npm run check` 通过；本机 npm 镜像 audit 端点不可用，以 Dependabot 重扫为准）。README/tech-stack 版本同步。生产外部 Tomcat 已随后备份并升级：2026-12-20 从 10.1.57 升至 **10.1.63**（`/opt/qingxiu/backups/tomcat-10.1.57-before-10.1.63-*`、`ROOT-before-tomcat-upgrade-*`、`qingxiu_dna-before-tomcat-upgrade-*`；`catalina.jar` Bundle-Version 10.1.63、首页/`polish.css`/`/api/health` 200、`/community` 真实 Chrome 无错误；升级后服务健康）。Dependabot 6 条告警（Tomcat 4 critical + semver + minimatch）均已转为 fixed。
- **公开仓库与 CI**：`https://github.com/jeoor/qingxiu-loom` 已创建并推送 clean release 提交 `a4857a2`，随后补充 CI 徽章 `b1530bd`、依赖安全修复 `f8d3806`（697 files；单提交发布快照，本地开发历史保留 `archive/dev-history`）；GitHub Actions `CI` 成功（JDK17 编译 + JS 语法 + editor/work-store 契约 + AI npm ci/语法 + advisory check_project）。README 增加 CI 徽章。
- **生产发布（2026-12-20 设计收口 + CSP 本地化）**：备份 DB 与旧 WAR 到 `/opt/qingxiu/backups/*-before-design-csp-*`；生产 `/etc/qingxiu/app.env` 增加 `ASSET_CDN_ORIGIN=https://assets.kayro.cn`；上传 `qingxiu-20261220-design-csp.war` 并重启/同步；`polish.css` 200、`site.js?v=20261220b`、CSP 仍允许图床、`site.webmanifest` 本地图标；生产 `/community` 真实 Chrome 无 console/网络/失败请求。开源仓库：`https://github.com/jeoor/qingxiu-loom`（公开初始发布提交；开发历史保留本地 `archive/dev-history` 分支；不含 `.runtime`/`.tools`/`target`/本地配置/真实密钥）。

## 最新交付检查点（2026-12-20 第二增量，评论删除、AI 选项按钮、AI 架构设计）

- **用户端评论删除（已实现）**：`DELETE /api/community/works/{workId}/comments/{commentId}`，登录用户可删自己的评论、游客可删当前设备自己的游客评论；评论不存在/已删/跨作品 404 `COMMENT_NOT_FOUND`，非本人 403 `COMMENT_FORBIDDEN`；软删除，`comments` GET 返回 `{items,count}` 与 `mine/deleted`，有活后代的已删评论以“已删除”占位保留线程，父已删子回复 `parentAuthor/parentBody` 掩码；`agentComments` 增加 `mine`（run owner 自己的评论），不返回占位。评论区“删除”按钮仅 `mine===true` 显示；手动删除走原生 confirm，AI 删除不弹原生 confirm；删除成功后计数用 `count` 刷新。后端隔离测试 119 PASS（`.runtime/comment-delete-test/REPORT.md`）；前端 11/11（`.runtime/community-comment-delete.test.mjs`）。
- **AI `community.delete_comment`（第 20 个动作）**：route community，`{workId, commentId}`，requiresAuth=true、requiresConfirmation=true；Java 校验登录/公开作品/评论归属/未删除；只允许登录用户自己的评论；游客通过页面手动删除，不能通过 AI；runtime 加入确认型 + `DESTRUCTIVE_ACTIONS`（与 works.delete 同款红色警告 + 勾选“我已知晓：删除后无法恢复”，未勾选确认禁用）。
- **AI 选项/拟稿按钮（HITL 回答协议）**：`submit_answer` 新增可选 `suggestions`（最多 3 项；支持字符串或 `{label,prompt}`；Node 归一化输出对象数组 `[{label,prompt}]`，label≤40、prompt≤200、prompt 缺省=label，去重/清洗）；提示词规定仅在需要用户确认对象/选择候选/确认拟稿时给出 1–3 条真实可发送选项；正文简洁说明问题，不再写长“请回复…”；`prompt` 必须自包含（含草稿正文/完整对象），保证游客/无历史也能继续；普通回答/已有确认弹层的计划不滥用；fallback 结果 `suggestions: []`。Plan 确认仍由 site-commands 弹层负责。
- **三入口选项 UI**：`ai-widget.js`、`assistant.js`、`studio-ai.js` 渲染“需要你确认”卡片（暖纸底/金边/朱红强调/靛青主按钮）；按钮显示 label，`title` 为 prompt 摘要，`data-prompt` 保存完整 prompt；点击发送完整 prompt（widget/assistant 进入下一轮；studio 填入并提交）；全部 textContent/DOM API，无 innerHTML 注入；widget sessionStorage 保留选项与已用状态；assistant 历史回放不伪造按钮；195 PASS（`.runtime/clarify-test/REPORT.md`，15 张截图）。旧运行时 16/16；site-commands mock 41/41。
- **真实 DeepSeek + 浏览器 E2E（本地，临时账号/作品已清理）**：① 手动删除 A 的评论：仅 A 自己的 2 条显示删除，B/游客无按钮；确认后仅 1 次 DELETE、A2 移除、计数 5→4。② AI 删除 A 的带回复评论：`search_community_works`→`list_work_comments`→`community.delete_comment{workId:"6",commentId:"2"}`，确认框复选框未勾选禁用→勾选确认；DB 软删，列表变“已删除”占位，B 回复保留并显示“回复 @已删除”，计数 4→3。③ “帮我给展厅里的作品点赞”（2 件公开作品）：模型不猜，`submit_answer` 列 2 件候选 + 3 个按钮；点击“给《评论测试作品B》点赞”自动进入下一轮并 `community.set_like`，DB 新增点赞。④ “写两条评论草稿…先不要提交”：模型列草稿 A/B，选项 `{label:"用草稿 A",prompt:"用草稿 A 给《…》发表评论：<完整草稿>"}`；点击后下一轮提交 `community.comment`，确认框展示正文原文，评论写入、计数 3→4。证据 `.runtime/comment-delete-e2e/REPORT.md` 与 5 个 JSON。
- **选项直显具体内容（用户反馈后的第三增量，已上线）**：用户指出“用草稿 C / 用草稿 D”按钮看不到草稿内容；三入口改为 `label` 小号短标签 + `prompt` 去掉 label 前缀后的完整具体内容（不截断到 80 字；简单 `prompt===label` 仍只显示 label）直接显示在按钮内，点击仍发送完整 prompt；Node 提示词要求 prompt 以 label 开头并含完整草稿/具体内容；`clarify` 测试 **288 PASS**（含 >80 字草稿逐字完整、移动端无溢出、XSS 纯文本、三入口点击/禁用/历史回归）；Node 27+30 项单测/假 provider 通过。生产已部署 `qingxiu-20261220-ai-options-content.war` + `server.mjs`（备份 `*-before-option-content-*`）；线上 `v=20261220b`；真实 AI 草稿冒烟显示按钮“用草稿 A 发评论”+ 完整草稿内容（按钮可见文本/`ai-clarify-option-text` 含草稿原文；无 plan、无写入；临时账号已注销清理）。`check_project` 占比 45.61% 仍为已知未通过项。详细证据 `.runtime/clarify-test/REPORT.md`、`.runtime/comment-delete-e2e/prod-options.json`。
- **AI 核心架构**：`docs/ai-architecture.md` 新增 §16（AI 为第一交互入口的分层架构、读/说/做三协议、HITL 确认矩阵、权限矩阵、扩展 recipe、可观测与路线）；明确当前“轮次暂停 + 自包含选项”而非 mid-run 阻塞式 ask_user 的架构取舍；补充 §15 的 20 动作/`community.delete_comment`/`suggestions` 与 docs/api 端点。
- **字体（用户 2026-12-20 指示：先不管；Noto 方案不采用）**：用户指出 Noto Serif/Sans 不够艺术、与网站风格不一致，随后明确“字体的事你先不管”。因此当前**不接入、不改 app.css/layout/CSP、不部署**；仅保留已下载的 Noto 分片/`fonts.css` 于 `.runtime/fonts/staged/`（不用于上线）。字体正式方向改为待定：候选“霞鹜文楷（标题）+ 文楷屏阅/思源黑体（正文）+ Cormorant Garamond（西文）”“站酷小薇体（标题）+ 文楷屏阅（正文）”“马善政毛笔楷书（仅品牌/题签点缀）”；等用户确定后再按 COS/自托管接入。已建 task-21（暂缓）。
- **测试与版本**：`bootstrap` 通过；`editor-contract` 3/3；`http_smoke` 通过；`check_project.py` 仅剩既有 Java/JSP 占比 **45.79% < 50%** 失败；旧运行时 16/16；clarify 195/195（测试夹具 api 版本已随 `20261220a` 对齐）；site-commands 41/41；community 11/11；50 枚素材/5 组隔离图沿用。全部前端资源版本统一 bump 为 `20261220a`（含 site-commands/community/ai-widget/assistant/studio-ai/site.js/layout 等）；Node/Java 无迁移。
- **本地清理**：本地临时账号/作品/版本/评论/点赞/计划/会话/消息/提醒偏好/Chrome 已清理（app_user=1、design_work=1、comments=0、likes=0、plans=0、convs=0）。提交 `472ea95`（本增量实现与文档）。字体按用户指示暂缓，不阻塞本轮。
- **生产发布（2026-12-20 01:05–01:12 CST，无新迁移）**：发布前备份生产库、旧 WAR、旧 `server.mjs` 到 `/opt/qingxiu/backups/*-before-ai-options-*`；上传 `qingxiu-20261220-ai-options.war` 与 `server.mjs`，重启 `qingxiu-ai`/`qingxiu`、执行 `qingxiu-sync-assets`；健康 200。线上资产为 `v=20261220a`；`site-commands.js` 含 `community.delete_comment`、`community.js` 含 `data-delete-comment`、`ai-widget.js` 含 `ai-clarify`；`GET /api/community/works/13/comments` 返回 `{items,count:3,...}` 且每项有 `mine/deleted`。生产真实 AI 草稿选项冒烟：临时账号在 `/community` 发送“给《我的青绣创作》写两条评论草稿…先不要提交”，模型 `search_community_works` 后 `submit_answer` 无 plan，返回两条草稿，UI 渲染“需要你确认”+ `用草稿 A`/`用草稿 B` 两个按钮（prompt 含完整草稿正文）；未点击/未写入；随后注销临时账号并清理（生产 qa 用户 0、无对应 plan/conversation；保留既有用户数据 users=5、works=2）。生产完整手动/AI 删除与点击选项已在本地真实浏览器验证（生产未写入真实评论/点赞）。

## 最新交付检查点（2026-12-20，AI 直接操作网页写操作）

- **AI 写操作扩展（19 个动作）**：Java `SiteCommandService` 新增 `works.publish/unpublish/delete/restore_version`、`community.comment/set_like`、`account.open_settings/set_notification`；`requiresAuth`/`requiresConfirmation` 纳入 capabilities；createPlan 阶段校验登录/owner/公开作品/版本归属/父评论；`account.set_notification` 参数为 `notificationType` + `enabled`。`AgentToolServlet` 新增只读端点 `/my-works`、`/community-works`、`/work-comments`（活跃 run + HMAC；游客 my-works 403 AUTH_REQUIRED；不返回 design_json/私有数据）。
- **Node/Pi**：新增 `list_my_works`、`search_community_works`、`list_work_comments` 工具；`submit_site_plan` 支持 8 个新动作参数、空 description/parentId 归一化、trace 摘要（不泄露正文）；提示词改为“先读取对象→澄清→明确要求才写→确认后执行”，手动项（注销/改密/退出/删评论/管理员）不提交计划；保留创作/导航/预算/轮次/`AGENT_NO_ANSWER` 行为。
- **页面与运行时**：`editor-page.js` 注册作品发布/撤回/删除/恢复 handler 并刷新作品列表，作品卡加 `data-work-id/title`；`community.js` 注册评论/回复/点赞 handler，刷新评论与计数；`account.js` 注册打开设置和提醒开关 handler；所有 handler 复用现有 API、不再弹原生 confirm。`site-commands.js` 扩展确认策略：发布/撤回/删除/恢复/评论确认；点赞/打开设置/提醒开关不确认；`works.delete` 显示红色警告 +“我已知晓：删除后无法恢复”复选框，未勾选确认按钮禁用；评论正文/简介/作品标题全部 textContent 安全展示；标题从页面 `data-*` 解析，回退“作品 #ID”。
- **真实 DeepSeek + 真实浏览器验证（本地，临时账号 id=12 + 临时作品 id=5，已清理）**：9 个命令全部通过——发布（list_my_works→plan→确认→DB PUBLIC/已发布）、点赞（search_community_works→自动 like→work_like=1）、评论（确认层展示正文→评论+计数）、恢复版本（V1（版本 #7）→revision/version=3）、撤回（PRIVATE）、删除（未勾选禁用→勾选确认→作品/评论/点赞清空）、打开提醒设置、开启/关闭展厅新作品提醒（DB/UI 一致）。证据 `.runtime/site-write-e2e/REPORT.md`、`.runtime/site-e2e/evidence/write-real-*.json`。
- **测试**：`bootstrap` 通过；`editor-contract` 3/3；`http_smoke` 通过；受控运行时 16/16（测试脚本 triggerPlan 需改用 `site-commands.js?v=20261219c`，旧版硬编码 `a` 会因模块单实例分裂误报“页面动作暂不可用”，已修正）；运行时 mock 38/38；后端隔离测试 208 PASS；Node 工具 82 + 假 provider 33 PASS；页面 handler 浏览器 mock 20/20；`run-regression.mjs` 36/37（唯一失败为脚本自带旧 20 文件 git 范围断言）；`check_project.py` 仅剩 Java/JSP 占比 **46.70% < 50%** 失败。50 枚素材、5 组隔离图保持。
- **版本**：`site-commands.js/css`、`site.js`、works/community/account 及所有引用 `site-commands` 的 AI/页面模块统一 bump 为 `20261219c`（`notifications.js`、`embroidery.css` 保持 `20261219b`）；import specifier 全量一致。
- **本地清理**：临时账号/作品/版本/评论/点赞/会话/消息/提醒偏好/计划/游客试用/Chrome 均清理；本地回到 app_user=1、design_work=1、评论/点赞=0、plans=0、prefs=0。源码 4 个 Java 文件 + Node + 前端已改并提交 `2aa454f`。
- **生产发布（2026-12-20 00:15–00:18 CST，无新数据库迁移）**：发布前备份生产库、旧 WAR 与旧 `server.mjs` 到 `/opt/qingxiu/backups/*-before-ai-write-*`；构建并上传 `qingxiu-20261220-ai-write.war` 与 `server.mjs`，安装到 `/opt/tomcat/webapps/ROOT.war` 与 `/opt/qingxiu/ai-service/src/server.mjs`，重启 `qingxiu-ai` 与 `qingxiu`，执行 `qingxiu-sync-assets`。线上 `/works` 200、`site.js?v=20261219c`、`site-commands.js` 含 `works.delete`/不可恢复文案、`editor-page.js` 含 `works.publish`；`/api/catalog` 50、`/api/workbench` 50、`GET /api/agent/plans/x/claim` 405。真实生产 AI 冒烟：临时账号+临时作品 id=21 注册→`list_my_works`+`submit_site_plan` 生成 `works.publish{workId:"21",description:...}`→claim 200→result CANCELLED 200（未实际发布）→删除作品/注销账号 200；测试计划/临时账号/作品已清理（生产 users=5、works=2、qa 用户 0、既有用户计划/通知偏好保留）。生产未直接执行删除/恢复等真实写操作（本地真实浏览器已完成）；如后续需要在生产做完整写路径验收，使用临时账号单独安排。
## 最新交付检查点（2026-12-19，站点级 AI 命令路由 v1、消息通知偏好、响应式修复）

- **站点级 AI 命令路由 v1 已完成并发布生产**：`database/018_site_command_plan.sql`、`SiteCommandService`、`SiteCommandPlanServlet`、`AgentServlet/AgentToolServlet` 内部权威能力/计划接口、`site-commands.js` 统一运行时；Node 工具更新为 `get_site_capabilities` / `submit_site_plan`（移除 `navigate_page`），`propose_design_edit` 进入 trace 并受 8 次工具预算约束，session turn 上限 8。v1 支持 10 个路由、11 个动作；计划 Java 校验/持久化、TTL 600s、claim 原子单次、result 回执、Session/owner 绑定、确认弹层、跨页 pending 与路径感知导航；全站悬浮框、`/assistant`、工坊面板统一入口。真实 DeepSeek 自由创作（跨页工坊取消/确认、工坊面板）在提示词/轮次/安全区/空 query 补丁后复测通过；导航/筛选/洞察/工坊动作此前已通过（结果见 `.runtime/site-e2e/`）。**已知限制**：v1 无作品/账户/管理员动作；真实模型密集调用时偶发空回复 `AGENT_NO_ANSWER`（模型服务波动）；`studio-panel` 自由创作偶发需重试，已通过默认单枚居中与安全区建议值缓解。
- **站内通知与偏好**：`database/019_notification_preferences.sql` 扩 `notification.type` 加 `NEW_WORK`，建 `notification_preference`；`NotificationService` 写前过滤偏好并实现新作品发布广播，`WorkService.publish` 仅在真实非 PUBLIC→PUBLIC 转换时发通知（行锁、提交后、失败隔离），`NotificationServlet` 新增 `GET/POST /api/notifications/preferences`；`account.jsp/account.js` 接入四开关，`notifications.js` 增加 NEW_WORK 文案/图标/链接、40s 可见页轮询和 visibilitychange 刷新。隔离测试库 HTTP 132 项、真实 Chrome 55 项通过；本地共享 8080 已 smoke 验证偏好读写；**生产 019 已执行**。站内通知不含桌面/系统级 Web Push。
- **响应式与排版**：`embroidery.css` 修复首页 hero 宽屏白边（base max-width:1600 被覆盖）、图鉴首卡网格冲突/搜索按钮竖排、768–900 Header 挤压、CJK 标题孤字、导览轨孤字、账户日历 768 溢出、详情图注 320 孤字；9 页 × 9 宽真实 Chrome 扫描 81 组 0 横向溢出、0 未裁剪越界；证据 `.runtime/responsive/`。未改 Java/JS；未验证真实手机/Safari/Firefox 与 AI 弹层在极宽/极窄下的视觉。
- **版本与文档**：本轮改动资源统一 bump 到 `20261219b`（`site.js`、`editor-page.js`、`layout.jsp` 等），`site-commands.js` / 新 CSS 用 `20261219a`；更新 §8.3、§14、§15、docs/api、docs/database、docs/architecture、docs/design、README、tests/http_smoke.py 两处陈旧页面断言。本地 `config/local.properties` 增加 `CHAT_ENCRYPTION_KEY` 并设置 `AI_PORT=8877`/`PI_SERVICE_URL=http://127.0.0.1:8877`（该机 8787 被 Windows 保留端口范围排除）；`start.ps1` 支持 `AI_PORT`（默认 8787）。
- **本地验证**：`python -S scripts/bootstrap.py` 通过；`tests/editor-contract.test.mjs` 3/3；`tests/http_smoke.py` 通过；`node --check` 全部改动 JS/Node 通过；受控运行时 16/16；回归脚本 35/37（仅 `run-regression.mjs` 自带的“仅 20 个 AI 文件/不改 tests”范围断言因本轮通知/响应式/测试修复而失败，非页面/素材回归）；`python -S scripts/check_project.py` 仅剩既有 Java/JSP 占比 **46.75% < 50%** 失败，不能写成通过。50 枚素材与 5 组隔离图回归保持；本地临时测试账号、计划、会话、Chrome 已清理，库回到 app_user=1、plans=0、conversations=0。
- **生产发布（2026-12-19 16:56–16:58 CST）**：已先备份生产库到 `/opt/qingxiu/backups/qingxiu_dna-before-018-019-20261219-165604.sql.gz`、旧 WAR 与 `server.mjs`；执行 018/019 迁移；上传新 WAR 到 `/opt/tomcat/webapps/ROOT.war`，上传 `server.mjs` 到 `/opt/qingxiu/ai-service/src/server.mjs`；重启 `qingxiu-ai` 与 `qingxiu`，执行 `qingxiu-sync-assets`。健康：`https://qxzz.kayro.cn/` 200、`/api/health` 200 + `storage=MYSQL` + `agentEnabled=true`；`/catalog`、`/catalog?type=assets`、`/patterns/minhe-pillow-flower`、`/studio`、`/assistant`、`/insights`、`/community`、`/account` 全部 200；`site.js?v=20261219b` 含 `initSiteCommands` 与新版本导入；`/api/catalog`=50、`/api/workbench`=50、`/catalog?type=assets` 50 张 quick-view 卡片且 5 组隔离图 0 命中；`/account` 含“消息提醒”；`/api/agent/plans/not-a-plan/claim` GET 405（新 Servlet 已加载）、未登录 `/api/notifications/preferences` 401。真实生产 AI 冒烟：临时 USER 账号注册→`/api/notifications/preferences` GET/POST 成功→`/api/agent/runs` 生成 `catalog{q=蝴蝶}` 计划→claim 200→result(CANCELLED) 200→注销账号 200；首次游客会话也生成了 `/catalog?type=assets&q=蝴蝶` 计划（随后清理）。测试计划/游客试用行/临时账号已清理，生产回到 users=5、plans=0、qa_users=0、preferences=0、patterns=50。临时上传的 `/tmp` 文件、本地 `.runtime/prod-*.mjs`、QA Chrome 与 SSH 临时密钥已清理。
- **限制**：真实 DeepSeek 短时密集请求可能返回空结果导致 `AGENT_NO_ANSWER`；生产冒烟仅通过 API 验证一次真实计划生成/claim/result，未在生产执行真人工厂弹窗确认流程（本地真实浏览器已验证）；站内通知不含系统级 Web Push；`check_project.py` 仍因 Java/JSP 占比 46.75% < 50% 失败。
## 最新交付检查点（2026-12-15，UI 修复、图床回填与工作台 AI 化）

- 共创展厅加载：素材清单不再阻塞事件绑定；卡片比例在素材加载前按 `design.canvas` 写入，预览图并行合成；加载占位改为暖纸底 + 三道绣线呼吸 + “正在显影作品…”胶囊，评论区预览随预览完成补上；失败文案明确。真实浏览器 1440 / 390 视口截图与控制台检查通过。
- 评论与通知：`CommunityService` 顶层评论的 `parent_author` 改为 NULL，API 与界面不再显示“回复 @游客”。评论通知 href 改为 `/community?work=<workId>#comment-<commentId>`；页面加载后自动打开对应作品评论区，高亮并滚动到目标评论；`CommunityService.pageForWork` 负责定位评论所在作品分页。验证：创建临时作品 19 与游客评论 11，通知 href 正确；点击后评论区打开、目标评论高亮、无“@游客”；临时作品、评论、通知和账号已删除。
- AI 工作台：`/assistant` 改为页面内直接聊天（`assistant.js` / `assistant.jsp`），保留时间分组历史、新对话、SSE 回答、纹样链接与失败提示；`layout.jsp` 在该页不包含 `ai-widget`，`site.js` 仅在有悬浮组件时挂载，页面和移动端均无右下角悬浮球。
- AI 工作台传图：直聊输入区新增图片选择、拖放和粘贴；与悬浮框共用 `assets/js/chat-image.js`，浏览器把图片压缩到最长边 800px 并生成 64 位图样哈希，再调用 `/api/recognize` 比对图鉴。文件名与识别结果作为文本线索随问题发送，原图不上传；发送后附件条清除。Node 系统提示补充“图样识别只是文本线索、不得声称看过原图”。真实浏览器验证：临时账号上传 `minhe-apron-peony-medallion.png`，识别为“围腰牡丹团花（minhe-apron-peony-medallion）”，提问携带 `[上传图片：…；浏览器图样识别：…]`，AI 返回该纹样的资料依据并自动生成标题“围腰牡丹团花识别与资料依据”；同一图片在悬浮框中也能挂载识别；390px 直聊附件布局 `docWidth=390`，无横向溢出；控制台无错误；临时账号已删除。截图 `.runtime/screenshots/assistant-image-attached.png`、`.runtime/screenshots/assistant-image-mobile.png`。首次上传运行曾出现一次 `AGENT_NO_ANSWER`，同上下文 API 与 UI 重试均成功，间歇失败仍按 P0-01 跟进。
- AI 会话标题：Node AI 服务的 `/v1/title` 调用 DeepSeek，根据前 8 条消息生成并清洗标题；Java `AiConversationService.maybeAutoTitle` 在首次助手回答后异步触发，只替换默认标题，失败冷却 30 秒重试；列表/详情读取默认标题时也会触发。`/assistant` 侧栏和当前标题自动刷新。验证：临时账号直聊“牡丹纹样常见有哪些寓意？”和“盘绣常用哪些针法？”得到真实回答，AI 标题分别生成并在约 2 秒内刷新；无 `#ai-widget`；控制台无错误；临时账号、会话、作品与通知已清理。
- 隐私说明同步：`privacy.jsp` 的 AI 对话数据说明加入会话标题，并说明标题由 AI 根据对话内容生成、生成标题时会把最初几轮对话发送给模型服务商；另说明上传图片只在浏览器压缩/识别，原图不上传，识别结果与文件名可能随问题发送。
- 其它近期 UI 修复：360px 页头恢复“● 1 人”在线人数；全站登录/注册直接弹窗；密码框单层边框；登录错误红色提示；注册成功提示实测显示“注册成功，欢迎加入青绣知作！”；站长用户列表显示真实头像或昵称首字，真实头像加载成功。临时管理员账号已删除，生产库回到 4 个真实用户、3 件作品、4 条评论、1 条通知（清理后实查）。
- 移动菜单：修复页面滚动后打开菜单时 Header 被 `body.nav-open{overflow:hidden}` 带出视口的问题；菜单打开时 Header 改为固定顶部且保持可见，抽屉从 Header 下方开始。移除“我的作品”上方与统一菜单分隔线重叠的额外虚线，分组保留空隙。真实浏览器 390px 视口测试：滚动到 900px 后打开菜单，Header `rectTop=0`、导航 `navTop=64`，菜单内滚动不打断 Header；截图 `.runtime/screenshots/mobile-menu-scrolled.png`。
- 移动通知铃铛：已从菜单抽屉移到登录用户 Header 顶栏，采用 44px 热区内的金色细圆环小圆球，未读徽标绝对定位不挤压布局；菜单抽屉中不再有铃铛。360 / 375 / 390 / 340 / 320 视口实测无横向溢出，长昵称按空间截断、≤350px 隐藏昵称保留头像；点击铃铛可打开通知弹窗（临时账号验证，无控制台错误）。截图 `.runtime/screenshots/header-bell-390.png`、`.runtime/screenshots/header-bell-menu.png`。
- 图床回填：本地图床开启后，补传 13 张尚未映射的待审派生图（4 张主展示 v1、1 张隔离长枝 v1、4 组返工 v1/v2），`derivatives/archive` 中 2 张被拒版本按策略跳过。`imagebed-map.json` 从 241 增至 254 条、派生图映射从 46 增至 59，随后清理旧图映射后为 245 条（见下方工作台 AI-only）；`.runtime/imagebed/upload-all.mjs` 现在只处理图片、跳过 `archive/`、按 SHA 判断新增/替换，并同步写入本地镜像、应用映射、Nginx subfilter 与 redirect 配置。已更新线上 `/etc/nginx/snippets/qingxiu-imagebed-subfilter.conf`、Tomcat/静态 `imagebed-map.json`，`nginx -t` 通过并 reload。修复站点审阅页图片路径为相对 `assets/...`（Nginx `sub_filter` `/assets/...` 匹配不到）的问题：`scripts/build_embroidery_collection.py` 的站点输出改为根绝对 `/assets/...`，本地 file:// 的 `output/embroidery-review/index.html` 仍保留相对路径；已重建并发布。验证：线上 `/embroidery-review.html` 的 100 个 `<img>`、78 个唯一图床 URL 全部 200 `image/webp`，页面图片全部来自 `assets.kayro.cn`，本地图片路径 0；新增 13 张公开读取均 200。`check_project.py` 仍报 46.02%。图床 `<img>` 展示正常；浏览器 fetch 图床图片到画布时出现无 ACAO 失败，工坊画布已改为同源读取（见工作台 AI-only）。
- 工作台 AI-only：`/studio` 图案素材改为 `CatalogService.workbenchAssets`，最初只列出有已批准 `displayVariant` 的当前 AI 提取重绘（16 枚）；缩略图改用 displayVariant，面板标题和条目注明“AI 提取重绘”，`pattern.jsp` / `about.jsp` 移除“工坊使用照片提取素材/不进入工坊抠图”旧口径，`media-manifest.json` 的 16 条 reviewNote 已同步。`raster-assets.js` 新增严格 displayVariant 校验和 `isStudioAsset`，编辑页、AI 提案、草稿过滤、3D 预览、PNG 导出及作品/展厅预览只接受当前 AI 提取重绘；画布像素从同源 `/assets/images/derivatives/...` 读取（浏览器 fetch 图床未拿到 ACAO），展示缩略图仍走图床。验证：生产 `/studio` 的 16 个缩略图全部是 `assets.kayro.cn` 的当前派生图且加载成功；真实浏览器点击素材后画布显示所选花纹、Toast 成功、无控制台/网络错误；截图 `.runtime/screenshots/studio-ai-only.png`。旧图清理：删除 3 张旧 AI 展示复绘 `assets/images/redraws/*`、3 条 imagebed 映射和会复刻旧图的 `scripts/curate_display.py`；同名源文件仍在 `data/processed/redraws` 留作内部档案。连同此前 6 条旧演示图映射，`imagebed-map` 现为 **245** 条（派生图 59 条），Nginx subfilter 247 行；线上旧路径已不存在。
- 创作素材统一为 50 枚（2026-12-18）：用户确认审阅页 34 组当前重绘可用，并纠正“公开图鉴正式素材/工作台专用”分层；34 组全部进入创作素材目录。`media-manifest.json` 中 34 条提升为可编辑/可展示（`APPROVED_FOR_DISPLAY`、`sampleType=AI_EXTRACTION_REDRAW`，保留来源图版、许可和署名），`patterns.json` 增补到 50 条；页面详情明确标注“AI 提取重绘”，不再出现“原图局部”的错称。新增 `database/017_all_creation_assets.sql` 幂等补齐 50 枚 `pattern`/`pattern_dna` 记录；本地已执行，`/api/catalog` 返回 50，`/api/workbench` 50，`/catalog?type=assets` 显示 50 条（34 张标“AI 提取重绘”），`/studio` 50；`/patterns/minhe-pincushion-plum-spray` 200 且显示来源图版、AI 标识和“添加到共创工坊”。`editor-contract.test.mjs` 3/3 通过。生产已执行 017：`pattern` APPROVED 50、`pattern_dna` 50；生产 `/catalog?type=assets` 50 条/50 张卡片/34 张“AI 提取重绘”，`/api/catalog` 50（MYSQL）、`/api/workbench` 50，`/patterns/minhe-pincushion-plum-spray` 200 且来源图版对照和“添加到共创工坊”可用。Git 本次目录统一提交为 `c25338b`。Git：已初始化 `main` 分支并完成基线提交 `c9555af`，`.runtime/`、`.tools/`、`target/`、`node_modules/`、`config/local.properties`、SSH/图床密钥等未入库。
- 检查与发布：`python -S scripts/bootstrap.py` 通过；`python -S scripts/check_project.py` 当前报 Java/JSP 含 CSS 占比 **46.02%**，仍低于 50%，不能写成通过；Node `--check` 通过；`tests/editor-contract.test.mjs` 3/3 通过；`tests/work-store.test.mjs` 有 2 个用例因测试未建立登录会话报 `AUTH_REQUIRED`，未计为通过（本轮未改动 work-store）；线上 WAR、Nginx 图床片段与 `qingxiu-ai` 已更新，本地预览已重启，首页 200；新增 `database/017_all_creation_assets.sql` 并已在本地/生产执行，生产 `pattern`/`pattern_dna` 均补到 50。
- 当前限制：直聊与悬浮框的图片流程都只做浏览器压缩和图样识别，原图不进入视觉模型；会话标题仅在默认标题时、首个助手回答后生成一次；AI 会话旧消息不回写标题/摘要；站长头像图片依赖头像接口在线；AI 运行偶发 `AGENT_NO_ANSWER` 的间歇失败仍待排查；工坊画布为避免图床 CORS 使用同源当前派生图副本，展示缩略图走图床。
- AI 与网站整合架构（2026-12-18 设计）已于 2026-12-19 实现 v1；实际契约、范围与限制以 [docs/ai-architecture.md](docs/ai-architecture.md) §15 和顶部检查点为准。

## 续接起点

- 当前活动工作以顶部“最新交付检查点（2026-12-21 第十二增量）”与“下一步计划（2026-12-21，纯算法升级；不做 CNN、不训练视觉模型）”为准；素材生成队列保持暂停，下面的图片提取记录是历史。下一次继续时先检查用户是否有新的 UI/业务验收要求，不要自动恢复生图；算法升级从 P1（OrbLite 仿射 RANSAC）开始。
- 刺绣图案对照已接入站点。`scripts/build_embroidery_collection.py` 同时生成本地审阅页（`output/`，已忽略）与站点服务端页面 `src/main/webapp/WEB-INF/views/pages/embroidery-review.jsp`（路由 `/embroidery-review`），纹样图鉴可直接打开。网页有50组原始图版与待审提取图，每组保留出处和使用条件。5枚有明显残色的图保留在审阅记录中。桌面和手机尺寸已验证图鉴入口、搜索和底色切换。已在本地 Tomcat 验证，线上发布仍待安排。当前项目范围检查报告 Java/JSP 含 CSS 行数占比 47.08%，低于 50%。

**最新续接检查点（2026-12-15）**：用户已恢复任务，并再次明确主要工作是处理/提取图片，网页只同步结果，不继续扩展页面工程。

- 本轮逐张查看12张完整图版，新增5张PNG及同名来源JSON：`minhe-duoke-vase-attendants`（图55）、`minhe-shoe-purple-flower-spray`（图18）、`minhe-chin-rest-pink-flower`（图57）、`minhe-bound-shoe-pale-flower`（图15）、`minhe-fan-holder-floral-branch`（图48）。**55枚图案有v1文件，另存4张返工版本；主展示50组，5枚明显缺陷隔离，审核通过0**。第四枚绿线纹直接编辑仍有大片残色；扇套新图也有红黄残底，均未进入主展示。其余新图仍可能有细小杂边、结构和配色偏差，不能当最终合格图。
- 图11花瓣被顶边裁断、图12蝶翼裁断且被针具遮挡，本轮未补造；新检查事实见 `data/curation/embroidery-inspection-2026-12-15.json`。扇套刺绣证据已定向读正文227页和图注228页，不是全文通读。输出及完整提示词在 `embroidery-expansion-jobs.json`、PNG同名JSON和 `redraw-report.json`；展示HTML已同步。原件、catalog/MySQL/图床未更改。
- 新增5张已做只读PNG/alpha检查：均为真实RGBA、1254×1254，5/5因极淡残点或杂边未通过四边至少10%完全透明留白；详细结果已写入各图JSON及 `data/curation/embroidery-followup-alpha-audit.json`。这不是主体已清理合格，更不是2048分辨率。未通过项继续待修。当前展示HTML的210个本地链接/图像引用均存在。
- **下一步仍以图片为主**：先处理已有边缘残色和结构保真；需要新来源时挑完整、有针脚依据的母题，不重复无效绿线生成，不按条数凑数。透明修图只用内置生图，未用代码画图或改像素。
- 恢复检查：启动脚本Java编译通过、localhost:8080可启动；`check_project.py`当前已有Java/JSP含CSS占比49.53%失败，与本轮图像文件无关，未为比例改代码。展示页在1440×1000、390×844浏览器验证搜索、底色和问题记录展开；后续新图只做文件/来源校验，不能据此称图像质量验收。以下暂停记录及16/39张等为历史。

**历史暂停检查点（2026-12-11，已于12月15日恢复）**：停止发起生图请求，恢复须等用户明确继续。当前已保存 **50 枚图案的 v1 PNG + 同名来源 JSON**，本地审阅 HTML `output/embroidery-review/index.html`（已忽略）为 **46 组原图/提取图对照，另4枚明显绿色残留隔离，审核通过0**。原来11项已实际重看完整图版并重新提取，`SOURCE_INCOMPLETE=0`；旧局部ROI判断已纠正，以 `data/curation/embroidery-source-reassessment-jobs.json` 及 collection 审计为准，不能再报告11张未生成。暂停前已为 `minhe-sole-green-backstitch-flower`、`minhe-heel-pekinese-scroll`、`minhe-heel-gourd-pair` 各生成并另存一张 `__gpt-v2.png` 和JSON，仍有明显绿色残留，均未替换主展示；因此是50枚图案，另3张返工版本，不能报53枚图案。记录和完整提示词见 `data/curation/embroidery-retry-review.json`。第4枚 `minhe-heel-green-gourd-scroll` 尚未发起本轮返工。**下一步**：先判断如何解决绿色线绣透明残留，避免重复无效生成；其后复核结构/颜色/留白，再更新该展示HTML并实际浏览器检查。原图/来源保留，现有站点原件窗口及图版档案可看原件；本批生成图未写入catalog/MySQL/图床，站点活动16与此待审工作集50是不同统计。以下早期16/39张和11待重裁记录属于历史，不能用于当前数量回答。

**工作名称**：青绣知作。Java/JSP/Tomcat 为业务主体，MySQL 为资料与作品库，Pi/DeepSeek 为可替换 AI 适配层。视觉方向是“可操作的数字博物馆”：靛青展墙、亚麻布面、绣线金、朱砂批注、真实绣片优先。

**用户最新约束**

- 当前执行任务是整理相关刺绣图片、透明提取/适当清晰化重绘、记录来源。**已取消数量目标和上限**：不把50条作为达标或停止条件，有合适的继续整理；资料不足、非刺绣或未整理完整的部分可排除/暂缓，不为条数补造，不要求全文通读论文。
- 最新顺序：先整理刺绣图案，再处理创作中心的布料背景纹理。只保留有针线刺绣依据的花纹；无依据的旧演示图已从公共素材移除，真实刺绣中的几何纹继续保留。
- 目标是以真实刺绣实物与工艺为中心的数字博物馆；精选有代表性、有出处、可解释的刺绣，不要求收齐来源中的所有花纹/图片，也不全文通读长篇论文。按入选对象定向阅读相关段落和图注。
- 独立图案必须透明背景、无布底/载体；允许理解结构后适当清晰化，不补造缺失内容，不把生成图当原件。几何形态不等于非刺绣，应以针脚与来源判断。
- 不按系统“减少动态效果”删动画；动效固定启用。
- 不做全站同一套异形卡片/边框公式；每页按内容构图。
- 不写“隐私与安全 / 作品可见范围 / 本机 / 口径 / 上传模型”这类技术化界面文案。
- 目前不引入 React/Vue/Tailwind/shadcn；不引入 Lenis（用户已要求去掉阻尼）；不引入 Wired/Doodle/PaperCSS 这类会覆盖现有刺绣主题的手绘组件库。
- AI 协作不能只是聊天：必须能调用受控工具生成可预览提案，确认后才改画布，可撤销。

## 设计规范入口（2026-12-15）

- [docs/design.md](docs/design.md) 已重写为唯一视觉/交互设计规范，覆盖品牌 Logo、色彩与字体、Header 多端、页面系统、工坊、AI 审查、动效、响应式、内容真实性和验收。
- [docs/style-system.md](docs/style-system.md) 已收为 token 速查与验收附录，不再维护与主规范冲突的旧值。
- [README.md](README.md) 已重写为当前入口说明（启动、配置、AI、测试边界）；[docs/README.md](docs/README.md) 为文档索引与维护规则；[docs/deployment.md](docs/deployment.md) 记录发布与回滚。
- 文档规范同步：API 文档已更新为 BCrypt cost 12（旧 PBKDF2 机会式升级）、动态活动素材口径、`/api/presence` 与 Agent 会话/页面上下文/导航 Action；架构补充全站 AI、在线人数与线上部署；交接文档把旧 `#/studio` 改为 `/studio`；历史提示词/识别算法/数据架构文档标注旧样本数量口径。
- 文档检查：Markdown 本地链接扫描 21 个文件，缺失 0；`python -S scripts/bootstrap.py` 通过；`check_project.py` 仍只报 Java/JSP 占比 47.25% 低于 50%。

## 账户修复与截图工具（2026-12-15）
- **账户登录故障根因已定位**：游客进入 `/account` 时，`account.js` 的 `applyProfile(null)` 访问仅登录态存在的 `header-avatar-fallback`，抛 `TypeError`，登录/注册表单的 submit 监听没有绑定；因此手机和桌面提交均未发出请求，数据库也没有新账号（不是手机端或数据库故障）。
- 修复：账户页对页头头像节点做空值保护；登录/注册成功后写入一次性提示并刷新页面，由服务端统一渲染登录态页头、CSRF 与账户面板。2026-12-15 真实浏览器复测：390px 游客页无 page error；注册成功进入登录态；退出后重新登录成功；临时账号已全部清除，数据库仅保留原有管理员账号。
- 全站登录入口已改为直接弹出账户窗口：非账户页通过全局 `fragments/auth-dialog.jsp` + `auth-dialog.js` 复用同一套表单样式和认证 API，账户页复用已有弹窗；点页头或移动菜单“登录 / 注册”即可直接输入，不再需要第二次点击。JS 未加载时仍回退到 `/account`。2026-12-15 验证：390px 首页、桌面首页、390px 账户页均可直接打开弹窗；在全局弹窗中实际登录临时账号成功并刷新为登录态，测试账号已删除。
- 登录/注册错误提示改为明显错误态：14px 朱砂红文字、浅红底、左侧 3px 红线、600 字重；加载中保持中性色。账户页和全站弹窗共用 `#account-result.is-error`，实测错误登录返回“用户名或密码不正确。”且样式命中。
- 自建截图工具：[scripts/screenshot.mjs](scripts/screenshot.mjs) + [scripts/screenshot-presets.json](scripts/screenshot-presets.json)。只依赖 Node 内置模块和本机 Chrome CDP，支持单页/批量、桌面/移动视口、全页、等待选择器、点击、隐藏元素和会话状态清理；已成功批量生成 9 张页面截图，不再依赖此前反复中断的外部截图通道。用法见 README 的“截图工具”一节。
- 截图工具自测：单页与 `--preset pages`（9 张）均通过；在没有现成 CDP 的 9233 端口测试了自动启动无头 Chrome 并截图成功。受限沙箱内不能启动 Chrome，普通本地终端可用；批量预设按视口自动清理 sessionStorage，避免上一张图的悬浮框展开状态串图。
- 作品删除：`DELETE /api/works/{id}` 仅当前所有者可调用；`WorkService.delete` 在一个事务内校验归属，删除通知、评论、点赞、全部版本（先删引用旧版本的 RESTORE 记录）和作品；发表过的作品删除后也从共创展厅消失。我的作品页加入“删除作品”按钮和二次确认；`work-store.js` 增加本地 UUID 作品删除。2026-12-15 API 验证：创建→发表→删除 200→详情 404→列表为空；浏览器验证：登录→我的作品→点击删除→确认框接受→列表 0 件；测试账号已清理。
- 当前活动素材、审核与比例门禁状态仍以本文其他任务记录为准。

## 全局悬浮 AI / 在线人数 / AI 灵感档案馆（2026-12-15）

- 全站悬浮框：`fragments/ai-widget.jsp`、`assets/js/ai-widget.js`、`assets/css/ai-widget.css`。桌面默认 52px 印章球 + 路径情境气泡（5s 渐隐、悬停恢复、可关闭）；移动默认 54px 单行胶囊，输入聚焦/展开锁定，向下滚动超 30px 自动隐藏，停 1.2s 或上滑恢复；首页移动端已预留底部空间避免遮挡 CTA 与三章导览。
- 对话框材质：半透明深青磨砂 + 暖金细边 + 绣纹角标；会话与最小化状态在 `sessionStorage`（`qingxiu:ai-widget-v2`）保留，跨页续接；SSE 正文流式显示，`navigate_page` action 只允许站内白名单。
- 对话框输入条已统一为分段控件：传图、输入框、发送同高 44px，同 1px 暖金边框和无独立粗边，聚焦只显示整体暖金环；清除了全局 `textarea:focus` 插入的白色内阴影。展开态头部新增“收起会话记录”按钮，只隐藏消息区并保留紧凑输入条/移动胶囊；最小化仍收起为印章球。
- 图片：点击/拖拽/粘贴，浏览器 Canvas 最长边 800px、WebP 0.82 压缩及缩略图/删除；当前只做浏览器图样识别并进入文本上下文，没有多模态视觉通道依赖。
- `/assistant`：2026-12-15 晚已升级为页面内直聊工作台（详见上方最新检查点）；历史按今天/昨天/更早分组；新会话初始标题按来源页写入，随后由 AI 生成标题替换。旧版仅回放/摘要的 AI 灵感档案馆界面已替换。
- 在线人数：`PresenceService` + `PresenceFilter` + `/api/presence`，仅统计正常浏览器 UA 的页面 Session；心跳不创建/统计新会话，排除 Headless/curl/Node/API 探测；45 秒心跳、hidden 暂停、2 分钟窗口、5000 条上限。
- 2026-12-15 验证：真实浏览器桌面默认球/引导气泡可点击展开并输入；移动端 390px 无障碍树确认初始只含传图/输入/发送，标题头与 Enter 提示隐藏；移动端点击首页“壹·看原件”成功，未被胶囊遮挡；`/api/presence` 正常返回；SSE 修复后临时账号实测 `text/event-stream` 200；AI 导航跳转 `/studio` 成功；`/patterns/2` 现 302 到 `/patterns/minhe-pillow-flower`。
- 2026-12-15 补充验证：临时账号从 `page=studio` 发起运行后，初始会话标题写入“工坊提案”，之后由 AI 标题覆盖；`/assistant` 未登录状态真实浏览器无控制台错误；线上资源版本与占位符已验证。
- 剩余限制：图片未传入视觉模型，AI 无法“看懂”针脚；滚动隐藏与 5 秒气泡渐隐只做了代码检查和基础动作回归，未用真机逐帧录屏；`check_project.py` 仍报 Java/JSP 占比低于 50%（当前约 46.02%），不能写成通过。新增 `database/017_all_creation_assets.sql` 并已本地/生产执行。默认标题会话会在列表/详情读取时触发 AI 标题更新，失败后保留 30 秒冷却重试。

## 一、当前真实状态（2026-12-10）

> 以下为 2026-12-10 起的历史工作记录，保留当时口径；当前素材数量、口径与完成项以顶部 2026-12-18 检查点为准。

### 1. 页面与工程

- 已实现八类 Servlet/JSP 页面：展厅、图鉴、纹样档案、图版档案、数字共创工坊、我的作品、数据洞察、AI 工作台、个人中心、关于/来源。
- `PageServlet → CatalogService → WEB-INF/views/` 服务端渲染；共享导航、页脚、来源窗口由 JSP 片段承担。
- 活动入口是 `assets/js/site.js`；旧 `app.js` 整页路由只保留在 `docs/archive/`，不能恢复成页面主体。
- 构建：`python -S scripts/bootstrap.py`；检查：`python -S scripts/check_project.py`；本地状态：`./status.ps1`。
- 当前线上：`https://qxzz.kayro.cn/`，Nginx → 独立 Tomcat 10.1 WAR；MySQL 8.4；Node/Pi Agent 独立 systemd 服务。

### 2. 图案与来源（必须按这个口径回答）

- **58/58 张研究图版已索引**：`assets/data/source-plates.json` 58 条，对应 Figure 1–58；文件路径与引用存在性审计为 0 缺失。图版是“看原件”的完整索引，不等于 58 枚可编辑纹样。
- **站点当前 50 枚创作素材（2026-12-18 更新）**：16 枚保留原图局部对照，34 枚由研究图版提取的 AI 提取重绘；50 枚全部用于公开图鉴、MySQL 与工坊。5 组视觉缺陷图继续隔离。
- 27 枚来自 **14 张图版**：9、13、14、16、28（6 枚）、31、32（2 枚）、33、37（6 枚）、38、41、44（2 枚）、47、58（2 枚）。其中 **15 枚矩形取样**（含布底）、**12 枚背景剥离抠图**。
- 其余 44 张图版没有可编辑抽取。不能把它们全部叫“未整理图案”：其中包含工具、人物、礼俗与生活背景。按图版分类是 43 张纹样/器物、7 张礼俗语境、8 张工具与生活背景；即使只看纹样/器物类，也仍有多张未做母题抽取，**所以不能说“所有图案整理好了”**。
- **已知不能硬切的**：图 49 是居室生活场景；图 54 是礼俗长枕语境；图 50 是含多组文字与纹样的横向挂幅，没有在不带入相邻内容的前提下可独立成母题的完整裁切。它们保留图版，不冒充可编辑素材。
- **H02**：展览页面图片的授权/来源映射仍未完成，不能进入可编辑库。
- 6个旧演示资产（`diamond/lotus/peony/rosette/star/vine`）的公共图片、manifest记录和本地图床映射已移除；恢复文件与原记录见 [移除凭据](docs/archive/removed-unverified-demo-assets/removal-receipt.json)。图床远端对象未删除、未发布；真实刺绣原图未动。
- 新 4 枚（图 33 花篮团花、图 47 童帽黄花、图 58 左右枕端折枝）已通过 `database/005_extra_patterns.sql` 同步到 MySQL；此前“页面 27、API/DB 23”的不一致已修正。

### 3. 工坊 AI 协作（未完成，不能宣称可用）

- AI 工作台的**只读**资料 Agent 已真实联调：来源、素材、DNA 三工具 + `submit_answer`，SSE 正文；AI 不直连 MySQL。
- 工坊已加入“AI 协作”面板；`ai-service/src/server.mjs` 新增 `propose_design_edit` 工具（只允许已检索的 `assetId`、`ADD_MOTIF` / `SET_BACKGROUND`），Java `AgentServlet` 接收受控 `design` 上下文，`studio.js` 暴露 `applyProposal` 并有“应用提案（可撤销）”。
- **工坊 AI 主链已跑通**：2026-12-10 同会话 API 返回 `SUCCEEDED`，`result.proposal.actions` 为 `ADD_MOTIF minhe-apron-peony-medallion / x=300 / y=300 / width=360`；浏览器内“应用提案 → 图层 +1 → 撤销 → 图层归零”也通过。此前一次请求曾返回 `AGENT_NO_ANSWER`，说明仍有间歇失败，超时/失败提示还需补测。`toast` 缺失已修复并部署。
- **画布正反两面尚未实现**。当前仍是单面 `canvas + objects`；需要新增正面/背面数据与切换、渲染、保存、导出和旧稿迁移。

### 4. 部署与性能（已落地）

- 服务器 2 核 2G；Nginx 静态直出 + HTTP/2；Tomcat 线程 `maxThreads=50`、`minSpareThreads=10`、`acceptCount=100`；JVM `-Xms512m -Xmx512m -XX:+UseG1GC -Xss512k -XX:MaxMetaspaceSize=192m`。
- HikariCP 连接池：`maximumPoolSize=10`、`minimumIdle=2`；MySQL `innodb_buffer_pool_size=256M`、`max_connections=40`、`performance_schema=OFF`、`innodb_log_buffer_size=8M`；保留 `innodb_flush_log_at_trx_commit=1`，没有为了性能牺牲事务持久性。
- 前端按页加载：GSAP/ScrollTrigger 只在首页，Rough Notation 只在首页/图鉴/关于，PhotoSwipe CSS 只在纹样/图版详情；工坊 CSS 只在工坊/作品；首页预加载主图、preconnect 图床。
- 冷缓存实测（Chrome，禁用缓存）：首页 19 请求/约 96KB；图鉴 14/42KB；工坊 30/205KB；账户 16/42KB；纹样详情 18/480KB；TTFB 约 48–129ms。不是用户宽带或持续并发保证。
- 明确不做：HTML/登录页代理微缓存（会错缓存 CSRF/会话）；Caffeine（当前资料是启动索引，没有重复 SQL 热点）；zram（2 核上压缩开销不划算）；Redis。
- 图床：当前 `imagebed-map.json` 有 245 条映射（含 59 张待审派生图），Nginx `sub_filter` 直连 `assets.kayro.cn`，编辑器经同一映射解析；本地图片文件保留作档案和回滚。页面不提供原图下载链接。

## 用户进行中：GPT 展示复绘与图床回填（2026-12-10）

用户已要求在本项目内逐张调用内置生图工具，随后明确改为“提取出的图案”，不是复画整块布片。提示词基础见 [docs/ai-redraw-prompt.md](docs/ai-redraw-prompt.md)，本次实际记录见 [redraw-report.json](src/main/webapp/assets/data/redraw-report.json)。

- **只处理已有 27 枚、原图裁切完整的主体**；49/50/54 是语境图版，H02 未授权，均不得交给 GPT 补造。
- 本批按用户指示每枚一张：提取独立透明纹样，去掉布底、器物轮廓与摄影背景；可提取完整的核心花头、主体组合或重复单元，但必须记录取舍范围，不能冒充整幅完整复绘。主体确实裁断的记 `SOURCE_INCOMPLETE`，不能补齐。
- 原图与结果仍须 50% 叠看。新增花瓣/叶片/边饰、缺失、触边、相邻纹样、控件、颜色偏移 → 不得通过；本次尚未做叠图审核。
- 结果不是新原件，标记 **AI 辅助展示复绘**；原图、ROI、来源和许可保留；**批准前不进入 catalog、图鉴、工坊或 AI 素材工具**。
- 命名：`assets/images/derivatives/{asset-id}__gpt-v1.png`；同名 JSON 记录实际输入 gallery/cutout 路径及 SHA-256、提示词依据、实际尺寸、生成时间、工具、审核状态与具体提取范围。当批生成时尚未上传图床；2026-12-15 已补传并回填映射（见顶部检查点）。
- **本批已执行**：27 枚均逐张看图；完成 17 次生图返回，保留 16 张当前 PNG + 16 份 JSON，另 1 张整块布片的初版在 `derivatives/archive/` 被替换隔离；其余 11 枚记 `SOURCE_INCOMPLETE`。27 个活动原始 cutout 哈希均仍与 manifest 相符。
- **不能称验收通过**：当前 16 张均为 `PENDING`，输出实际为 1254×1254，未达到所请求的 2048 长边；部分结果有透明背景极淡散点、结构或颜色偏差。工具没有返回模型标识，`model=null` 并说明未披露，不能填猜测模型名。`GENERATED` 只表示真实文件已保存。
- 第 27 枚曾因服务重启返回原始 `aborted`，检查未落盘后重试成功；报告保留该事件，最终 `FAILED=0`。不代表图像质量已通过。
- 图床开启后已更新 `imagebed-map.json` 与 Nginx 映射并验证公开可读；派生图多数仍是 `PENDING`，除既有 16 个 `displayVariant` 已获展示确认并进入工坊外，待审派生图未加入活动 `media-manifest`、catalog 或展示层；浏览器 fetch 图床的 CORS 限制已在工坊画布用同源副本规避。
- 派生图不会自动增加“可编辑纹样 27”数字；只有审核通过的派生记录才进展示层，原件仍是唯一文化证据。

### 本批补充：当前50条来源候选，39张当前生成图

- 收录现由 [刺绣筛选依据](data/curation/embroidery-selection-policy.json) 驱动，`quantityTarget` 与 `maximumCount` 均为空；构建脚本允许不合格候选被排除，不再要求所有输入必须凑入工作集。[筛选审计](data/curation/embroidery-selection-audit.json)逐条登记保留与排除依据。
- 已定向核对H05相关正文：页220–221确认围腰口袋为彩线刺绣，页224确认头饰包含刺绣与珠饰（只选刺绣花头），页225确认钱包表面/内袋的刺绣，页218及234–235支持枕端刺绣语境。当前候选均有刺绣依据，不为降低数字误删真实刺绣；纯贴布图4/10、纸样工序图8、仅有制鞋缝合依据的图24不纳入独立刺绣纹样。原始研究图版仍保留作来源，不等于图案入选。
- 已纠正Bao Sibeihua的身份字段：仅据原文作为枕端持有者/关联者记录，不能仅凭图注所有格认定为制作者。生成图质量审核与刺绣来源核验分别进行。
- 本次筛选核验通过：无数量配额、每条保留记录均有刺绣依据、排除类图版未进入工作集、本地总览所有图片引用存在。全项目 `check_project.py` 本次另报 Java/JSP计入CSS占比49.67%低于50%；本轮仅改资料与筛选脚本，未改Java/JSP/CSS，不通过增加空代码处理该比例，不能将本次全量检查写成通过。
- 在原27条之外已新增23条来源候选：第一组13条来自图5/19/21/22/27/29/34/35/43/45；第二组10条补充不同后跟片卷曲纹、鞋垫红花/蓝紫花簇/鸟形、右侧枕套花蝶、钱包金彩花枝/猫与水仙、图46两端节庆腰带花蝶。逐图查看原件与相关图注，未通读全文。
- **来源扩充累计新增23张当前PNG＋23份同名JSON**，均由内置 `image_gen.imagegen` 逐张生成；脚本只复制、写元数据和校验，不画图或伪造PNG。蓝紫花簇初版带大面积灰背景，已另调用工具去背景并记录两阶段来源链，废版保留在派生图archive中；当前仍待审。
- 汇总为 **50条来源候选 / 39张当前生成PNG / 11条源图不完整暂缓 / 0张审核通过**，覆盖25张来源图版。这不是50张已完成复绘，也不是50件独立实物；正式catalog与MySQL仍为原27条，新增候选未自动入库/上传/发布。
- 站点 `/embroidery-review`（原 `output/embroidery-review/index.html` 本地审阅产物已忽略）可直接打开，按名称/工艺检索、只看生成图、切换白底/深底/棋盘格核查透明边缘；图片是原始文件，不是占位图。
- [工作集清单](data/curation/embroidery-collection.json)、[文件审计](data/curation/embroidery-collection-audit.json)、[首组准确提示词](data/curation/embroidery-expansion-prompts.json)、[第二组及去背景提示词](data/curation/embroidery-additional-prompts.json)已保存。每条有原件图号/书页/路径/哈希/引用/许可，有依据的作者和工艺已填；实物制作年代和无直接依据的具体寓意留空。
- 39张均有真实alpha通道，PNG签名/分块CRC/输出SHA与实际输入SHA已核对；仍全部PENDING。当前输出1254×1254；部分结构/颜色/透明边缘需返工，四组绿线线绣已在总览标明可见杂色/填色残留；尚未做人工叠图或浏览器总览验收。

## 二、优先级任务看板

### P0：未完成前不能宣称“全部做完”

| ID | 任务 | 状态 | 下一步 / 验收 |
| --- | --- | --- | --- |
| P0-01 | AI 工坊工具链端到端 | 主链已通过；间歇失败待测 | 再跑一次正常/一次失败；确认 `toast`、proposal 应用和撤销无控制台错误；补超时文案 |
| P0-02 | 画布正面/背面 | 未开始 | 设计 JSON 迁移；正面/背面对象、底色、切换、保存、PNG/JSON 导出、3D 与旧稿兼容；桌面/手机实测 |
| P0-03 | 刺绣展品精选与资料整理 | 27 枚候选 / 58 张图版索引；尚未完成策展验收 | 按实物、针法、器物、代表性与许可精选；定向读相关图注/段落，逐件配原件、来源和说明；不以收齐图版为目标。透明母题只从完整主体提取；49/50/54 保留适合的语境用途，H02 无授权不硬切 |
| P0-04 | 抠图留白返工 | 未完成 | 15 枚矩形取样 + 12 枚抠图逐张检查，目标 8–10% 留白、无相邻纹样/布边/控件；重传图床并同步映射 |
| P0-05 | 数据一致性守卫 | 已做一次性同步 | 增加脚本/检查：JSON 27 = MySQL 27 = API 27；新增母题必须同时更新 `patterns.json`、`media-manifest.json`、`005+` migration 与图床映射 |
| P0-06 | 文档和任务表去旧口径 | 进行中 | README、设计、API、来源、AI 架构仍有多处“23 枚/11 枚矩形/12 枚”旧数，改为 27/15/12，并注明 58 图版 ≠ 58 纹样 |
| P0-07 | GPT 展示复绘接收与图床回填 | 16 张独立纹样 PNG 待审；11 枚源图不完整 | 查看 `redraw-report.json` 的提取范围和失败项；先解决留白、尺寸和保真问题并逐张叠图审核，通过后才更新派生记录/图床/展示标签；不补造主体 |
| P0-08 | 图鉴“展签”快看弹层 | 代码已写，未部署 | 目录卡“展签”按钮 → 绣片/来源/许可浮层；桌面与手机、Esc/焦点、无控制台错误；未验收前不写“已上线” |
| P0-09 | Java/JSP 比例红线 | 已加自动检查 | `scripts/check_project.py` 要求 Java/JSP vs JS ≥55%、计入 CSS ≥50%；当前 62.17% / 50.36%，低于即失败 |

### P1：下一轮功能与交付

| ID | 任务 | 状态 | 验收 |
| --- | --- | --- | --- |
| P1-01 | 头像上传图床 | 待用户提供服务器可访问 API | 512/64 JPEG 上传、公开 URL/key、失败回退；不上传原图 |
| P1-02 | 评论 | 设计已定，未实施 | 登录用户、一级回复、纯文本 ≤500 字、5 条/分钟、可删自己的；`comment` 表 + 图版/纹样详情 |
| P1-03 | Logo 重设计 | 「一针成页」候选 v7 已校色，未接入网站 | 发布资产 `src/main/webapp/assets/images/brand/qingxiu-logo.png`、`qingxiu-mark.png` 与 favicon 系列已接入（过程稿在本地 `output/`，已忽略）；针孔内弧线与外圈同色融合，书兼作绣成的图案与知识库。`python -S scripts/correct_brand_colors.py` 通过逐像素校验：金色#C7A46D、靛青#182E43、透明通道；证据见 `output/qingxiu-v7-color-check.json`。保留旧版；未声明用户审美验收、16px辨识或网页接入通过 |
| P1-04 | 暗/亮主题 | 未开始 | 首屏前应用、持久化、语义 tokens 覆盖 JSP/AI/弹窗/ECharts；画布底色不随主题 |
| P1-05 | H02 来源与许可映射 | 未完成 | 有明确许可/来源才建可编辑映射；否则只做官方资料索引 |
| P1-06 | 部署包同步 | 旧包过期 | 更新 `qingxiu-deploy-20261210`：WAR、Hikari 三个 jar、`005` migration、当前 CSS/JS、SHA256SUMS、部署说明 |
| P1-07 | 旧图床/素材元数据清理 | 未完成 | 183 栅格映射与本地文件一致；无原图下载入口；旧演示资产不混入 27 枚 |
| P1-08 | 公共作品展厅 | 已完成 | `/community` 服务端渲染；桌面/移动截图通过；公开作品预览、作者、日期、文案、计数均显示 |
| P1-09 | 公开作品下载 | 已完成 | 公开展厅卡片浏览器端生成 PNG 1200px；同时下载署名/来源/许可文本；未发表作品不入页；已点击验证无控制台错误 |
| P1-10 | 作者发表/撤回 | 已完成，UI 待登录复验 | `POST /api/works/{id}/publish` 已验证 owner 作用域和 description；页面按钮/弹窗已接线 |
| P1-11 | 点赞 | 已完成（接口已验证） | `/api/community/works/{id}/like` 实测点赞成功、计数=1；仅公开作品 |
| P1-12 | 评论 | 已完成（接口已验证） | 发表评论 201、读取评论 200；一级纯文本 ≤500 字；不做二级回复 |

### P2：长期与运维

| ID | 任务 | 状态 | 说明 |
| --- | --- | --- | --- |
| P2-01 | 证书续期 | 待办 | `qxzz.kayro.cn` 证书 2027-03-09 到期，提前重签并 `nginx -t` |
| P2-02 | 数据集 manifest/覆盖矩阵 | 部分 | 原图/清洗/审核分层；项目/民族/地域/技法/母题/配色/构图矩阵；未知留空 |
| P2-03 | AI 契约测试 | 未完成 | 假 provider、超时、取消、429/503、跨会话 404；不能只测一次成功 |
| P2-04 | AI 写工具权限/审计 | 未完成 | DesignProposalService 服务端校验、任务表、用户归属、限流；AI 不能直接写 DB/文件 |
| P2-05 | 容量证据 | 部分 | 区分在线人数、并发请求、AI 运行数；本机只读波次不能换算上线保证 |
| P2-06 | 安全收尾 | 待办 | 轮换曾暴露的 DeepSeek key、收敛防火墙、确认弱口令只限本地 |
| P2-07 | 真实设备验收 | 部分 | 触控拖拽、下载、手机长页面仍需真机；截图不能替代 |

## 三、已完成并有证据

- 八类页面、JSP 服务端渲染、共享导航/页脚/来源窗口；`check_project.py` 通过。
- 58 张图版索引；27 枚可编辑纹样；27 条 MySQL pattern + 27 条 DNA；API/页面计数一致。
- 原图像素/哈希/来源/许可字段；15 枚矩形取样、12 枚抠图；四枚新增母题有 ROI 与 `objectGroup`。
- 工坊 JSON v3 对象模型、撤销/重做、辅助排布预览、PNG/JSON 导出、3D、保存/版本；MySQL 作品/版本 owner 隔离与 revision 409 已验证（历史记录）。
- 账户注册/登录/退出、PBKDF2、CSRF、头像压缩缓存。
- AI 只读 Agent 真实问答与 SSE；工坊 AI 主链已通过，间歇失败与超时文案仍待测。
- 视觉：整屏绣品展墙、竖排题跋、拱形主绣片、朱砂手绘批注、个人中心画像墙/亚麻设置区、Rough Notation、PhotoSwipe。
- 性能：HTTP/2、条件加载、预加载/preconnect、JVM/Tomcat/Hikari/MySQL 参数、183 图床直连；冷缓存资源计数已记录。

## 四、下一个可执行步骤

1. **图片整理优先**：先打开 `/embroidery-review`（本地审阅产物 `output/` 已忽略）审阅50条来源候选，现有39张生成图逐张核对所选主体与来源，优先处理已标明的线绣杂色、载体残留和结构偏差；11条暂缓项留待从完整原件重裁，不为凑数补造。全部待审，不直接入库或上传映射。创作中心的刺绣布料背景纹理排在这之后。
2. **P0-01**：补一次失败/超时路径，确认当前部署无控制台错误。
3. **P0-02**：画布正反两面，先改数据模型与迁移，再改编辑器/保存/导出。
4. **P0-03/P0-04/P0-08**：覆盖表、留白返工、展签弹层验收；49/50/54 不硬切。

## 五、接手禁令

- 不把 58 图版说成 58 纹样；不把 27 枚可编辑说成“全部图案已完成”。
- 不把 AI 工坊主链成功当成所有失败路径完成；间歇 `AGENT_NO_ANSWER` 与超时文案仍需测试。
- 不把画布正反两面说成已实现；当前仍是单面。
- 不引入 Lenis、React/Vue、Tailwind/shadcn 或手绘组件库来“救风格”；当前视觉由 JSP + 手写 CSS 承担。
- 不恢复旧 `app.js` 整页客户端路由；不重建用户删除的 `AGENT.md`。
- 不重置数据库、不覆盖用户作品/版本；迁移脚本必须可重复执行。
- 不在日志/文档/浏览器暴露密钥、数据库口令或用户密码。



## 暂缓：邮箱换绑 + 验证码（P2）

- 设置面板暂不露出邮箱换绑；先不阻塞账户基础功能。
- 未实现邮箱换绑路由；`account_verification` 仅保留迁移占位，当前没有邮件发送代码或依赖入口。
- 启用前需要配置 `/etc/qingxiu/app.env`：`SMTP_HOST`、`SMTP_PORT`、`SMTP_USERNAME`、`SMTP_PASSWORD`、`SMTP_FROM=noreply@kayro.cn`、`AUTH_CODE_PEPPER`。
- 当前未发送任何真实邮件，不能宣称验证码已上线。
