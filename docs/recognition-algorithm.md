# 纹样识别算法设计

> 状态：算法设计，不是已实现能力。当前线上仍是 9×8 dHash 的演示实现，识别结果不能作为纹样认定依据。
>
> 文中“27 枚参考素材”是当时的设计样本规模；当前活动素材数量与准入状态以 [TASKS.md](../TASKS.md) 和 [活动素材范围](active-asset-scope-20261211.md) 为准。实现前需按最新素材重新评估，不把旧规模当作训练结论。

## 1. 目标与边界

### 目标

用户上传一张纹样照片或扫描图，系统回答：

1. 它是否与本站某枚**已核验纹样原件**存在强对应关系？
2. 如果没有强对应，是否只是**形态相近**，可提供参考？
3. 如果证据不足，明确拒识，不硬凑一个结果。

### 不目标

- 不从照片推断民族、地域、针法、年代或文化寓意。
- 不把“相似”说成“同一件原件”。
- 不把现代插画、生成图或 AI 图认定为传统纹样。
- 不在未评测前宣称准确率。

## 2. 为什么不能继续用单 hash

当前实现：

```text
9×8 灰度 dHash → 64 位 → Hamming 距离 ≤ 14
```

问题：

- 只对近重复图片有效，对拍照角度、缩放、旋转、光照、背景、裁剪都不稳定。
- 64 位信息量太低，不同纹样容易碰撞。
- 无法区分“同一原件”和“同题材相似图案”。
- Java ImageIO 默认不读 WebP，用户上传 WebP 会直接无结果。
- 没有拒识阈值，容易给出看似有依据的错误结果。

## 3. 总体方案：检索 + 几何验证 + 拒识

```mermaid
flowchart LR
  U[用户图片] --> P[预处理/归一化]
  P --> F1[轻量描述子<br/>pHash / 颜色 / 形状]
  F1 --> C[候选 Top-K]
  C --> F2[ORB 特征 + RANSAC 单应]
  F2 --> S[分数融合]
  S --> D{判定}
  D -->|强几何对应| E[EXACT 原件强对应]
  D -->|形态相近| S2[SIMILAR 相似参考]
  D -->|证据不足| N[UNKNOWN 拒识]
```

核心思想：

1. **先用便宜特征缩小范围**，避免对全部图做重匹配。
2. **再用几何验证确认**，解决旋转、缩放、拍照角度和局部遮挡。
3. **最终必须允许拒识**，不把 top-1 当答案。

## 4. 离线索引

对每个已核验素材，预计算并保存：

```text
ref_id
asset_id
variant_type       ORIGINAL / ROT90 / FLIP / SCALE / BRIGHTNESS
width, height
phash_64
color_hist_lab     4×4×4
hu_moments         7 维
edge_hist          方向直方图
orb_keypoints      x, y, scale, angle
orb_descriptors    256-bit binary
mask / ROI
source_id
license
```

### 为什么要多变体

每个纹样生成少量确定性变体，而不是无限增强：

- 90° / 180° / 270° 旋转
- 水平镜像
- 0.6× / 1.0× / 1.6× 缩放
- 轻微亮度变化
- 轻度 JPEG 压缩

变体用于提高检索召回，**最终结果仍归并到同一个 asset_id**，不能把变体当成新纹样。

### 存储

- 27 个素材规模不需要向量数据库。
- 描述子可存 MySQL BLOB 或服务端二进制索引文件。
- 启动时加载到内存；单机 2C2G 足够。
- 不保存用户上传原图，除非用户明确同意用于改进。

## 5. 在线流程

### 5.1 预处理

1. 校验 MIME、文件头、像素上限（例如 20MP）和文件上限（5MB）。
2. 读取 EXIF 方向并旋转。
3. 透明背景合成到中性色，避免 alpha 影响灰度。
4. 最长边缩放到 1024px，保留比例。
5. 生成两个视图：
   - 全图：保留背景，用于 ORB。
   - 中心/显著性裁剪：用于颜色、形状、hash。
6. 统一转为 sRGB。
7. WebP 必须由服务端支持，或在浏览器先转 PNG/JPEG；不能让 WebP 静默失败。

### 5.2 第一层：候选召回

对每个参考变体计算：

- **pHash**：DCT 低频，抗轻微压缩和亮度
- **颜色直方图**：Lab 空间 4×4×4，卡方距离
- **Hu 矩**：旋转/缩放不敏感的轮廓形状
- **边缘方向直方图**：纹理走向

融合召回分：

```text
recall =
  0.30 * phashSim
+ 0.25 * colorSim
+ 0.20 * shapeSim
+ 0.25 * edgeSim
```

取 Top 8–12 个 asset_id 进入几何验证。这里只负责“不漏”，不负责最终认定。

