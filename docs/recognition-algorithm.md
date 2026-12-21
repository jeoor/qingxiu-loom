# 纹样识别算法设计

> 状态：**已实现两阶段基线 + 轻量融合模型**（2026-12-21 完成 P0 选型与诚实重评：保留 2 点相似 RANSAC，融合器改为全 Top-8 候选重训，阈值 0.90/0.20）。实测见 [识别评测记录](recognition-evaluation.md)。
> 当前是“快速召回 + ORB-lite/RANSAC + 轻量逻辑回归融合”，不是深度视觉模型；结果只作为图鉴比对线索，不能单独认定原件、民族、地域或寓意。
> 素材规模以 [TASKS.md](../TASKS.md) 和 [活动素材范围](active-asset-scope-20261211.md) 为准；当前训练/索引使用 50 枚可编辑/可展示的已核验素材（`media-manifest.json` gallery）。

## 1. 目标与边界

用户上传纹样照片，系统回答：

1. 是否与本站某枚已核验素材存在强几何对应（`EXACT`）？
2. 没有强几何对应时，是否只是形态相近（`SIMILAR`）？
3. 证据不足时明确 `UNKNOWN`，不硬凑结果。

不做：从照片推断民族、地域、针法、年代或寓意；不把“相似”说成“同一原件”；不把现代插画/生成图认定为传统纹样；不在未评测前宣称准确率。

## 2. 为什么不再只用 9×8 dHash

旧实现是 64 位灰度差分哈希 + Hamming ≤14，只对近重复图片有效，对旋转/缩放/裁剪/光照/背景不稳定，且无法表达“证据”。它现在只作为**旧客户端兼容回退**保留（只发 `hash` 时）。

## 3. 实际链路

```text
浏览器：最长边 384px JPEG 缩略图（原图不上传、不落盘；另带 16 位旧 hash）
  → 第一层：快速候选召回（只算便宜描述子）
       - 63-bit DCT pHash（8×8 低频，中位数二值化）
       - 4×4×4 量化 CIELAB 颜色直方图（直方图交集）
       - 12 维梯度方向直方图（模 180°，循环移位取最大余弦相似度）
       - 8 个参考粗变体：原图 + 90/180/270° + 镜像 × 4 旋转
       → 加权召回分 0.30·pHash + 0.40·color + 0.30·edge → Top-8 素材
  → 第二层：只对 Top-8 做几何验证
       - 图像归一化最长边 256px，灰度 + 纸色底合成
       - 三尺度金字塔 1.0 / 0.65 / 0.42
       - FAST-9 角点（响应网格分散，每层最多 75 个）
       - 圆斑强度质心方向 + 旋转 256-bit BRIEF 描述子（4×long）
       - Hamming 最近邻 + Lowe ratio 0.78 + 最佳距离 ≤78；ratio 候选 <10 时增加互近邻回退（应对重复/几何纹样）
       - 两点 RANSAC 相似变换（旋转+均匀缩放+平移），360 次采样 + 最小二乘精化
       - 证据：matches、inliers、inlierRatio、coverage、meanError、geomValid
  → 第三层：轻量学习型融合
       - 10 维特征 → logistic-fusion-v1（10 权重 + bias，JSON 约 1KB）
       - 无模型文件时退回人工校准的确定性权重
  → 判定（阈值由 `recognition-model.json` 给出）
       - 几何门槛：geomValid 且 inliers≥6、inlierRatio≥0.25、coverage≥1/16
       - 通过且 score≥0.90 → EXACT（阈值来自重训后的 `recognition-model.json`）
       - score≥0.20 或 recall≥0.68 → SIMILAR
       - 未通过几何门槛但 recall≥0.74 → SIMILAR；否则 UNKNOWN
  → 最多返回 3 条，按 EXACT 优先、score 降序
```

实现要点：

- 第二层只处理 Top-8，避免对全部素材做昂贵匹配；这也是“快速缩小搜索范围”的核心。
- 粗召回特征（pHash/颜色/方向）和 ORB 特征都在服务端启动后后台预热（`ApiServlet.init` 的 `recognition-warmup` 线程），首个请求通常不再承担完整索引构建。
- 识别本身不写数据库、不落盘、不用于训练；识别把 `matches` 的 id/name/relation 与证据作为 AI 文本线索；带图提问时缩略图另按 AI 视觉对照链路处理（见 `docs/ai-architecture.md`），两者独立。

## 4. 轻量模型：做什么、不做什么

- 不是 50 类分类 CNN；样本只有 50 枚，训练大模型不现实且容易过拟合。
- 训练的是**候选对融合/拒识逻辑回归**：输入 10 维证据特征，输出“同一素材”的概率；阈值再控制 EXACT/SIMILAR/UNKNOWN。
- 离线训练：`RecognitionTrainer` 对每枚素材做 6 个确定性增强（JPEG、裁切、缩放、旋转 ±8–14°/90°、亮度），前 4 个训练、后 2 个测试；**训练和评测都使用真实运行时的全部 Top-8 候选**（正样本同一素材，负样本为其余 Top-8），不再只取 3 个负样本、也不在评测时补回 Top-8 之外的真值。训练 1604 对 / 测试 800 对；阈值在“零误接受 EXACT”约束下选择。训练数据、权重和阈值都在 `docs/recognition-evaluation.md` 留档。
- 在线推理：10 次乘加 + sigmoid；无 GPU、无 ONNX、无外部推理服务，2C2G 可运行。

## 5. 判定与输出

