# 纹样识别算法设计

> 状态：**已实现全局 + 局部双通道识别（2026-12-24）**。候选来自“整图颜色/方向描述子 Top-8”与“全库 ORB-lite 描述子局部投票 Top-8”的并集；局部查询不再要求整枚花纹都在画面内。ORB-lite 升级为五尺度、最多 500 个关键点；EXACT 增加局部支持与双向覆盖门槛，且每条查询最多只有一个 EXACT。历史 2026-12-21 P0 数据在三尺度整图基线上得出，只作对照。
> 主链路是“候选召回 + ORB-lite/RANSAC + 轻量逻辑回归 + 几何/局部支持门槛”；2026-12-25 起增加可选的 tiny CNN 分支（§4.1）。结果只作为图鉴比对线索，不能单独认定原件、民族、地域或寓意。
> 素材范围以 [来源清单](heritage-sources.md) 为准；当前索引使用 50 枚已核验素材（`media-manifest.json` 的 gallery）。
> 2026-12-25 起另有一条**可选**的 tiny CNN 分支：训练脚本在 `training/recognition/`，输入 64×64，使用 50 个素材的 gallery/cutout/已审核展示重绘三类视图加 1 个 `__unknown__` 拒识类（图库外图版、纹样拼贴难负样本、随机纹理/背景、纯色块与随机噪声），增强包含 90° 方向与任意角度，以及布料/桌面背景、真实透视、软阴影与侧光、运动/失焦模糊、噪声、手指遮挡和 JPEG 压缩等手机拍照近似；权重位于 `src/main/webapp/assets/data/recognition-cnn.json`（已随仓库与 WAR 发布，`enabled=true`，version `tiny-cnn-v2`），由 [RecognitionCnn.java](../src/main/java/cn/qingxiu/service/RecognitionCnn.java) 纯 Java 推理。权重内嵌的同源增强测试指标为已知 50 类 Top-1 96.5%、unknownTest Top-1 93.9%（不是独立手机实拍）。模型缺失、损坏或 `enabled=false` 时按原链路回退；`__unknown__` 直接无匹配；已知类候选仍按 `ApiServlet` 的链路进入几何验证并优先采用几何结果（`icon` 模式跳过几何链）。该分支输出的关系是 `SIMILAR`，不是几何证明的 `EXACT`。

## 1. 目标与边界

用户上传纹样照片（整图、局部或带背景）后，系统回答：

1. 是否与本站某枚已核验素材存在强几何对应（`EXACT`）？
2. 没有强几何对应时，是否只是形态相近（`SIMILAR`）？
3. 证据不足时明确 `UNKNOWN`，不硬凑结果。

不做：从照片推断民族、地域、针法、年代或寓意；不把“相似”说成“同一原件”；不把现代插画/生成图认定为传统纹样；不在未评测前宣称准确率。当前不返回匹配区域四边形；只返回关键点内点外接框（`matchedQueryRegion`/`matchedReferenceRegion`，归一化坐标，不是原图像素坐标）。

## 2. 为什么不再只用 9×8 dHash

旧实现是 64 位灰度差分哈希 + Hamming ≤14，只对近重复图片有效，对旋转/缩放/裁剪/光照/背景不稳定，也无法表达“证据”。它现在只作为**旧客户端兼容回退**保留（只发 `hash` 时）。

## 3. 当前链路（2026-12-24）

```text
浏览器：最长边 384px JPEG 缩略图（原图不上传、不落盘；另带 16 位旧 hash）
  → 图片归一化（服务端）
       - 透明底/纸色底合成；最长边缩放到 384px（小图也放大到统一尺度）
       - 灰度 + 5 级尺度金字塔 1.0 / 0.75 / 0.56 / 0.42 / 0.31
       - FAST-9 候选角点用 5×5 Harris 角点响应排序（网格分散，每层最多 100 个，总数最多 500）
       - 圆斑强度质心方向 + 旋转 256-bit BRIEF（4×long）
  → 候选召回（两条通道，结果取并集）
       A. 全局通道
          - 8 个参考粗变体：原图 + 90/180/270° + 镜像 × 4 旋转
          - 63-bit DCT pHash、4×4×4 CIELAB 颜色直方图、12 维梯度方向直方图
          - 按 0.40·color + 0.30·edge 排序取 Top-8；pHash 仍保留为融合特征
       B. 局部通道
          - 查询关键点逐个扫描 50 枚素材的全部参考关键点
          - Hamming 最近邻 ≤70，且满足 0.86 ratio；同一参考关键点最多计 1 票
          - 按票数取 Top-8（至少 3 票）
       → 两条通道按素材 ID 去重，进入几何验证的候选通常为 8–16 个
  → 几何验证（只对并集候选）
       - Hamming 最近邻 + Lowe ratio 0.78 + 最佳距离 ≤78；ratio 候选 <10 时增加互近邻回退
       - 两点 RANSAC 相似变换（旋转+均匀缩放+平移），至少 360 次、最多 800 次采样（置信度 0.995 自适应提前停止）+ 最小二乘精化
       - 尺度范围 0.20–5.0；重投影阈值 5.5px × 参考图关键点范围/256
       - 证据：matches、inliers、inlierRatio、coverage（参考 4×4 网格）、
         queryCoverage（查询 4×4 网格）、meanError、meanDistance、geomValid
  → 判定
       - 通用门槛：geomValid、inliers≥6、inlierRatio≥0.25、coverage 或 queryCoverage≥1/16
       - strongGeometry：inliers≥6、inlierRatio≥0.25、meanError≤4.5、
         meanDistance≤55、coverage 或 queryCoverage≥0.125
       - exactGeometry：strongGeometry 且 coverage≥0.1875 且 queryCoverage≥0.1875
       - EXACT：exactGeometry 且 localSupport≥8，
         并满足 score≥0.90 或 localSupport≥12 或 inliers≥8
       - 一条查询最多保留 1 个 EXACT；多个候选通过时按
         inliers + 0.15·localSupport + 4·score 选最强，其余降为 SIMILAR
       - score≥0.20 或 recall≥0.68 → SIMILAR；strongGeometry 也保留 SIMILAR
  → 最多返回 3 条，按 EXACT 优先、score 降序
```

