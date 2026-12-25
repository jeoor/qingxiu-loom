# 纹样识别评测记录（2026-12-24 局部特征改造）

> 当前对象（2026-12-24）：`PatternRecognitionService`（全局 + 局部双通道召回、五尺度 ORB-lite、单 EXACT 门槛）+ `OrbLite` + 既有 `recognition-model.json`（logistic-fusion-v1，权重未重训）。
> 数据：50 枚当前可编辑/可展示的已核验素材（`media-manifest.json` 的 gallery 图；16 张真实取样 + 34 张 AI 提取重绘，全部对应 H05/AHP 36，CC BY-NC 3.0）。
> 脚本：`RecognitionPartialEval.java`（局部裁剪）、`RecognitionRuntimeEval.java`（完整帧端到端）、`RecognitionPaperEval.java`（论文真实照片）、`RecognitionTrainer.java` / `RecognitionP0.java`（历史训练对比）。所有数据都不是独立手机实拍集。

## 0. 2026-12-24 当前结果

> **2026-12-25 架构审查修复后复跑**（本机 JDK 25，热身后；命令：`RecognitionSmokeTest`、`RecognitionRuntimeEval --assert`、`RecognitionPartialEval --assert`、`RecognitionPaperEval`）：Smoke 12/12；完整帧 100 queries Top-1/Top-3/正确 EXACT 均为 **98%**、错误 EXACT **0**，mean **67.5ms** / p50 70.2ms / p95 91.2ms；局部 200 queries Top-1 **95%**、正确 EXACT **89%**、错误 EXACT **0**，负样本 **0/60** EXACT（14 SIMILAR / 46 UNKNOWN），局部平均 **74.6ms/query**；论文区域裁切 **16/16**、图版整图 Top-1 37.9% / EXACT 34.5%、错误 EXACT 0、负样本 0/30 EXACT。指标与 2026-12-24 一致（F20 仅统一 `matchMode` 与提示判定，不改变判定阈值）；延迟受机器/JDK/热身影响，不能与 97.1ms 直接等同。固定角度 `icon` 快速通道在本机纯特征查询约 **1.15ms**（不含 HTTP/解码），部分裁剪自动回退，不改变上述 photo 指标。

### 0.1 完整帧 held-out（端到端运行时）

- 数据：50 枚 gallery × 2 个 held-out 增强（`scale 1.15 + crop 0.78 + dark`、`rotate 90° + scale 0.8`），共 100 queries；JPEG 重编码后直接调用 `PatternRecognitionService.recognize`。
- 说明：与旧 P0 使用相同的 held-out 增强定义，同源；现在走真实的“全局+局部候选并集 → 几何验证 → 融合/局部支持门槛 → 单 EXACT”路径。

| 指标 | 2026-12-24 |
| --- | --- |
| Top-1 | **98%** |
| Top-3 | **98%** |
| 正确素材 EXACT | **98%** |
| 错误候选 EXACT | **0** |
| 本地热身后延迟（100 queries） | mean 97.1ms / p50 93.4ms / p95 158.4ms |

合计：Top-1 **98%**、Top-3 **98%**、正确素材 EXACT **98%**、错误候选 EXACT **0**。

