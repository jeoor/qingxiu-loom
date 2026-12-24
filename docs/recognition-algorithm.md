# 纹样识别算法设计

> 状态：**已实现全局 + 局部双通道识别（2026-12-24）**。候选来自“整图颜色/方向描述子 Top-8”与“全库 ORB-lite 描述子局部投票 Top-8”的并集；局部查询不再要求整枚花纹都在画面内。ORB-lite 升级为五尺度、最多 500 个关键点；EXACT 增加局部支持与双向覆盖门槛，且每条查询最多只有一个 EXACT。历史 2026-12-21 P0 数据在三尺度整图基线上得出，只作对照。
> 实际链路是“候选召回 + ORB-lite/RANSAC + 轻量逻辑回归 + 几何/局部支持门槛”，不是深度视觉模型；结果只作为图鉴比对线索，不能单独认定原件、民族、地域或寓意。
> 素材范围以 [TASKS.md](../TASKS.md) 与 [来源清单](heritage-sources.md) 为准；当前索引使用 50 枚已核验素材（`media-manifest.json` 的 gallery）。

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

## 4. 轻量模型：做什么、不做什么

- 不是 50 类分类 CNN；样本只有 50 枚，训练大模型不现实且容易过拟合。
- 训练的是**候选对融合/拒识逻辑回归**：输入 10 维证据特征，输出“同一素材”的概率。输入特征包括 recall、pHash、颜色、方向、inliers、inlierRatio、coverage、重投影质量、matches、geomValid。
- 现有权重文件仍是 2026-12-21 训练的 `logistic-fusion-v1`（1604 训练对 / 800 测试对），本轮没有重训。局部通道、五尺度关键点和更严格的几何门槛在运行时叠加；阈值仍由 `recognition-model.json` 给出（`exactThreshold=0.90`、`similarThreshold=0.20`）。
- 离线训练器 `RecognitionTrainer` 对每枚素材做 6 个确定性增强（JPEG、裁切、缩放、旋转 ±8–14°/90°、亮度），前 4 个训练、后 2 个测试；训练和评测都使用当时运行时的 Top-8 候选。该记录与权重留档在 [识别评测记录](recognition-evaluation.md)，作为历史基线，不冒充 2026-12-24 之后的新模型。
- 在线推理：10 次乘加 + sigmoid；无 GPU、无 ONNX、无外部推理服务。

## 5. 判定与输出

- `EXACT`：存在强几何对应（并且通过局部支持/双向覆盖约束），可能是同一素材的照片或局部裁切；仍需人工核对原件；不能据此认定民族/地域/寓意。
- `SIMILAR`：召回相近，但几何或局部证据不足；只作参考。
- `UNKNOWN`：不返回匹配。
- 响应字段：`matches[]`（id/name/category/project/description/image/region/sourceIds/DNA + `relation` + `confidence` + `evidence`）、`relation`、`engine`（`local+global+orb-lite+fusion-v1` 或 `legacy-dhash`）。
- `evidence` 新增/包含：`localSupport`、`queryCoverage`、`meanDistance`、`matchedQueryRegion`、`matchedReferenceRegion`，以及原有的 `matches/inliers/inlierRatio/coverage/meanError/geomValid/modelScore/model`。区域字段为 `{x,y,width,height,area}`（按关键点范围归一化）。被同查询淘汰的次级 EXACT 会带 `demotedFromExact=true` 并以 SIMILAR 返回。局部 EXACT 且参考覆盖/查询覆盖低于 60% 或匹配外接框面积低于 50% 时，结果卡提示“局部特征匹配：画面只包含纹样的一部分”。
- 不返回 `matchedRegion` 四边形，也不在原图上画框；不输出未校准的“准确率”。

## 6. 评测摘要（2026-12-24）

详见 [识别评测记录](recognition-evaluation.md)。当前有三组评测，均不是独立手机实拍集：

- **完整帧 held-out（`RecognitionRuntimeEval`，100 queries；50 gallery 各 2 个增强：缩放/裁切/压暗与 90° 旋转）**：Top-1 **98%**、Top-3 **98%**、正确 EXACT **98%**、错误 EXACT **0**；本地热身后 mean 97.1ms、p50 93.4ms、p95 158.4ms（测试机 JDK/Tomcat 同机，不能外推服务器性能）。
- **局部裁剪（`RecognitionPartialEval`，200 queries；50 gallery × {center52、center38、tilted55、small55}）**：Top-1 **95%**、Top-3 **95%**、EXACT **89%**、错误 EXACT **0**；30 张未收录论文图版的 60 个局部裁剪负样本中任何 EXACT **0/60**。其中 center52 98%/94%、center38 86%/68%、tilted55 98%/96%、small55 98%/98%（Top-1/正确 EXACT）。center38 仍是最难场景。
- **论文真实照片（`RecognitionPaperEval.java`）**：16 个真实取样区域裁切 Top-1/Top-3/EXACT 均 **16/16**、错误 EXACT 0；29 张整页图版 Top-1 **11/29**、正确 EXACT **10/29**、错误 EXACT 0；30 张未收录图版负样本任何 EXACT **0/30**（7/30 仅 SIMILAR、23/30 全 UNKNOWN）。

之前的 2026-12-21 三尺度整图基线（Top-1 94%、EXACT 召回 86%、负候选误接受 0/703）保留在评测记录中作历史对照；本轮改动后不应再把它当作当前指标。

## 7. 与早期设计的差异与后续

早期设计文档中的若干目标**尚未实现**，不要当成已有能力：

- 没有 BoofCV/OpenCV；当前是纯 Java 自研 ORB-lite + **2 点相似变换** RANSAC；3 点仿射/4 点单应在 P0 中实测会引入误接受（见 §8），因此没有采用，强透视仍不在支持范围。
- 没有深度 embedding/CLIP/MobileNet；没有前端匹配框/区域可视化；没有独立实拍评测集。
- 参考索引仍以 gallery 图为主；未做多变体 ORB 索引（旋转/缩放由多尺度金字塔与粗变体覆盖）。
- 后续可再加：独立手机实拍评测集、候选区域可视化、局部匹配框与裁剪建议、pHash 分桶索引（素材规模明显增大时）；去 pHash 与强透视支持需独立数据复验后再决定。

2026-12-24 的重点是把“必须整个花纹在镜头内”的全局召回限制拆掉：新增局部描述子全库投票、五尺度关键点、统一 384px 归一化、Harris 关键点评分和单 EXACT 竞争规则。在 `center52`、`tilted55`、`small55` 上 Top-1 均达到 98%，但 `center38`（只保留约 38% 宽度/高度的中心区域）仍只有 86% Top-1；低分辨率真实取样（部分仅 110×150）和高度重复几何纹样是剩余短板。

## 8. 外部算法对照与历史 P0 数据（2026-12-21）

经 Context7 核对 OpenCV 的 ORB/2-NN ratio test/RANSAC 教程与 scikit-learn 指标定义（链接见 [评测记录](recognition-evaluation.md)）：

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
4. 所有候选仅采用文档中的数学定义，不引入 OpenCV/ONNX/GPU；P0 对照代码在 `RecognitionP0.java`，完整数据见 [评测记录](recognition-evaluation.md) 历史章节。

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