实现要点：

- **局部查询不依赖整图描述子**：即使画面里只有花纹的一部分，或整枚花纹只占画面一小块，局部通道仍可仅凭共享的关键点描述子把正确素材送入验证；全局通道继续覆盖整图/旋转/镜像场景。
- **全局召回排序弱化 pHash**：pHash 对局部裁剪和构图变化很敏感，因此候选排序由颜色 + 方向主导，pHash 仍作为学习型融合的一个输入特征保留。该策略来自 2026-12-21 消融中“去 pHash”在 Top-8 召回上的明显收益，但当时没有重训；本轮把它用于候选排名，不改模型权重文件。
- **服务端归一化允许放大**：16 枚真实取样中有不少原图仅 110–150px；统一缩放到 384px 后再取 5 级金字塔，避免低分辨率参考图在局部匹配时描述子尺度失配。放大不创造细节，只是让查询/参考处于一致的特征尺度。
- **局部票数与几何验证分工**：`localSupport` 只负责“召回候选”，不会直接给出 EXACT；最终必须有 RANSAC 几何支持、双向覆盖和描述子距离约束，防止重复纹样因票数多而误报。
- 索引在服务端启动时后台预热（`ApiServlet.init` 的 `recognition-warmup` 线程），首个请求通常不再承担完整索引构建。
- 识别本身不写数据库、不落盘、不用于训练；识别结果作为 AI 文本线索，带图提问时缩略图另按 AI 视觉对照链路处理（见 [Agent 架构](ai-architecture.md)）。

## 4. 轻量模型：tiny CNN 与逻辑回归融合

### 4.1 可选 tiny CNN（2026-12-25）

- 这是 50 个已知素材 + `__unknown__` 的 **51 类分类/拒识模型**，输入 64×64，约 8.4 万参数；训练脚本在 `training/recognition/train_tiny_cnn.py`，训练说明见 [training/recognition/README.md](../training/recognition/README.md)。
- 权重 `src/main/webapp/assets/data/recognition-cnn.json` 已随仓库与 WAR 发布（`version:"tiny-cnn-v2"`、`enabled:true`、阈值 `minProb=0.35`、`minMargin=0.1`）。运行时由 `RecognitionCnn.java` 纯 Java 推理，不需要 PyTorch、ONNX 或 GPU；文件缺失、损坏或关闭时回退原 ORB 链路。
- 训练使用 gallery/cutout/已审核展示重绘三类视图，叠加旋转、裁剪、透视、布料/桌面背景、光影、模糊、噪声、手指遮挡与 JPEG 压缩等合成增强；`__unknown__` 由留出的图库外图版、拼贴、随机纹理/背景、纯色块和噪声组成。权重内嵌的验证/测试指标是**同源增强**指标（已知 50 类 test Top-1 96.5%，unknownTest Top-1 93.9%），不是独立手机实拍准确率。
- `/api/recognize` 的顺序：`auto`/`icon` 先尝试固定角度 `icon-fast-v1`；未命中时运行 CNN；CNN 判 `__unknown__` 直接返回无匹配；CNN 命中已知类时仍按模式进入/跳过几何链（`icon` 跳过），几何有结果优先，几何为空才把 CNN 候选作为 `SIMILAR` 返回；CNN 无结果、低置信度或模型不可用时继续原几何链路。CNN 不产生 `EXACT`。

### 4.2 逻辑回归融合（几何链内）

- 训练的是**候选对融合/拒识逻辑回归**：输入 10 维证据特征，输出“同一素材”的概率。输入特征包括 recall、pHash、颜色、方向、inliers、inlierRatio、coverage、重投影质量、matches、geomValid。
- 现有逻辑回归权重文件仍是 2026-12-21 训练的 `logistic-fusion-v1`（1604 训练对 / 800 测试对），本轮没有重训。局部通道、五尺度关键点和更严格的几何门槛在运行时叠加；阈值仍由 `recognition-model.json` 给出（`exactThreshold=0.90`、`similarThreshold=0.20`）。
- 离线训练器 `RecognitionTrainer` 对每枚素材做 6 个确定性增强（JPEG、裁切、缩放、旋转 ±8–14°/90°、亮度），前 4 个训练、后 2 个测试；训练和评测都使用当时运行时的 Top-8 候选。该记录与权重作为历史基线，不冒充 2026-12-24 之后的新模型。
- 在线推理：10 次乘加 + sigmoid；无 GPU、无 ONNX、无外部推理服务。

## 5. 判定与输出

