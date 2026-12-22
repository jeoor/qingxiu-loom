# 项目状态与待办（公开版）

更新：2026-12-22。这里是项目交付状态、已实现能力、验证证据和剩余边界；不包含服务器地址、密钥、个人路径或内部操作日志。

## 当前状态

- **形态**：Java 17 + Tomcat 10.1 + JSP + 原生 ES Modules + MySQL 8；AI 为独立 Node/Pi 服务（DeepSeek 文本/视觉，可替换）。
- **内容**：50 枚已核验纹样素材（16 枚真实取样 + 34 枚来源图版 AI 提取重绘；全部对应 H05 / AHP 36，CC BY-NC 3.0），每枚保留来源、页码/图号、摄影署名与许可。
- **页面**：数字展厅、纹样图鉴/档案、独立纹样识图页（`/recognize`）、数字共创工坊、共创展厅、AI 工作台、数据洞察、账户与站长后台。
- **核心能力**：
  - 两阶段纹样识别：多描述子召回 Top-8 → ORB-lite（三尺度）/ 2 点 RANSAC 相似变换 → 10 维逻辑回归融合/拒识；
  - 独立识图页 `recognize.jsp` + `recognize.js` + `recognize.css`：桌面附件上传/拖拽；手机全屏相机（实时取景/相册/快门拍照，`×` 关闭，实时流不可用回退系统相机）；结果卡含纹样小记、六维 DNA、来源图版/摄影署名/许可；AI 用自身视觉对照“用户缩略图 + 候选纹样”拼图，先给出“支持/存疑/不支持/无法判断”的算法复核，再写鉴赏；
  - 6 维纹样 DNA 与来源/审核状态分离；
  - 工坊：画布/对象分离、撤销重做、版本快照/恢复、PNG 导出、3D 纸帽预览与 A4 纸样直接打印；
  - 展厅：公开作品、点赞、评论/引用回复、通知偏好；
  - AI：自适应入口（主页胶囊、评论区 AI 回复拟稿）、只读工具 + 受控站点计划、人工确认、图片上传识别 + DeepSeek 视觉对照、历史加密保存；
  - 安全：会话/CSRF、BCrypt、角色与归属校验、容量限制、CSP；未配置数据库时明确 DEMO 模式。

## 验证摘要

- 契约测试：33/33 通过（编辑、作品存储、站点命令、工坊纸模、AI 动作、角色、识别、视觉图片、自适应 AI 入口、独立识图页）。
- CI：JDK 17 编译、JS 语法、33 项契约测试、AI 服务语法、依赖重试/缓存；工作流见 `.github/workflows/ci.yml`。
- 识别评测（100 queries，全部 Top-8 候选，800 候选对 = 97 正 + 703 负）：
  - Top-1 **94%**、Top-3 **96%**、True-in-Top-8 **97%**；
  - EXACT 精确率 **100%**、EXACT 召回 **86%**、负候选误接受 EXACT **0/703**；
  - 负候选 UNKNOWN 61.7% / SIMILAR 38.3%；候选对准确率 98.63%。
  - 说明：同源增强评测，不是独立手机实拍；34/50 gallery 为 AI 重绘。
- P0 算法选型（同评测）：3 点仿射召回 87% 但误接受 0.28%；4 点单应误接受 3.13%；相似/仿射 MSAC 无收益；NCC 原型正负不可分。结论：保留 2 点相似 RANSAC，只把融合器改为全 Top-8 负样本重训（1604 训练对 / 800 测试对），阈值 0.90/0.20。
- 组件消融：去颜色使 Top-8 降至 53%；单尺度 ORB 使 EXACT 召回降至 36%；去互近邻回退 79%；确定性融合 74%；去 pHash 同源测试更高但未重训/未独立复验，暂保留。
- 浏览器/部署：本地与生产已完成主要页面、图片显示、AI 视觉对照、评论区 AI 拟稿、工坊 3D/打印等验证；生产使用仓库内本地资源，不依赖原运营者图床。
- 独立识图页：桌面附件上传、手机 390×844 相机取景/相册/模拟实时流拍照并自动识别、结果卡来源与 AI 视觉复核、关闭返回均已用真实浏览器验证；EXACT/SIMILAR/无匹配/服务错误各有独立视图；AI 复核对照图（80KB 内）与“支持/存疑/不支持/无法判断”解析已用模拟 Agent 响应验证。
- 论文原始照片评测（`RecognitionPaperEval.java`）：16 个真实取样的论文区域裁切 Top-1/Top-3/EXACT 均 16/16，错误 EXACT 0；29 张整图版 Top-1/EXACT 为 7/29、4/29（整页≠单纹样），错误 EXACT 0；30 张未收录论文图版负样本 0 EXACT、26/30 UNKNOWN、4/30 SIMILAR。是真实照片补充证据，但与 gallery 同源，不等于全新独立实拍。
- 检查：`scripts/check_project.py` 的 Java/JSP 含 CSS 占比约 47.48%（低于 50% 内部目标），其余文档/JSON/JS 检查通过；CI 中该项为 advisory。