延迟为同一台开发机、JDK 17 编译后离线运行的实测，不能外推 2C2G 生产机或真实手机网络。最终实现通过位掩码 FAST-9、积分图 Harris 和自适应 RANSAC 将完整帧 mean 从 125.2ms 降到 97.1ms，详见[识别算法 §10](recognition-algorithm.md#10-性能与参数设计2026-12-24)。

### 0.2 局部裁剪（`RecognitionPartialEval`）

- 50 枚 gallery × 4 种查询：
  - `center52`：中心 52% × 52% 裁剪，画面只剩局部（查询画布 384×384）；
  - `center38`：中心 38% × 38% 裁剪，只剩更小局部；
  - `tilted55`：中心 55% × 55% 裁剪再旋转 12°；
  - `small55`：整枚花纹只占 384×384 画面约 55%（不是裁剪，而是“花纹在镜头里很小”）。
- 查询图由 AWT 画到 384×384 留白底，**未经过浏览器 JPEG 压缩**；这是离线裁剪实验，不等于真实相机照片。
- 负样本：30 张未被图鉴使用的 H05 论文图版，各取 `center52` 与 `tilted55` 两个裁剪，共 60 条。

| 查询类型 | n | Top-1 | Top-3 | 正确 EXACT | 错误 EXACT |
| --- | --- | --- | --- | --- | --- |
| center52 | 50 | 98% | 98% | 94% | 0 |
| center38 | 50 | 86% | 86% | 68% | 0 |
| tilted55 | 50 | 98% | 98% | 96% | 0 |
| small55 | 50 | 98% | 98% | 98% | 0 |
| **合计** | **200** | **95%** | **95%** | **89%** | **0** |

合计：Top-1 **95%**、Top-3 **95%**、正确 EXACT **89%**、错误 EXACT **0**。

负样本 60 条：任何 EXACT **0/60**；14/60 返回 SIMILAR，46/60 全部 UNKNOWN。局部改造前的同一组查询（非 JPEG、同查询生成代码）基线为 Top-1 48%、Top-3 49.5%、正确 EXACT 26.5%、错误 EXACT 1、负样本任意 EXACT 0；改造记录见 `.runtime/recognition-partial-before.json` 与最终报告 `.runtime/recognition-partial-final.json`（仅本地产物，不入库）。

最终优化后局部 200 queries 平均约 107.9ms/query，完整帧评测见 §0.1；所有数据仍为同源评测。

### 0.3 论文真实照片（`RecognitionPaperEval.java`）

用 H05 / AHP 36 论文原始图版（真实拍摄照片，非合成增强）复评：

- 16 个真实取样的论文区域裁切：Top-1 **16/16**、Top-3 **16/16**、正确素材 EXACT **16/16**、错误 EXACT **0**；
- 29 张论文参考图版整图：Top-1 **11/29（37.9%）**、正确素材 EXACT **10/29（34.5%）**、错误 EXACT **0**（整页照片包含多种内容，不等于单纹样查询）；
- 30 张未收录论文图版负样本：任何 EXACT **0/30**，23/30 全部 UNKNOWN，7/30 仅返回 SIMILAR。

来源图版与 gallery 的提取/重绘同源，仍不是独立设备/日期/拍摄者的全新实拍集。

### 0.4 结论与边界

1. 旧的“整图描述子 Top-8 → ORB 验证”在局部帧上召回失败（正确素材进不了候选，哪怕 ORB 能匹配）。本轮新增全库局部描述子投票通道，并把归一化统一为 384px、ORB-lite 扩为五尺度/最多 500 关键点、关键点由 FAST 响应改为 5×5 Harris 角点响应排序、RANSAC 采用置信度 0.995 自适应、EXACT 增加局部支持与双向覆盖门槛；局部裁剪与完整帧指标都提升。
2. 仍有明显短板：`center38` 的 Top-1 为 86%，低分辨率真实取样（部分仅 110–150px）和高度重复几何纹样仍易混淆；没有 `matchedRegion` 框，也没有独立手机实拍集。
3. 负样本没有误报 EXACT，但局部查询 SIMILAR 仍较多；EXACT 只表示与 gallery 的强几何对应，不认定原件、民族、地域或寓意。
4. 50 枚 gallery 全部来自同一本 H05/AHP 36（民和土族刺绣图版），**图库并不完整**：没有覆盖其他青绣门类/地区/针法，且 34/50 为 AI 提取重绘。扩大图库必须有新的可靠来源与审核记录，不能靠生成填充。

## 历史：2026-12-21 基线评测设置（三尺度、整图）

> 以下保留 2026-12-21 的历史记录与 P0 对照。它们对应三尺度 ORB-lite、全局 Top-8 召回和重训后的融合模型，不代表 2026-12-24 当前指标。

## 1. 评测设置

- 每枚素材生成 6 个确定性“照片化”增强：JPEG 重编码、裁切、缩放、旋转 ±8–14°、90°、亮度变化。
- 训练用增强 0–3（4 个/素材）；测试用增强 4–5（2 个/素材，100 条 query）。测试增强不参与训练。
- **训练与评测都按运行时真实行为取 Top-8 候选**：正样本为同素材，负样本为其余 Top-8；评测不把 Top-8 之外的真值补回候选。
- 最终训练集 **1604 对**（200 queries），测试集 **800 对**（100 queries：97 个真值在 Top-8 内 + 703 个负候选）。
- 阈值在“负候选误接受 EXACT = 0”的约束下搜索，最终 `exactThreshold=0.90`、`similarThreshold=0.20`、`minInliers=6`、`minInlierRatio=0.25`、`minCoverage=0.0625`。
- 本次修正了旧评测的两个口径问题：旧记录只抽 3 个负样本、且把 Top-8 之外的真值补回 pairs，导致 Top-1/Top-3/True-in-Top-8/负候选分布偏乐观；旧数字已作废。

## 2. 2026-12-21 历史运行指标（Top-8 全候选，800 对）

| 指标 | 数值 |
| --- | --- |
| Top-1（Top-8 内按模型分排序） | **94%** |
| Top-3 | **96%** |
| True-in-Top-8 | **97%**（97/100；3 条真值未进 Top-8） |
| EXACT 精确率 | **100%**（86 真 / 0 假） |
| EXACT 召回率 | **86%**（86/100；97 个可召回正样本中 86 个 EXACT） |
| 负候选误接受 EXACT | **0%**（0/703） |
| 负候选 UNKNOWN / SIMILAR | **61.7% / 38.3%** |
| 训练/测试候选对 | 1604 / 800 |

混淆（EXACT vs 非 EXACT，候选对级）：TP 86、FP 0、FN 11（真值在 Top-8 但未判 EXACT）、TN 703；候选对准确率 98.63%，pair-level precision 100%、positive-pair recall 88.66%。查询级 EXACT precision 100%、recall 86%、F1 0.9247。

分增强（阈值 0.90/0.20）：
- 增强 4（scale 1.15 + crop 0.78 + dark）：Top-1 90%、Top-3 94%、EXACT 召回 76%，负候选误接受 0.28%（1/352，整体被 0.90 阈值消掉）；True-in-Top-8 48/50。
- 增强 5（rotate 90° + scale 0.8）：Top-1 98%、Top-3 98%、EXACT 召回 96%、负候选误接受 0%；True-in-Top-8 49/50。

14 条未达 EXACT 的正样本：
- 11 条是 ORB 几何门槛未过（0–5 内点）：`bamboo-bands` v4、`collar-floral-band` v4、`insole-cross` v4、`insole-diamonds` v4、`insole-pink-grid` v4/v5、`insole-red-lattice` v4、`insole-roundels` v4、`insole-stepped` v4、`pillow-end-flower` v4、`wallet-grey-floral` v4；
- 3 条真值未进入 Top-8：`collar-floral-band` v5、`duoke-red-floral-spray` v4、`heel-twin-pink-flowers` v4。

## 3. P0 候选算法对比（2026-12-21，同 100 queries / Top-8 全候选）

### 3.1 几何模型 / 评分

| 几何/评分 | Top-1 | Top-3 | EXACT 精确率 | EXACT 召回 | 误接受 EXACT | True-in-Top-8 | 结论 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| **2 点相似 RANSAC（采用）** | **94%** | **97%** | **100%** | **86%** | **0%** | 97% | 保留 |
| 3 点仿射 RANSAC | 93% | 97% | 97.75% | 87% | 0.28%（2/703） | 97% | 多 1 个召回但引入假 EXACT，拒绝 |
| 4 点单应 RANSAC | 87% | 89% | 79.05% | 83% | 3.13%（22/703） | 97% | 明显过拟合/误接受，拒绝 |
| 相似 + MSAC 评分 | 92% | 96% | 100% | 86% | 0% | 97% | 无收益，拒绝 |
| 仿射 + MSAC | 94% | 96% | 98.85% | 86% | 0.14%（1/703） | 97% | 仍误接受，拒绝 |
| 单应 + MSAC | 86% | 91% | 80.39% | 82% | 2.84%（20/703） | 97% | 更差，拒绝 |

**结论**：瓶颈是低纹理/重复纹样匹配内点不足，不是变换自由度；仿射/单应/MSAC 都不如当前 2 点相似 RANSAC 安全，不稳定采用。

### 3.2 组件消融（基于上述同一评测；除基线外使用同一融合模型，未逐项重训）

| 配置 | Top-1 | Top-3 | True-in-Top-8 | EXACT 召回 | 误接受 | 负候选 UNKNOWN | 说明 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 基线（采用） | 94% | 97% | 97% | 86% | 0% | 61.7% | 全部组件 + 全 Top-8 融合重训 |
| 去 pHash | 100% | 100% | 100% | 88% | 0% | 99.86% | 强线索，但未重训且仅一组同源测试；需独立集复验后再考虑 |
| 去颜色 | 53% | 53% | 53% | 51% | 0% | 100% | 颜色直方图是 Top-8 召回关键，不可去 |
| 去梯度方向 | 96% | 98% | 98% | 86% | 0% | 99.86% | 可作拒识线索；召回低于基线，不单独删 |
| 单尺度 ORB | 58% | 84% | 97% | 36% | 0% | 61.9% | 三尺度是召回关键（36 vs 86），必须保留 |
| 去掉互近邻回退 | 89% | 94% | 97% | 79% | 0% | 61.7% | 回退贡献 +7 个百分点的 EXACT 召回，保留 |
| 确定性融合（不用 logistic） | 95% | 96% | 97% | 74% | 0% | 61.7% | 学习型融合贡献 +12 个百分点，保留 |

### 3.3 低纹理 NCC 兜底原型（不采用）

在 64×64 灰度梯度幅值图上做 8 粗变体归一化互相关（NCC），不做平移/尺度搜索：
- Top-1 31%、Top-3 41%；
- 真值 NCC 中位数 0.15，而最佳负候选 NCC 中位数 0.216 —— 正负分布重叠，无法作为可靠兜底；
- 加平移/尺度搜索会显著增加 2 核上的延迟和实现复杂度，当前不采用；若未来有独立实拍集证明需要，再单独评估。

## 4. 设计取舍与结论

1. **选定算法**：两阶段召回（pHash + Lab 颜色 + 梯度方向，8 变形，Top-8）+ 三尺度 ORB-lite（FAST-9、旋转 BRIEF、Lowe ratio + 互近邻回退）+ 2 点 RANSAC 相似变换 + 10 维逻辑回归融合/拒识；本轮没有更换几何模型，也没有启用 CNN/NCC。
2. **本轮真正的改进**：把融合训练与评测改成运行时真实的全部 Top-8 候选，重训 10 维逻辑回归（1604 训练对 / 800 测试对），并在零误接受约束下把 `exactThreshold` 校准到 0.90；由此消除旧评测的乐观偏差，并让负候选误接受 EXACT 从旧伪口径的“0/300”变为真实口径下仍为 0/703。
3. **为什么不用 CNN**：仅 50 张 gallery（含 34 张 AI 重绘），数据不足；本地 CNN 实验开放集置信度不可靠（正确样本置信度中位数 0.254，非图鉴图版 OOD 最高 0.672），已停用，见 §6。
4. **为什么当时不让 pHash 下线**：去 pHash 在这组同源测试上表现更好，但未重训/未在独立测试集复验，所以当时保留。2026-12-24 已把 pHash 从候选排序主权重中移除（颜色 + 方向），但仍保留为融合特征与兼容字段；模型权重未重训。
5. **边界**：同源增强评测、无独立手机实拍集；无强透视单应；无 matchedRegion；34/50 gallery 为 AI 重绘；`EXACT` 只表示与 gallery 强几何对应，不认定原件/民族/地域/寓意；负候选仍有 38.3% SIMILAR。

## 5. 外部文档对照（Context7）

- OpenCV ORB/2-NN ratio/RANSAC：<https://github.com/opencv/opencv/blob/5.x/doc/tutorials/features/akaze_tracking/akaze_tracking.markdown>
- OpenCV `estimateAffinePartial2D`/`estimateAffine2D`/`findHomography`：<https://github.com/opencv/opencv/blob/5.x/modules/geometry/src/ptsetreg.cpp>
- OpenCV USAC（RANSAC/MSAC/MAGSAC++ 等）：<https://github.com/opencv/opencv/blob/5.x/doc/tutorials/calib3d/usac.markdown>
- OpenCV `matchTemplate`/NCC：<https://github.com/opencv/opencv/blob/5.x/doc/tutorials/imgproc/histograms/template_matching/template_matching.markdown>
- OpenCV `phaseCorrelate`/ECC：<https://github.com/opencv/opencv/blob/5.x/modules/imgproc/include/opencv2/imgproc.hpp>
- scikit-learn precision/recall/F1/confusion matrix：<https://scikit-learn.org/stable/modules/model_evaluation.html>

对照结论：`estimateAffinePartial2D`（2 点、4 DOF）即当前相似变换；`estimateAffine2D`（3 点、6 DOF）与 `findHomography`（4 点、8 DOF）经 P0 实测均不耐受重复纹样；`TM_CCOEFF_NORMED` 需旋转/尺度搜索且原型未分离；本算法继续采用纯 Java 实现、不引入 OpenCV/ONNX。

## 6. 关于 CNN（未采用，也不再投入）

本项目没有把 CNN 作为识别方案：50 张 gallery（其中 34 张是 AI 重绘）不足以训练可靠的视觉模型，开放集置信度也无法支持 EXACT 判定。用户已明确要求的是算法设计而不是训练 CNN，因此已移除未启用的权重与训练脚本，不进入识别链路。

## 7. 论文原始照片评测（真实拍摄，非合成增强）

用 H05 / AHP 36 论文原始图版（真实拍摄照片）做补充评测，脚本 `RecognitionPaperEval.java`，结果存 `.runtime/recognition-paper-eval.json`：

- **16 个真实取样的论文区域裁切**（`media-manifest` 中 16 枚真实取样素材的 `originEvidence.region` 在 `reference` 图版上的原始照片裁切，不经过合成旋转/缩放/JPEG 增强）：
  - Top-1 **16/16（100%）**、Top-3 **16/16（100%）**、正确素材 **EXACT 16/16（100%）**；
  - 错误 EXACT **0**；部分近邻素材仅以 SIMILAR（0.06–0.17）作补充参考。
- **29 张论文参考图版整图**（覆盖全部 50 枚素材；整图包含多种纹样/布面/页面上下文，不是单纹样裁切）：
- 2026-12-24 复评：期望素材在 Top-1/Top-3 命中 **11/29（37.9%）**；正确素材 EXACT 命中 **10/29（34.5%）**；
  - 错误 EXACT **0**；低命中符合“整页照片 ≠ 单纹样查询”的预期，说明当前算法不是整图检测器，强依赖输入是纹样局部。
- **30 张未被图鉴使用的论文图版**（真实照片负样本）：
  - 任何 EXACT **0/30**；
  - 2026-12-24 复评：23/30 全部 UNKNOWN，7/30 仅返回 SIMILAR，没有假 EXACT。

**重要边界**：这些是真实论文照片，但来源图版与 gallery 提取/重绘同源，不是独立设备/日期/拍摄者的全新实拍集；也没有覆盖手机拍屏幕、强反光、强透视等场景。因此它比合成增强更接近真实照片，但仍不能替代真正的独立实拍评测；下一步仍建议补充新的手机实拍样本（尤其是 34 枚 AI 重绘素材对应的真实照片区域，目前没有记录区域，只能用整图版做弱验证）。

## 8. 待补项

- 以上为 2026-12-21 历史待补项；2026-12-24 的最新评测、局部改造结果与限制见 §0。
- 独立手机实拍评测集与真实负样本（当前仅有同源论文照片评测，见 §7）；
- 去 pHash 的独立复验（若确认可省掉 DCT 计算）；
- 用真实透视样本判断是否需要仿射/单应（当前合成测试不支持）；
- 更低误接受的 SIMILAR 校准或匹配区域可视化。