- `EXACT`：存在强几何对应（并且通过局部支持/双向覆盖约束），可能是同一素材的照片或局部裁切；仍需人工核对原件；不能据此认定民族/地域/寓意。
- `SIMILAR`：召回相近，但几何或局部证据不足；只作参考。
- `UNKNOWN`：不返回匹配。
- 响应字段：`matches[]`（id/name/category/project/description/image/region/sourceIds/DNA + `relation` + `confidence` + `evidence`）、`relation`、`engine`（按实际加载结果生成：`local+global+orb-lite+fusion-v1`，模型降级时 `local+global+orb-lite+deterministic-fusion-v1`，旧 hash 路径 `legacy-dhash`）与 `recognition` 诊断（`modelState/cacheVersion/indexedAssets/totalAssets/failures/warnings/degraded`）。索引失败与模型 fallback 会记录日志并进入 `/api/health`，不再静默跳过；索引缓存以目录内容 hash 为版本，目录变更后下次识别自动重建。
- `evidence` 新增/包含：`localSupport`、`queryCoverage`、`meanDistance`、`matchedQueryRegion`、`matchedReferenceRegion`，以及原有的 `matches/inliers/inlierRatio/coverage/meanError/geomValid/modelScore/model`。区域字段为 `{x,y,width,height,area}`（按关键点范围归一化）。被同查询淘汰的次级 EXACT 会带 `demotedFromExact=true` 并以 SIMILAR 返回。局部 EXACT 且参考覆盖/查询覆盖低于 60% 或匹配外接框面积低于 50% 时，结果卡提示“局部特征匹配：画面只包含纹样的一部分”。
- 不返回 `matchedRegion` 四边形，也不在原图上画框；不输出未校准的“准确率”。

## 6. 评测摘要（2026-12-24）

当前有三组评测，均不是独立手机实拍集：

- **完整帧 held-out（100 queries；50 gallery 各 2 个增强：缩放/裁切/压暗与 90° 旋转）**：Top-1 **98%**、Top-3 **98%**、正确 EXACT **98%**、错误 EXACT **0**；本地热身后 mean 97.1ms、p50 93.4ms、p95 158.4ms（测试机 JDK/Tomcat 同机，不能外推服务器性能）。
- **局部裁剪（200 queries；50 gallery × {center52、center38、tilted55、small55}）**：Top-1 **95%**、Top-3 **95%**、EXACT **89%**、错误 EXACT **0**；30 张未收录论文图版的 60 个局部裁剪负样本中任何 EXACT **0/60**。其中 center52 98%/94%、center38 86%/68%、tilted55 98%/96%、small55 98%/98%（Top-1/正确 EXACT）。center38 仍是最难场景。
- **论文真实照片**：16 个真实取样区域裁切 Top-1/Top-3/EXACT 均 **16/16**、错误 EXACT 0；29 张整页图版 Top-1 **11/29**、正确 EXACT **10/29**、错误 EXACT 0；30 张未收录图版负样本任何 EXACT **0/30**（7/30 仅 SIMILAR、23/30 全 UNKNOWN）。

之前的 2026-12-21 三尺度整图基线（Top-1 94%、EXACT 召回 86%、负候选误接受 0/703）保留在评测记录中作历史对照；本轮改动后不应再把它当作当前指标。

## 7. 与早期设计的差异与后续

早期设计文档中的若干目标**尚未实现**，不要当成已有能力：

- 没有 BoofCV/OpenCV；当前是纯 Java 自研 ORB-lite + **2 点相似变换** RANSAC；3 点仿射/4 点单应在 P0 中实测会引入误接受（见 §8），因此没有采用，强透视仍不在支持范围。
- 没有深度 embedding/CLIP/MobileNet；没有前端匹配框/区域可视化；没有独立实拍评测集。
- 参考索引仍以 gallery 图为主；未做多变体 ORB 索引（旋转/缩放由多尺度金字塔与粗变体覆盖）。
- 后续可再加：独立手机实拍评测集、候选区域可视化、局部匹配框与裁剪建议、pHash 分桶索引（素材规模明显增大时）；去 pHash 与强透视支持需独立数据复验后再决定。

2026-12-24 的重点是把“必须整个花纹在镜头内”的全局召回限制拆掉：新增局部描述子全库投票、五尺度关键点、统一 384px 归一化、Harris 关键点评分和单 EXACT 竞争规则。在 `center52`、`tilted55`、`small55` 上 Top-1 均达到 98%，但 `center38`（只保留约 38% 宽度/高度的中心区域）仍只有 86% Top-1；低分辨率真实取样（部分仅 110×150）和高度重复几何纹样是剩余短板。

## 8. 外部算法对照与历史 P0 数据（2026-12-21）

经 Context7 核对 OpenCV 的 ORB/2-NN ratio test/RANSAC 教程与 scikit-learn 指标定义：

- 遵循 ORB 类特征 + 最近/次近邻 ratio test + RANSAC inlier 统计的标准思路；
- 当前使用 **2 点相似变换**；P0 实测显示 3 点仿射/4 点单应会引入误接受，因此暂不升级，强透视仍不支持；
- 评测指标按 precision/recall/F1/confusion matrix 口径补齐；P0 的数值只适用于当时的整图三尺度实现，不代表 2026-12-24 局部改造后的当前指标。

### 8.1 当时算法选择（历史记录）

针对“3 点仿射 / 4 点单应 / 低纹理模板相关”的取舍，通过 Context7 核对 OpenCV 文档：