## 已知边界

- 识别评测是同源增强；无独立手机实拍集、无强透视单应、无 matchedRegion 框。
- 负候选仍有 38.3% 判为 SIMILAR（不误报 EXACT）。
- 50 张 gallery 中 34 张是 AI 提取重绘；EXACT 只表示与 gallery 强几何对应，不认定原件、民族、地域或寓意。
- 来源图版为 H05（Aila Pullinen, 2015, AHP 36）；使用条件为 CC BY-NC 3.0（署名/非商业），不用于商业再分发。
- AI 需配置 `DEEPSEEK_API_KEY` 等环境变量；未配置时知识问答不可用，不影响本地图鉴/工坊基础浏览。
- 部署脚本面向标准 Linux + Tomcat + MySQL + systemd + Nginx 环境；真实生产域名/密钥/SSH 配置不入库。
- 完整部署步骤见 [deploy/README.md](deploy/README.md) 与 [docs/deployment.md](docs/deployment.md)；本地启动见 [README.md](README.md)。

## 待办 / 后续

1. 独立手机实拍评测集（含真实负样本、不同光照/角度/背景；论文真实照片评测已完成，见上，但仍是同源图版）。
2. 去 pHash 的独立复验（若确认可省 DHT/DCT 计算）。
3. 用真实强透视样本评估是否需要仿射/单应。
4. 更低误接受的 SIMILAR 校准或匹配区域可视化。
5. 可选的部署者自有 CDN 说明（仓库默认全部本地资源，不提供任何个人图床地址）。

## 公开仓库清理与部署验证（2026-12-22）

- **移除的无用/过程文件**：`docs/concepts`（含 AI 生成记录）、`docs/archive`（旧版资源与移除凭据）、`docs/benchmarks`、`docs/ai-redraw-prompt.md`、`docs/brand-logo-prompts.md`、未使用的 CNN 权重/训练脚本（`recognition-cnn.json`、`training/`）、个人图床映射（`imagebed-map.json`）、`derivatives/archive` 被拒图、内部审计/重绘/重试 JSON、根目录历史设计书、未使用的 `hoop-preview` 资源、依赖上述过程文件的内部脚本。仓库从 697 个跟踪文件收敛到 **626 个**。
- **隐私/密钥处理**：移除文档、页面、脚本、数据中的个人域名/邮箱/IP/本机路径与原图床地址；页脚与隐私页改为通用文案；`TASKS.md` 改为公开状态摘要（生产操作日志本地留存、不入库）；所有示例配置只留占位符，未发现真实 API key/密码/私钥；`.gitignore` 增补 env/pem/key/.codex 保护。
- **本地资源**：`raster-assets.js` 去掉图床映射与 CDN 分支，始终使用仓库内 `/assets/`；仓库不再含任何外部图片映射；生产已清空 `ASSET_CDN_ORIGIN`、禁用 Nginx imagebed sub_filter、删除静态目录中的 `imagebed-map.json`/`recognition-cnn.json` 并同步本地资源；50 枚素材的 104 个 manifest 资源路径全部 200，浏览器首页请求仅同源 `/assets/`。
- **从 GitHub 导出的全新副本验证**：`git archive HEAD` 得到 626 个文件 → `python -S scripts/bootstrap.py` 重新下载依赖并编译通过 → 29/29 契约测试通过 → `npm ci` + `npm run check` 通过 → `start.ps1` 在空配置下 DEMO 模式启动，`/api/health` 200、首页 200、本地图片/模型 200 → `deploy/deploy.ps1 -BuildOnly` 成功产出 96.7MB 发布包。
- **GitHub / 生产状态**：清理提交 `5638924` 已推送，CI `50939784595` success；生产已部署该版本并同步静态资源；`/api/health` 200，层瓣花卉识别 `EXACT 99`（inliers 160，modelScore 0.986），衍生图 `SIMILAR 20`；临时部署文件已清理。