### 5.3 第二层：ORB + RANSAC 几何验证

对候选的每个变体：

1. ORB 提取关键点和 256-bit 描述子。
2. 汉明距离 + Lowe ratio test 初筛匹配。
3. RANSAC 估计单应矩阵 H。
4. 计算：
   - `inliers`：内点数
   - `inlierRatio`：内点 / 初始匹配
   - `reprojectionError`：重投影误差
   - `coverage`：匹配点覆盖参考图的比例
5. 若 H 不合法（自交、极端缩放、超出边界），直接判失败。

关键点匹配的价值：

- 旋转、缩放、透视、局部遮挡下仍能形成稳定对应。
- 可以输出匹配区域，让用户看到“系统到底对上了哪里”，而不是黑盒分数。

### 5.4 可选第三层：深度嵌入

只有在基线评测证明不足时才引入：

- MobileNetV3-Small / CLIP 类模型生成归一化 embedding。
- 余弦相似度只作为**召回或相似参考**，不能单独认定原件。
- 2C2G 上必须限制并发和模型内存；不能同时加载多个大模型。
- 27 个参考样本不足以训练新模型，只能使用预训练特征；不做虚假“训练识别模型”。

## 6. 判定规则

不要只返回一个百分数。返回**关系类型 + 证据**：

### EXACT：强对应

建议初始门槛（需用评测集校准，不是最终真值）：

```text
inliers >= 18
inlierRatio >= 0.35
coverage >= 0.12
homography 合法
颜色/形状分不低于候选基线
```

输出：

> 与图鉴中的《xxx》存在强几何对应，可能是同一原件的照片或裁切。仍需人工核对原件来源。

### SIMILAR：形态相近

```text
没有通过 EXACT
但 recall >= 0.62
```

输出：

> 形态上与《xxx》相近，但不能据此认定为同一原件，也不能推断民族、地域或寓意。

### UNKNOWN：拒识

```text
recall < 0.62 或没有候选通过最低证据线
```

输出：

> 没有足够接近的图鉴记录。请换一张主体更完整、少反光、少背景干扰的照片。

### 不输出

- 不输出“识别准确率 98%”。
- 不输出没有校准的伪置信度。
- 不把 top-1 强行包装成答案。

## 7. 多候选结果

最多返回 3 条，每条包含：

```json
{
  "assetId": "minhe-apron-peony-medallion",
  "patternId": "19",
  "name": "围腰牡丹团花",
  "relation": "EXACT",
  "evidence": {
    "inliers": 27,
    "inlierRatio": 0.41,
    "coverage": 0.18,
    "phashDistance": 18
  },
  "matchedRegion": [[x1,y1],[x2,y2],[x3,y3],[x4,y4]],
  "sourceIds": ["H05"],
  "warning": "图像观察，待人工核验"
}
```

`matchedRegion` 用于前端在用户图上画出对应区域。没有几何验证时不得返回伪造框。

## 8. Java 技术选型

优先级从低依赖到高能力：

| 能力 | 方案 |
| --- | --- |
| 图片解码/缩放/EXIF | ImageIO + metadata-extractor + 自写缩放 |
| WebP | TwelveMonkeys ImageIO WebP 插件，或浏览器先转 PNG |
| ORB/描述子/单应 | BoofCV（纯 Java，避免 native OpenCV 部署复杂度） |
| 颜色/形状 | 自写 Lab 直方图、Hu 矩、边缘方向 |
| 深度模型（可选） | ONNX Runtime Java + 预训练 MobileNetV3；评测通过后再接 |

不把版本号写死；实施前按仓库锁定版本并跑兼容测试。

## 9. 性能与 2C2G

- 参考素材 27 个，每个 5–8 个变体，总量约 200 个描述子集。
- 候选召回只比较轻量特征，ORB 只跑 Top 8。
- 单次识别限制最长 1024px，避免大图 OOM。
- 全局识别并发建议 1–2；超限返回 429，不排队拖垮 Tomcat。
- 参考描述子启动时缓存；不每次请求重算。
- 超时 3–5 秒；失败返回明确错误，不返回假结果。
- 不使用大模型逐请求推理作为默认路径。

## 10. 鲁棒性

- WebP/JPEG/PNG 均有明确支持或明确拒绝，不静默空结果。
- EXIF 旋转、透明图、灰度图、超大图、损坏文件都有测试。
- 识别服务不可用时，页面保留“直接查阅图鉴”，不阻塞浏览。
- 用户重复上传时做请求级限流。
- 不把上传文件写入 webroot；临时文件请求结束即清理。
- 任何结果都标注“视觉观察，待核验”。

## 11. 评测集与验收

### 正样本

27 枚素材分别生成：