- OpenCV `estimateAffinePartial2D` 使用 2 点、4 DOF（旋转+均匀缩放+平移）；`estimateAffine2D` 使用 3 点、6 DOF 全仿射；`findHomography` 使用 4 点、8 DOF 透视。来源：<https://github.com/opencv/opencv/blob/5.x/modules/geometry/src/ptsetreg.cpp>
- `matchTemplate` 的 `TM_CCOEFF_NORMED` 是均值中心化后的归一化互相关（NCC），对亮度/对比度线性变化不敏感，但默认不做旋转/尺度不变。来源：<https://github.com/opencv/opencv/blob/5.x/doc/tutorials/imgproc/histograms/template_matching/template_matching.markdown>、<https://github.com/opencv/opencv/blob/5.x/modules/imgproc/include/opencv2/imgproc.hpp>

**P0 实测后的历史决定（2026-12-21，100 queries / 全部 Top-8 候选）：**

1. **保留 2 点相似 RANSAC**。3 点仿射把 EXACT 召回从 86% 提到 87%，但引入 2 个假 EXACT（精确率 97.75%，误接受 0.28%）；4 点单应更差（精确率 79.05%，误接受 3.13%）；相似/仿射 MSAC 评分也没有收益。
2. **不采用 NCC 兜底原型**。64×64 梯度幅值 8 变体 NCC 原型 Top-1 仅 31%，真值 NCC 中位数 0.15、最佳负候选 0.216，正负不可分。
3. **当时落地的改进是融合器重训**：训练/评测改为真实运行时全部 Top-8 候选（1604 训练对 / 800 测试对），在零误接受约束下选出 `exactThreshold=0.90`、`similarThreshold=0.20`。
4. 所有候选仅采用文档中的数学定义，不引入 OpenCV/ONNX/GPU；P0 对照代码在 `RecognitionP0.java`，。

## 9. Context7 文档核对与对照实验（2026-12-24）

Context7 `/opencv/opencv` 恢复后，重新查询了 ORB、BFMatcher/ratio/symmetry、RANSAC 与 `estimateAffinePartial2D` 的文档和官方示例。此前该服务多次 `fetch failed`，本轮取得的结果如下。

### 9.1 文档结论