- `EXACT`：存在强几何对应，可能是同一素材的照片/裁切；仍需人工核对原件；不能据此认定民族/地域/寓意。
- `SIMILAR`：召回相近，但几何证据不足；只作参考。
- `UNKNOWN`：不返回匹配。
- 响应字段：`matches[]`（id/name/category/project/description/image/region/sourceIds/DNA + `relation` + `confidence` + `evidence`）、`relation`、`engine`（`recall+orb-lite+fusion-v1` 或 `legacy-dhash`）。
- 不返回 `matchedRegion` 四边形；不输出未校准的“准确率”。

## 6. 评测摘要

详见 [识别评测记录](recognition-evaluation.md)（held-out 增强，100 queries，按运行时返回的 Top-8 评测：800 候选对 = 97 正 + 703 负）：

| 指标 | 结果 |
| --- | --- |
| Top-1 / Top-3（Top-8 内按模型分排序） | 94% / 96% |
| True-in-Top-8 | 97% |
| EXACT 精确率 / 召回率 | 100% / 86% |
| 负候选误接受 EXACT | 0%（0/703） |
| 负候选 UNKNOWN / SIMILAR | 61.7% / 38.3% |
| 本地热身后延迟 | 约 56–67ms |

## 7. 与早期设计的差异与后续

早期设计文档中的若干目标**尚未实现**，不要当成已有能力：

- 没有 BoofCV/OpenCV；当前是纯 Java 自研 ORB-lite + **2 点相似变换** RANSAC；3 点仿射/4 点单应在 P0 中实测会引入误接受（见 §8.1），因此没有采用，强透视仍不在支持范围。
- 没有深度 embedding/CLIP/MobileNet；没有 `matchedRegion` 可视化框；没有独立实拍评测集。
- 参考索引仍以 gallery 图为主；未做多变体 ORB 索引（旋转/缩放由多尺度金字塔与粗变体覆盖）。
- 后续可再加：独立手机实拍评测集、候选区域可视化、pHash 分桶索引（素材规模明显增大时）；去 pHash 与强透视支持需独立数据复验后再决定。

14 条未达 EXACT 的正样本中：11 条是重复/几何纹样（鞋垫格纹、竹片针法、领口带等）在强缩放+裁切下 ORB 内点不足（0–5），3 条真值未进入 Top-8（`collar-floral-band` v5、`duoke-red-floral-spray` v4、`heel-twin-pink-flowers` v4）。它们不会误报 EXACT，是目前准确率的剩余短板。

## 8. 外部算法对照

经 Context7 核对 OpenCV 的 ORB/2-NN ratio test/RANSAC 教程与 scikit-learn 指标定义（链接见 [评测记录](recognition-evaluation.md)）：

- 我们遵循了 ORB 类特征 + 最近/次近邻 ratio test + RANSAC inlier 统计的标准思路；
- 当前使用 **2 点相似变换**；P0 实测显示 3 点仿射/4 点单应会引入误接受，因此暂不升级，强透视仍不支持；
- 评测指标按 precision/recall/F1/confusion matrix 口径补齐，未改变运行时算法。

### 8.1 下一阶段算法选择（Context7 对照，2026-12-21）

针对“3 点仿射 / 4 点单应 / 低纹理模板相关”的取舍，再次通过 Context7 核对 OpenCV 文档：

- OpenCV `estimateAffinePartial2D` 使用 2 点、4 DOF（旋转+均匀缩放+平移），其回调强制旋转部分反对称、无独立缩放/剪切；等价于我们当前的 2 点相似变换；`estimateAffine2D` 使用 3 点、6 DOF 全仿射（独立缩放/剪切）；`findHomography` 使用 4 点、8 DOF 透视。来源：<https://github.com/opencv/opencv/blob/5.x/modules/geometry/src/ptsetreg.cpp>
- `matchTemplate` 的 `TM_CCOEFF_NORMED` 是均值中心化后的归一化互相关（NCC），对亮度/对比度线性变化不敏感，但默认不做旋转/尺度不变；需要显式做粗变体与小幅平移/缩放搜索，且常量模板会导致分母为零。来源：<https://github.com/opencv/opencv/blob/5.x/doc/tutorials/imgproc/histograms/template_matching/template_matching.markdown>、<https://github.com/opencv/opencv/blob/5.x/modules/imgproc/include/opencv2/imgproc.hpp>

**P0 实测后的最终决定（2026-12-21，100 queries / 全部 Top-8 候选）：**

1. **保留 2 点相似 RANSAC**。3 点仿射把 EXACT 召回从 86% 提到 87%，但引入 2 个假 EXACT（精确率 97.75%，误接受 0.28%）；4 点单应更差（精确率 79.05%，误接受 3.13%）；相似/仿射 MSAC 评分也没有收益。瓶颈是低纹理纹样 ORB 内点只剩 0–5 个，不是变换模型自由度不足，因此不采用仿射/单应/MSAC。
2. **不采用 NCC 兜底原型**。64×64 梯度幅值 8 变体 NCC（无平移/尺度搜索）Top-1 仅 31%，真值 NCC 中位数 0.15、最佳负候选 0.216，正负不可分；加搜索又增加延迟/复杂度，当前不采用。
3. **本轮真正落地的改进是融合器重训**：训练/评测改为真实运行时全部 Top-8 候选（1604 训练对 / 800 测试对），在零误接受约束下选出 `exactThreshold=0.90`、`similarThreshold=0.20`；当前指标为 Top-1 94%、Top-3 96%、True-in-Top-8 97%、EXACT 精确率 100%、EXACT 召回 86%、负候选误接受 EXACT 0/703、负候选 UNKNOWN 61.7% / SIMILAR 38.3%。
4. 所有候选仅采用文档中的数学定义，不引入 OpenCV/ONNX/GPU；P0 对照代码在 `RecognitionP0.java`，完整数据见 `docs/recognition-evaluation.md` §3。
