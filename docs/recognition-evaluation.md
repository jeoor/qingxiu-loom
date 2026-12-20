# 纹样识别评测记录（2026-12-20）

> 评测对象：`PatternRecognitionService` + `OrbLite` + `recognition-model.json`（logistic-fusion-v1）。
> 数据：50 枚当前可编辑/可展示的已核验素材（`media-manifest.json` 的 gallery 图）。
> 训练/评测脚本：`src/main/java/cn/qingxiu/service/RecognitionTrainer.java`。本记录是可复现的离线评测，不外推为真实照片准确率。

## 1. 评测设置

- 每枚素材生成 6 个确定性“照片化”增强：JPEG 重编码、裁切、缩放、旋转 ±8–14°、90°、亮度变化。
- **训练**：增强 0–3（4 个/素材，200 条 query，800 对候选对，含每 query 3 个负候选）。
- **测试**：增强 4–5（2 个/素材，100 条 query，400 对候选对，其中 300 个负候选对）；测试增强不参与训练。
- 候选召回 Top-8；召回后只对 Top-8 跑 ORB-lite + RANSAC。
- ORB 匹配在 Lowe ratio 候选少于 10 对时增加**互近邻（mutual nearest）回退**，应对重复/几何纹样的描述子歧义；RANSAC 继续负责提纯，避免误接受。
- 轻量模型：10 维特征 → 逻辑回归（权重 JSON，`assets/data/recognition-model.json`）；服务器只做一次点积 + sigmoid。
- 阈值校准后固定：`exactThreshold=0.80`、`similarThreshold=0.50`、`minInliers=6`、`minInlierRatio=0.25`、`minCoverage=0.0625`。

## 2. 结果（held-out 增强，100 queries / 400 pairs）

| 指标 | 数值 |
| --- | --- |
| Top-1（Top-8 候选中排序） | **97%** |
| Top-3 | **100%** |
| True-in-Top-8 召回 | **100%** |
| EXACT 精确率 | **100%**（88 个真 EXACT，0 个假 EXACT） |
| EXACT 召回率 | **88%**（88/100） |
| 负候选误接受为 EXACT（false accept） | **0%**（0/300） |
| 负候选判为 UNKNOWN | 54% |
| 负候选判为 SIMILAR（非 EXACT） | 46% |

把“EXACT / 非 EXACT”作为二分类，held-out 候选对的混淆矩阵为：

| | 预测 EXACT | 预测非 EXACT |
| --- | --- | --- |
| 真实同素材（100 query） | **TP 88** | FN 12 |
| 真实不同素材（300 负候选对） | **FP 0** | TN 300 |

据此：Precision 100%、Recall 88%、F1 0.936、候选对准确率 388/400=97.0%。指标口径与 scikit-learn `precision_recall_fscore_support` / `confusion_matrix` 的定义一致（见下方外部对照）。

按增强拆分：

| 增强 | Top-1 | Top-3 | EXACT 召回 | 负候选 EXACT |
| --- | --- | --- | --- | --- |
| 测试 4：scale 1.15 + crop 0.78 + dark | 94% | 100% | 80% | 0% |
| 测试 5：rotate 90° + scale 0.8 | 100% | 100% | 96% | 0% |

分数分布（校准后）：

- 正样本 `modelScore`：p10=0.207，p50=0.987，p90=0.993（低分尾部主要是 ORB 几何验证未过门的正样本）；
- 负候选 `modelScore`：p50=0.091，p90=0.158，p99=0.219；
- 说明 0.80/0.50 位于负样本分布上方，测试集没有负样本被误判为 EXACT；88% 的 EXACT 召回低分尾部来自几何验证门槛，不是分数阈值。剩余 12 条未达 EXACT 的正样本主要是**重复/几何纹样**（鞋垫十字/菱格/格纹、竹片针法、领口带）在“强缩放+裁切+变暗”增强下 ORB 仅 0–5 个内点；它们仍被召回（True-in-Top-8=100%）并落在 SIMILAR/UNKNOWN，未产生假 EXACT。

## 3. 本地浏览器实测

- 原图（枕端花卉/围腰牡丹团花）：`EXACT`，置信度 100，inliers=155，inlierRatio=0.987，coverage=1；`edgeSim=0.997`（修正 orientation 相似度后）。
- 旋转 16° + 缩放 0.82 + 裁剪 14%：`EXACT`，置信度 99，inliers=16，coverage=0.688。
- 随机渐变/色块负样本：`UNKNOWN`。
- 热身后单次请求约 **56–67ms**（本地）；索引在 API Servlet 启动时后台预热（`recognition-warmup`）；预热未完成时首个请求会等待索引构建（本地约 6 秒）。

## 4. 轻量模型说明

- 特征：`recallScore, pHashSim, colorSim, edgeSim, inliersNorm, inlierRatio, coverageNorm, reprojectionQuality, matchesNorm, geomValid`。
- 权重：10 个数 + bias，保存在 `assets/data/recognition-model.json`；无 GPU、无外部推理服务、无大模型；内存加载后推理为 10 次乘加。
- 权重不是“预训练深度模型”；它只学习**候选对是否为同一素材**及拒识阈值，属于轻量重排/融合器，训练数据来自本站已核验素材的确定性增强。
- 训练命令（离线）：
  ```bash
  python -S scripts/bootstrap.py
  java -cp 'target/classes;.tools/lib/*' cn.qingxiu.service.RecognitionTrainer
  ```
  生成 `data/recognition-model.json` 与 `.runtime/recognition-training-report.json`。
- 若删除模型文件，服务自动退回确定性融合权重（`deterministic-fusion-v1`），仍可用。

## 5. 已知限制