- **ORB 默认参数**：`ORB::create(nfeatures=500, scaleFactor=1.2f, nlevels=8, edgeThreshold=31, patchSize=31, fastThreshold=20)`；FAST 在金字塔上检测，一阶矩求方向，旋转 BRIEF 描述子（[OpenCV ORB Class Reference](https://docs.opencv.org/3.4.17/db/d95/classcv_1_1ORB.html)）。
- **关键点评分**：ORB 先以 FAST 找候选，再用 Harris 角点响应挑选 Top N；`scoreType` 默认 `HARRIS_SCORE`，也可选 `FAST_SCORE`（[OpenCV ORB tutorial](https://github.com/opencv/opencv/blob/5.x/doc/py_tutorials/py_features/py_orb/py_orb.markdown)）。
- **匹配器**：二值描述子应使用 `NORM_HAMMING`；`crossCheck=true` 只保留互为最佳匹配的点对，是 ratio test 的一致替代；SIFT 教程 ratio 取 `0.75`，ORB 示例用 `crossCheck=True`（[Feature Matching](https://docs.opencv.org/5.0/py_tutorials/py_features/py_matcher/py_matcher.html)）。
- **更稳的鲁棒匹配**：实时位姿估计教程的 `robustMatch` 对两个方向都做 ratio test，再做 symmetry test；它比单方向快速匹配慢但更稳。该示例的 RANSAC 参数为 `iterationsCount=500`、`reprojectionError=2.0`、`confidence=0.95`（[Real Time pose estimation](https://github.com/opencv/opencv/blob/5.x/doc/tutorials/calib3d/real_time_pose/real_time_pose.markdown)）。
- **相似变换**：`estimateAffinePartial2D` 用 2 点最小样本、4 DOF（平移+旋转+均匀缩放）、RANSAC/LMEDS，RANSAC 默认阈值为 3、置信度 0.99，并返回逐点 inlier mask（[ptsetreg.cpp](https://github.com/opencv/opencv/blob/5.x/modules/geometry/src/ptsetreg.cpp)）。
- **平面跟踪示例**：ORB/AKAZE 平面跟踪教程使用 `nn_match_ratio=0.8`、`ransac_thresh=2.5`，并用内点比例过滤（[AKAZE and ORB planar tracking](https://docs.opencv.org/3.3.0/dc/d16/tutorial_akaze_tracking.html)）；其统计量约为 1000+ 关键点、500 匹配、300+ 内点、内点比例 0.56–0.58，说明标准 ORB 场景也不要求全图覆盖。

### 9.2 与本实现的对应

- 本实现使用 256-bit Hamming、Lowe ratio 0.78（验证阶段）和 0.86（仅用于候选召回的局部票数），ratio 候选少于 10 时才加入互近邻回退；处于上述文档给出的常用范围。互近邻回退是为重复/几何纹样保留的补充，不替代 ratio。
- 两点相似变换与 `estimateAffinePartial2D` 的 4 DOF 一致；P0 已验证 3 点仿射/4 点单应会引入假 EXACT，因此仍不升级到透射变换。
- 关键点总数上限 500 与 ORB 默认 `nfeatures=500` 一致；本实现使用五尺度 1.0–0.31，而 ORB 默认是 8 层、每层 ×1.2（覆盖到约 0.28）。两者尺度覆盖接近，但本实现每层保留 100 个、总数 500，优先保证每层密度。
- 早期实现用 FAST 圆斑响应差作为网格内排序；按文档改为 **5×5 结构张量的 Harris 响应**（`scoreType=HARRIS_SCORE` 的对应实现）后，同一批评测的局部 Top-1 从 90% 提升到 95%，EXACT 从 85% 提升到 89%，`center38` Top-1 从 66% 提升到 86%，且错误 EXACT/负样本 EXACT 仍为 0。
- RANSAC 由固定 360 次改为：**至少 360 次、最多 800 次，按内点比例和置信度 0.995 自适应提前停止**，与文档中的 confidence 语义一致，0.995 比 `estimateAffinePartial2D` 默认 0.99 更严格。

### 9.3 同数据对照实验（200 局部查询 + 60 负样本）

| 试验 | Top-1 | 正确 EXACT | 错误 EXACT | 负样本 EXACT | 平均延迟 | 结论 |
| --- | ---: | ---: | ---: | ---: | ---: | --- |
| 五尺度基线 + 固定 360 次 RANSAC | 90% | 85% | 0 | 0/60 | 126.3ms | 基线 |
| 五尺度 + 自适应 RANSAC | 90% | 85% | 0 | 0/60 | 133.0ms | 指标不回退，保留，用于低内点比例的稳健性 |
| 五尺度 + 自适应 RANSAC + Harris 5×5 角点响应排序（采用，优化前延迟） | 95% | 89% | 0 | 0/60 | 137.0ms | Top-1 +5pp、EXACT +4pp、`center38` Top-1 66%→86%；采用，后续再做性能优化 |
| 始终启用互近邻 cross-check | 83% | 73% | 0 | 0/60 | 142.9ms | 明确回退，不采用；只在 ratio 候选 <10 时回退 |
| 七尺度 ORB（接近 1.2×、7 层；未加 Harris） | 91% | 84.5% | 1 | 0/60 | 196.5ms | 在未加 Harris 的基线上 `center38` Top-1 66%→76% 有收益，但整体 EXACT/错误 EXACT/延迟变差，不采用 |
| 六尺度（1.2×） | 83% | 76% | 0 | 0/60 | 191.9ms | 不采用 |

结论：文档核对支持 **Harris 角点响应排序**和 **置信度语义的 RANSAC**，两项已采用；文档也确认 ratio test/crossCheck 的适用边界，但“把更多层”或“始终 cross-check”在本项目数据上会回退，不采用。最终保留五尺度 500 关键点（Harris 排序）、ratio 优先/少量互近邻回退、自适应 RANSAC。

## 10. 性能与参数设计（2026-12-24）

### 10.1 设计目标与约束

- **效果优先的硬约束**：同源局部评测负样本 EXACT 0/60、正样本错误 EXACT 0；任何降延迟试验如果引入错误 EXACT 或明显降低 EXACT/召回，都不采用。
- **性能目标**：纯 Java、无 GPU、无额外推理服务；参考索引只在启动时构建并常驻内存，单请求只处理查询图与候选；热身后典型请求约 100ms 量级（本地开发机）。
- **内存/并发**：索引约 50 × 最多 500 个关键点描述子；无图片落盘、无数据库写；请求之间不共享可变识别状态。生产 2C2G 仍需要用真实目标机复测，不能把本地延迟当线上 SLA。

### 10.2 当前参数表

| 层 | 参数 | 值/规则 | 作用 |
| --- | --- | --- | --- |
| 归一化 | `NORM_EDGE` | 384px，允许放大低分辨率图 | 统一查询/参考特征尺度 |
| 关键点 | 金字塔 / 每层 / 总数 | 5 层 `1.0/0.75/0.56/0.42/0.31` / 100 / 500 | 覆盖缩放并限制内存与耗时 |
| 关键点评分 | FAST-9 + Harris | FAST 阈值 20；5×5 结构张量 Harris | 用可重复角点替换原始对比度排序 |
| 候选 | 全局 / 局部 Top | 各 Top-8，并集去重，最多约 16 个 | 全局整图与局部裁剪互补 |
| 局部投票 | 距离 / ratio / 最少票 | Hamming ≤70 / 0.86 / 3 票 | 只负责把候选送入验证 |
| 全局排序 | color / edge 权重 | 0.40 / 0.30；pHash 保留为融合特征 | pHash 对局部裁剪敏感，不主导排序 |
| 几何 | ORB 匹配 / RANSAC | 距离 ≤78、ratio 0.78；2 点相似、360–800 次、置信度 0.995、尺度 0.20–5.0 | 验证旋转、缩放、平移；拒绝重复纹理假匹配 |
| EXACT | 几何 / 局部支持 | 双向覆盖 ≥0.1875、inliers≥6、ratio≥0.25、距离/误差约束、localSupport≥8 | 防止局部小角落误报 EXACT |
| 输出 | 排序 / 数量 | 每条最多 1 个 EXACT；最多返回 3 条 | 降低用户误读与重复候选 |

### 10.3 已落地的性能优化

1. **FAST-9 位掩码环检测**：原实现对每个像素扫 32 次环形窗口；改为 bright/dark 两个 16 位掩码，用 `hasRun9` 的前缀位运算判断 9 个连续像素。检测条件与原来等价，不改变关键点集合的判定标准；JFR 显示热点从 `extractLevel` 的 FAST 环扫描大幅收敛。
2. **Harris 响应 O(1) 查询**：对每个金字塔层先建 `gx²/gy²/gx*gy` 的积分图，5×5 框和一次查表得到，替代每个 FAST 候选重复计算 25 个梯度。Harris 数值公式不变（`det - 0.04·trace²`）。
3. **自适应 RANSAC**：最少 360、最多 800 次，置信度 0.995；高内点比例时提前停止，低内点比例时保留更多采样，避免固定 360 次在难样本上“采样不够”。
4. **索引预热与无 IO 请求**：参考特征在 `ApiServlet.init` 的 `recognition-warmup` 后台构建；请求只做查询图归一化、局部投票/粗召回、候选验证与排序，不读数据库、不写磁盘。

### 10.4 性能—效果对照（同一组同源评测）

前两行是同一参数条件下的 A/B；其余为探索性试验，部分同时改变了候选数或归一化，延迟不能严格横向比较。

| 方案 | 局部 Top-1 / EXACT | 完整帧 Top-1 / EXACT | 完整帧 mean / p95 | 决策 |
| --- | --- | --- | --- | --- |
| Harris + 自适应 RANSAC（优化前） | 95% / 89% | 98% / 98% | 125.2ms / 185.5ms | 效果基线 |
| 归一化 320px（含 Top6 候选，探索） | 90.5% / 82.5% | 98% / 98% | 93.5ms / 146.0ms | 延迟下降但局部 EXACT 损失过大，不采用 |
| 归一化 352px（含 Top6 候选，探索） | 94% / 86.5%（错误 EXACT 1） | 98% / 98% | 107.8ms / 167.5ms | 错误 EXACT 与召回均变差，不采用 |
| 只按 FAST 网格内选点后再 Harris（非逐候选，探索） | 89.5% / 84%（错误 EXACT 1） | 98% / 98% | 146.2ms（局部） | 效果回退，不采用 |
| Top-6 + Top-6 候选（优化前，探索） | 95% / 89% | 98% / 98% | 120.2ms / 177.9ms | 指标不变但候选余量更小；最终保留 Top-8 以留召回余量 |
| **当前：Top-8 + 位掩码 FAST-9 + 积分图 Harris + 自适应 RANSAC** | **95% / 89%** | **98% / 98%** | **97.1ms / 158.4ms**（p50 93.4ms） | **采用** |

当前局部 200 queries 平均约 107.9ms；优化从 125.2ms 降到 97.1ms（约 -22%），同时局部与完整帧指标不回退、错误 EXACT/负样本 EXACT 仍为 0。延迟是开发机、热身后、离线读入已解码图片的测量；真实手机、弱网和 2 核生产机仍须独立验证。

## 11. 数学公式与实现对照

本节给出当前实现实际使用的数学定义，参数与 `OrbLite.java`、`PatternRecognitionService.java`、`assets/data/recognition-model.json` 对齐。这里的“公式”是实现说明，不是独立的统计显著性结论。

### 11.1 符号

| 符号 | 含义 |
| --- | --- |
| `I(x,y)` | 归一化后的灰度强度（0–255）；图像宽高为 `W,H` |
| `q_i`, `r_j` | 查询关键点、参考关键点的图像坐标 |
| `d_i` | 256-bit BRIEF 描述子（4 个 64-bit long） |
| `d_H(a,b)` | 两个 256-bit 描述子的 Hamming 距离 |
| `Q`, `C` | 查询图、候选参考图；`S_L` 为候选的局部票数 |
| `N_m`, `N_in` | ORB 匹配对数、RANSAC 内点数 |
| `c_ref`, `c_query` | 参考图/查询图 4×4 网格覆盖率 |
| `P` | 10 维逻辑回归融合分（不是概率校准后的准确率） |

### 11.2 归一化与关键点

```text
图像最长边归一化：
  scale = 384 / max(W0, H0)
  (W,H) = (round(W0·scale), round(H0·scale))
  （允许放大；放大不创造细节，只统一特征尺度）

五尺度金字塔：
  σ_l ∈ {1.0, 0.75, 0.56, 0.42, 0.31}
  I_l(x,y) = I(σ_l·x, σ_l·y)    （实际用双线性重采样）
  关键点坐标还原到基础尺度：q = q_l / σ_l

每层网格：
  cell = max(10, floor(min(W_l,H_l)/9))
  每个网格最多保留 1 个 Harris 响应最高的 FAST-9 候选；
  每层最多 100 个，整张图最多 500 个。
```

FAST-9 环检测（16 个半径 3 的环形像素）：

```text
B_i = 1  当 I(p_i) - I(x,y) > 20
D_i = 1  当 I(p_i) - I(x,y) < -20
若 B 或 D 中存在至少 9 个连续标记，则 (x,y) 是 FAST-9 候选。
```

Harris 5×5 响应（`k=0.04`）：

```text
Gx(x,y) = I(x+1,y) - I(x-1,y)
Gy(x,y) = I(x,y+1) - I(x,y-1)
Sxx = Σ_{dx,dy=-2..2} Gx(x+dx,y+dy)^2
Syy = Σ_{dx,dy=-2..2} Gy(x+dx,y+dy)^2
Sxy = Σ_{dx,dy=-2..2} Gx(x+dx,y+dy)·Gy(x+dx,y+dy)
R   = Sxx·Syy - Sxy^2 - 0.04·(Sxx+Syy)^2
score = max(0, R)
```

实现用 `Gx²`、`Gy²`、`GxGy` 的二维前缀和（积分图）使每个 5×5 窗口查询为常数时间：

```text
box_sum(x-2,y-2,x+2,y+2) = F[x2,y2] - F[x1,y2] - F[x2,y1] + F[x1,y1]
x2 = x+3, x1 = x-2, y2 = y+3, y1 = y-2
```

方向与描述子：

```text
θ(x,y) = atan2(m01, m10)
m10 = Σ_{dx^2+dy^2≤49} dx·(I(x+dx,y+dy) - 128)
m01 = Σ_{dx^2+dy^2≤49} dy·(I(x+dx,y+dy) - 128)

对 256 对固定半径 2.5–10 的采样点 p1_i,p2_i：
  p'_i = Rot(θ)·p_i + (x,y)
  bit_i = 1  当 I(p'1_i) < I(p'2_i)，否则 0
  d = Σ_{i=0}^{255} bit_i·2^i
```

### 11.3 Hamming、局部支持与全局召回

```text
d_H(a,b) = popcount(a0 XOR b0) + popcount(a1 XOR b1)
         + popcount(a2 XOR b2) + popcount(a3 XOR b3)
```

ORB 验证阶段的 Lowe ratio test（对查询描述子在候选参考中取最近两个距离 `d1≤d2`）：

```text
接受匹配  ⇔  d1 ≤ 78 且 d1 ≤ 0.78·d2
```

当 ratio 匹配少于 10 且参考关键点数 ≤512 时，额外加入互为最近邻的匹配（两方向最近距离均 ≤90）；所有匹配按距离排序后最多保留 160 对。

局部候选投票（只用于生成候选，不直接判定 EXACT）：

```text
对每个查询关键点 q_i，在每个参考 C 内取 d1,d2：
  接受  ⇔  d1 ≤ 70 且 d1 ≤ 0.86·d2

S_L(C) = 被至少一个查询关键点接受匹配的“不同参考关键点”数量
候选 = 全局 Top-8 ∪ 局部 S_L Top-8，去重后最多约 16 个
```

全局描述子：

```text
S_p = 1 - Hamming(h_query, h_ref)/63         （63-bit DCT pHash）
S_c = Σ_k min(C_query[k], C_ref[k])         （4×4×4 CIELAB 直方图交集）
S_e = max_{s=0..11} (Σ_i a_i·b_{(i+s) mod 12}) / (||a||·||b||)
                                              （12-bin 方向直方图，模 π）

融合特征中的旧召回分：
  R = 0.30·S_p + 0.40·S_c + 0.30·S_e

实际候选排序分（弱化 pHash）：
  R_rank = 0.40·S_c + 0.30·S_e
```

每个参考图预计算原图、90/180/270° 与镜像组合的 8 个粗变体；全局通道按 `R_rank` 取 Top-8。

### 11.4 几何验证：两点相似 RANSAC

查询点到参考点的相似变换为：

```text
[x_r]       [cosθ  -sinθ] [x_q]   [tx]
[y_r] = s · [sinθ   cosθ] [y_q] + [ty]

记 R(θ) = [[c,-sn],[sn,c]]，c²+sn²=1，s>0。
```

两点最小样本估计：

```text
dq = ||q_b - q_a||₂,   dr = ||r_b - r_a||₂
s  = dr / dq
c  = (dq_x·dr_x + dq_y·dr_y) / dq²
sn = (dq_x·dr_y - dq_y·dr_x) / dq²
s  = hypot(c,sn),  c = c/s, sn = sn/s
tx = r_a.x - s·(c·q_a.x - sn·q_a.y)
ty = r_a.y - s·(sn·q_a.x + c·q_a.y)

约束：dq ≥ 12·max(1, max(QW,QH)/256)
      0.20 ≤ s ≤ 5.0
```

重投影与内点：

```text
τ = 5.5·max(1, max(RW,RH)/256)
e_i = || s·R(θ)·q_i + t - r_i ||₂
内点 ⇔ e_i ≤ τ
```

置信度驱动的 RANSAC 迭代：

```text
w = N_in / N_m
p = 0.995
N_req = ceil(log(1-p) / log(1 - w²))       （2 点最小样本）
T ← min(T, max(360, N_req)),  T 初值 800
```

当 `w` 接近 1 时取最小 `N_req=0`，仍保留最少 360 次；若 `w≤0.001` 保持最大 800 次。最后对精化后的内点做两轮中心化最小二乘：

```text
q' = q - mean(q), r' = r - mean(r)
a = Σ(q'_x·r'_x + q'_y·r'_y)
b = Σ(q'_x·r'_y - q'_y·r'_x)
D = Σ(q'_x² + q'_y²)
c = a/D, sn = b/D, s = hypot(c,sn)
c = c/s, sn = sn/s
tx = mean(r)_x - s·(c·mean(q)_x - sn·mean(q)_y)
ty = mean(r)_y - s·(sn·mean(q)_x + c·mean(q)_y)
```

验证统计：

```text
inlierRatio = N_in / N_m
c_ref  = |参考 4×4 网格中被内点覆盖的格子| / 16
c_query = |查询 4×4 网格中被内点覆盖的格子| / 16
meanError = (1/N_in)·Σ_{内点} e_i
meanDistance = (1/N_in)·Σ_{内点} d_H(i)
```

内点外接框归一化坐标：

```text
x = min(q_x)/QW,  y = min(q_y)/QH
width  = (max(q_x)-min(q_x))/QW
height = (max(q_y)-min(q_y))/QH
area   = width·height
```

### 11.5 融合模型与判定

10 维特征向量（与 `pairVector` 一致）：

```text
x = [
  R, S_p, S_c, S_e,
  min(1, N_in/15),
  inlierRatio,
  min(1, c_ref/0.35),
  valid ? exp(-meanError/5) : 0,
  min(1, N_m/40),
  (valid && N_in≥6 && inlierRatio≥0.25 && c_ref≥0.0625) ? 1 : 0
]
```

融合分：

```text
P = σ(wᵀx + b) = 1 / (1 + exp(-(wᵀx + b)))
```

`w,b` 从 `src/main/webapp/assets/data/recognition-model.json` 读取；无模型文件时使用代码中的确定性权重和 `bias=-3.55`。当前权重文件是 10 维逻辑回归，阈值 `exactThreshold=0.90`、`similarThreshold=0.20`、`minInliers=6`、`minInlierRatio=0.25`、`minCoverage=0.0625`。

判定条件（使用上述变量）：

```text
G_gate = valid ∧ N_in≥6 ∧ inlierRatio≥0.25
         ∧ (c_ref≥0.0625 ∨ c_query≥0.0625)

G_strong = valid ∧ N_in≥6 ∧ inlierRatio≥0.25
           ∧ meanError≤4.5 ∧ meanDistance≤55
           ∧ (c_ref≥0.125 ∨ c_query≥0.125)

G_exact = G_strong ∧ c_ref≥0.1875 ∧ c_query≥0.1875

EXACT ⇔ G_exact ∧ S_L≥8
         ∧ (P≥0.90 ∨ S_L≥12 ∨ N_in≥8)
```

若多个候选同时满足 EXACT，定义候选质量：

```text
Q_quality = N_in + 0.15·S_L + 4·P
```

只保留 `argmax Q_quality` 为 EXACT；其余候选降级为 SIMILAR，并记录 `demotedFromExact=true`。

非 EXACT 分支：

```text
若 ¬G_gate：
    R ≥ 0.74 → SIMILAR；否则 UNKNOWN
否则：
    P≥0.90 → SIMILAR
    P≥0.20 或 R≥0.68 → SIMILAR
    G_strong → SIMILAR
    否则 UNKNOWN
```

局部匹配提示使用单独的标记条件：

```text
matchMode = local  ⇔ S_L≥8 ∧ G_exact   （与 EXACT 的几何/局部支持前置条件一致；不再额外要求 N_in≥8 或 S_L≥12）
```

当结果为 EXACT 且 `c_ref<0.60 ∨ c_query<0.60 ∨ area<0.50` 时，Java 结果卡显示局部特征匹配提示（提示只取决于 EXACT 与覆盖/面积阈值，不再被更窄的 `matchMode=local` 条件漏掉；极端低覆盖 EXACT 也会提示）；最终结果最多返回 3 条，EXACT 优先、同关系按 `P` 降序。

### 11.6 复杂度

设查询关键点数 `N_q≤500`，第 `c` 个参考关键点数 `N_r,c≤500`，候选数为 `C≤16`，匹配对数为 `M≤160`，RANSAC 采样数为 `T≤800`：

```text
局部候选投票：O(Σ_c N_q·N_r,c) ≤ 50·500·500 = 12.5×10^6 次 Hamming 比较
全局召回：O(50·8·(64 + 12²)) 量级
候选验证：O(C·(N_q·N_r + T·M))，其中 C≤16、T≤800、M≤160
```

参考关键点、粗描述子和融合模型只在启动/预热时构建；每个请求只准备查询图、扫描索引并验证候选。当前实现不在请求中写数据库、写磁盘或调用外部视觉服务。

## 12. 固定角度图标快速通道（icon）

`PatternRecognitionService.fastRecognize` 提供独立的固定角度快速通道，现有拍照/局部检索链路保持不变；`/api/recognize` 的 `mode` 为 `auto`（默认）或 `icon` 时先尝试该通道，不确定则回退完整链路，`photo` 强制完整链路。快速通道只使用原方向参考变体，不构造 ORB 关键点、不扫描局部描述子、不执行 RANSAC。

```text
S_p  = 1 - Hamming(pHash_query, pHash_ref) / 63
S_dh = 1 - Hamming(dHash_query, dHash_ref) / 64
S_c  = 颜色直方图交集（4×4×4 Lab）
S_e  = 12-bin 方向直方图循环余弦相似度

P_fast = 0.35·S_p + 0.25·S_dh + 0.25·S_c + 0.15·S_e

快速返回 EXACT 的条件：
  P_fast ≥ 0.88
  P_fast - secondBest ≥ 0.08
  S_p ≥ 0.82, S_dh ≥ 0.65, S_c ≥ 0.85
```

不满足条件返回 `null`，由调用方回退完整链路；因此颜色不同但形状相似的图标不会仅凭灰度/哈希得到快速 EXACT。`evidence` 标记 `fastPath=true`、`matchMode:"icon"`、`model:"fast-icon-v1"`，顶层 `engine` 为 `icon-fast-v1`。本机开发机热身后纯快速特征匹配（不含 HTTP 和图片解码）约 **1.15ms**；这是快速通道指标，不代表完整 photo 链路（仍约 68–76ms，不含解码）。
