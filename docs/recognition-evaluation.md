# 纹样识别评测记录（2026-12-20）

> 评测对象：`PatternRecognitionService` + `OrbLite` + `recognition-model.json`（logistic-fusion-v1）。
> 数据：50 枚当前可编辑/可展示的已核验素材（`media-manifest.json` 的 gallery 图）。
> 训练/评测脚本：`src/main/java/cn/qingxiu/service/RecognitionTrainer.java`。本记录是可复现的离线评测，不外推为真实照片准确率。

## 1. 评测设置

- 每枚素材生成 6 个确定性“照片化”增强：JPEG 重编码、裁切、缩放、旋转 ±8–14°、90°、亮度变化。
- **训练**：增强 0–3（4 个/素材，200 条 query，800 对候选对，含每 query 3 个负候选）。
- **测试**：增强 4–5（2 个/素材，100 条 query，400 对候选对，其中 300 个负候选对）；测试增强不参与训练。
- 候选召回 Top-8；召回后只对 Top-8 跑 ORB-lite + RANSAC。
- 轻量模型：10 维特征 → 逻辑回归（权重 JSON，`assets/data/recognition-model.json`）；服务器只做一次点积 + sigmoid。
- 阈值校准后固定：`exactThreshold=0.80`、`similarThreshold=0.50`、`minInliers=6`、`minInlierRatio=0.25`、`minCoverage=0.0625`。

## 2. 结果（held-out 增强，100 queries / 400 pairs）

| 指标 | 数值 |
| --- | --- |
| Top-1（Top-8 候选中排序） | **96%** |
| Top-3 | **99%** |
| True-in-Top-8 召回 | **100%** |
| EXACT 精确率 | **100%**（81 个真 EXACT，0 个假 EXACT） |
| EXACT 召回率 | **81%**（81/100） |
| 负候选误接受为 EXACT（false accept） | **0%**（0/300） |
| 负候选判为 UNKNOWN | 54% |
| 负候选判为 SIMILAR（非 EXACT） | 46% |

按增强拆分：

| 增强 | Top-1 | Top-3 | EXACT 召回 | 负候选 EXACT |
| --- | --- | --- | --- | --- |
| 测试 4：scale 1.15 + crop 0.78 + dark | 94% | 98% | 76% | 0% |
| 测试 5：rotate 90° + scale 0.8 | 98% | 100% | 86% | 0% |

分数分布（校准后）：

- 正样本 `modelScore`：p10=0.197，p50=0.988，p90=0.997（低分尾部主要是 ORB 几何验证未过门的正样本）；
- 负候选 `modelScore`：p50=0.099，p90=0.151，p99=0.211；
- 说明 0.80/0.50 位于负样本分布上方，测试集没有负样本被误判为 EXACT；81% 的 EXACT 召回低分尾部来自几何验证门槛，不是分数阈值。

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