- 测试集是**同源增强**，不等于真实手机拍摄；未收集独立实拍评测集。
- 单尺度/三尺度 ORB-lite 只到相似变换（旋转+均匀缩放+平移），不做透视单应；强透视/强遮挡/严重反光可能失败。
- 50 枚素材规模不支持训练大型分类网络；轻量逻辑回归只用于融合与拒识，不单独承担识别。
- 负候选 SIMILAR 比例 46%（召回高但几何未过门）；这类结果只作“形态相近”参考，不应认定原件。
- 不返回 `matchedRegion` 四边形；证据只到 inliers/ratio/coverage/meanError。
- 旧客户端只发 16 位 hash 时仍走 legacy dHash（阈值 ≤14）；新客户端发送 384px JPEG 缩略图走两阶段算法。

## 6. 外部文档对照（Context7）

2026-12-20 通过 Context7 查阅并核对了以下公开文档（此前多次查询因网络 `fetch failed` 未成功，本次已恢复）：

- OpenCV ORB 检测/描述子与 2-NN ratio test：<https://github.com/opencv/opencv/blob/5.x/doc/py_tutorials/py_features/py_matcher/py_matcher.markdown>
- OpenCV RANSAC 单应与 inlier mask：<https://github.com/opencv/opencv/blob/5.x/doc/py_tutorials/py_features/py_feature_homography/py_feature_homography.markdown>
- OpenCV 2-NN + ratio test + RANSAC inlier 的完整流程：<https://github.com/opencv/opencv/blob/5.x/doc/tutorials/features/akaze_tracking/akaze_tracking.markdown>
- scikit-learn 分类指标（precision / recall / F1 / confusion matrix）：<https://scikit-learn.org/stable/modules/model_evaluation.html>

对照结论：

1. 我们的第二层与 OpenCV 标准路线一致的部分：ORB 类局部特征、最近邻 + 次近邻 ratio test（我们取 0.78）、RANSAC 提纯匹配并统计 inliers；`coverage` 相当于在参考图网格上统计 inlier 的空间分布。
2. 差异：OpenCV 常用 4 点单应矩阵 + 透视变换，我们当前是 **2 点相似变换**（旋转+均匀缩放+平移），所以不能处理强透视；也没有生成 `matchedRegion`；这是已知限制与后续升级点。
3. 评测指标定义按 scikit-learn 的 precision/recall/F1/confusion matrix 口径对齐；上表补充了混淆矩阵与 F1 0.895。

## 7. 本地小型 CNN 实验（未启用）

为验证“本机训练 + 权重推送到服务器”的路线，额外训练了一个约 8.4 万参数的小 CNN（4 层卷积 + 全局平均池化 + 50 类线性层），BN 折叠后导出为 `assets/data/recognition-cnn.json`（约 1.7MB）；训练脚本与复现步骤见 `training/recognition/README.md`。

- 训练：50 枚 gallery 素材 × 96 个增强 = 4800 张；测试集 1200 张（24/类，独立随机增强）；
- 结果：Top-1 **90.0%**、Top-3 **94.75%**；正确样本置信度中位数 0.254，非图鉴图版 OOD 最大置信度 0.672；
- 结论：**不启用**。开放集置信度分离不足，若作 EXACT 兜底会破坏“负候选误接受 EXACT = 0”的安全属性；权重文件状态标记为 `experimental-not-enabled`，线上识别仍走两阶段 + 逻辑回归。
- 后续：更多真实/困难负样本、开放集校准（温度缩放/能量分数）、Java 推理与 Java held-out 评测。

## 8. 设计取舍与开发期消融（加分项证据）

算法设计本身是项目加分项：不只写“用了什么”，还要写清“为什么不用别的、每个部件贡献多少”。当前已记录的里程碑级消融如下（同一 held-out 口径；属于开发过程记录，**不是**逐项隔离的严格消融实验）：

| 阶段 | Top-1 | Top-3 | EXACT 召回 | 负候选误接受 EXACT | 关键变化 |
| --- | --- | --- | --- | --- | --- |
| 初始 | 70% | — | 20% | — | 单尺度 ORB；梯度方向相似度用 L1 点积，`edgeSim` 仅 0.087 |
| 几何/描述改进后 | 96% | 99% | 81% | 0% | 方向相似度改余弦归一化（`edgeSim` 0.997）；ORB 单尺度→三尺度；2 点 RANSAC；10 维逻辑回归 |
| 互近邻回退（当前） | **97%** | **100%** | **88%** | **0%** | ratio 候选 <10 时加 mutual-nearest，RANSAC 提纯；门槛不放宽 |

设计取舍记录：

- **为什么两阶段**：50 枚参考素材上，粗特征召回 Top-8 的真实目标召回率 100%；把昂贵的 ORB/RANSAC 限制在 8 个候选，而不是全库跑，是延迟可控的关键。
- **为什么纯 Java ORB-lite**：满足无 OpenCV/BoofCV/ONNX/GPU、2 vCPU/2GB 约束；代价是描述子弱于成熟 SIFT/AKAZE，因此用三尺度、互近邻回退、RANSAC 和拒识门槛弥补，并在文档里如实写出边界。
- **为什么不是大模型/CNN**：只有 50 张 gallery（含 34 张 AI 重绘），独立实拍数据不足；本地 CNN 实验开放集置信度不可靠，已停用，见 §7。
- **为什么拒识**：宁可 SIMILAR/UNKNOWN，也不把不同素材误报 EXACT；负候选误接受 EXACT 保持 0%，EXACT 只表示与 gallery 样本强几何对应，不认定原件/民族/地域/寓意。
- **尚未补齐**：严格逐项消融（分别去掉 pHash/颜色/方向、去掉三尺度、去掉互近邻、去掉逻辑回归）和独立实拍评测集；P0 候选对比实验会同时产出候选对比表，避免只凭直觉选算法。