- 旋转 ±15°、90°/180°/270°
- 缩放 0.6–1.8
- 裁剪 10–30%
- 亮度/对比度变化
- JPEG 压缩
- 带布料/器物背景的合成照片

### 负样本

- 其他纹样
- 现代花卉插画
- AI 生成图
- 纯色/纹理/文字图片
- 相近题材但不同构图

### 指标

- Top-1 / Top-3 召回
- EXACT 精确率/召回率
- 误接受率（负样本被当作 EXACT）
- 拒识率
- p95 延迟
- 2C2G 峰值内存

### 建议验收线

- 正样本 Top-3 召回 ≥ 90%
- 负样本 EXACT 误接受率 ≤ 2%
- p95 单次识别 ≤ 1.5s（不含网络）
- 现代插画应返回 SIMILAR 或 UNKNOWN，不能伪造原件对应

未跑完评测前，只能写“算法设计中”，不能写“识别准确”。

## 12. 隐私与文案

当前页面写“原图不离开浏览器”。如果改为服务端 ORB，必须二选一：

1. **只上传归一化缩略图**（例如 512px，请求后删除），并更新隐私说明；
2. **完全客户端提取描述子**，服务端只收描述子；实现复杂度和兼容性更高。

不能一边上传原图，一边继续写“原图不离开浏览器”。

## 13. 实施顺序

1. 修 WebP/EXIF/尺寸归一化，先让现有测试图能稳定进入算法。
2. 建立离线描述子索引（pHash、颜色、Hu、边缘）。
3. 用 Top-K 召回替换单一全局 Hamming。
4. 接 BoofCV ORB + RANSAC，输出 inliers 和匹配区域。
5. 加 EXACT/SIMILAR/UNKNOWN 判定与拒识。
6. 建立评测集，校准阈值。
7. 评测证明不足后，再评估深度 embedding。
8. 最后才考虑视觉模型和大模型解释，不把识别和解释混为一谈。


## 14. 神经网络取舍（Context7 核验）

### 结论

**首版不训练神经网络。** 27 枚参考素材不足以训练身份识别模型；从零训练只会过拟合，无法证明对真实照片有效。首版先用经典特征 + 几何验证，把可解释性和资源占用控制住。

### 三种路线的比较

| 路线 | 2C2G 压力 | 适合任务 | 不适合 |
| --- | --- | --- | --- |
| pHash/颜色/Hu + ORB/RANSAC | 低；纯 CPU，参考描述子可预计算 | 同一原件的旋转/缩放/拍照/局部遮挡 | 跨风格语义相似 |
| 预训练 MobileNetV3/CLIP embedding（ONNX） | 中；额外模型和 native 运行时，CPU 推理 | 候选重排、相似纹样 | 单独认定“同一原件” |
| 自己训练分类/识别模型 | 高且有数据风险 | 有大量标注、类别明确的任务 | 27 张图、无负样本、文化认定 |

### 库的事实核验

- **BoofCV**：纯 Java 计算机视觉库，提供 `FactoryMultiViewRobust.homographyRansac`，可直接做单应 RANSAC；适合避免 native OpenCV 部署复杂度。来源：[BoofCV FactoryMultiViewRobust](https://github.com/lessthanoptimal/boofcv/blob/SNAPSHOT/main/boofcv-geo/src/main/java/boofcv/factory/geo/FactoryMultiViewRobust.java)。
- **OpenCV Java**：能力成熟，但需要 native 运行库；OpenCV 5 的 Java `findHomography` 位于 `org.opencv.geometry.Geometry`，4.x 则在 calib3d。来源：[OpenCV Java GeometryTest](https://github.com/opencv/opencv/blob/5.x/modules/geometry/misc/java/test/GeometryTest.java)。
- **ONNX Runtime Java**：有 `OrtEnvironment`、`OrtSession`、`OnnxTensor` 的完整 Java 推理路径，可部署预训练模型；但会增加 native 库和内存，必须单独做 2C2G 压测。来源：[ONNX Runtime Java inference example](https://github.com/microsoft/onnxruntime/blob/main/java/src/test/java/ai/onnxruntime/InferenceTest.java)。

### 推荐路线

1. **P0**：BoofCV ORB/RANSAC + pHash/颜色/Hu；不加载神经网络。
2. **P1**：如果评测显示 Top-3 召回不足，再引入**预训练** MobileNetV3-Small/CLIP embedding，仅做候选重排，不单独认定原件。
3. **P2**：只有获得数百枚以上、按原件分组的标注数据后，才考虑微调；不从零训练，不把 27 张图的增强结果当训练集。
4. 神经网络必须 lazy load、限并发、设内存上限；默认路径仍走经典算法，避免 2C2G 被模型拖垮。
