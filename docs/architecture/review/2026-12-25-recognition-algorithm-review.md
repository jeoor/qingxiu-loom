# 纹样识别算法审查：与单样本图标方案的差距

日期：2026-12-25
审查对象：`PatternRecognitionService`、`OrbLite`、`ApiServlet` 的 `/api/recognize`、`CapacityFilter`、`recognition-model.json`
参考约束：用户给出的“50 类 × 每类 1 张标准样本 × 固定角度 × 单次 < 5ms × 2 核 2G × 防 OOM × C++/JNI 热部署隔离”方案

> 方法：静态阅读 + 仓库已有评测记录。本轮没有重新跑评测，也没有实际构造压缩炸弹；文中的内存数字是按代码数组尺寸估算的量级，不是实测值。

## 0. 结论

1. **当前算法不是“固定角度图标 one-shot 识别”，而是“拍照/局部纹样检索”。** 它解决的是旋转、缩放、背景干扰和画面只含部分纹样的问题，能力边界比提示词里的图标场景宽得多，代价是复杂度与延迟高一个量级。
2. **对照提示词的硬指标，有 3 个 P0 不达标：**
   - 解码前不校验尺寸：`ImageIO.read` 先完整解码，之后才检查 2048×2048，存在压缩炸弹 OOM 风险；
   - 5ms 目标不成立：当前热身后 mean 97.1ms / p95 158.4ms，且这个数字还不含图片解码；
   - 识别接口没有独立并发与超时控制：全 `/api/*` 共享 48 个许可，2 核 2G 下可能被识别请求拖垮。
3. **不建议用提示词的 60% 哈希 + 40% 4×4 颜色方案整体替换当前链路。** 在局部裁剪、旋转和真实照片上会明显退化。正确做法是“双通道分级”：固定角度/整图走廉价快速通道，不确定时再进入现有 ORB-lite 链路。
4. **也不建议为了 5ms 把整条 ORB-lite 链路翻译成 C++。** 候选召回本身就是 50 × 500 × 500 = 12.5M 次 256-bit Hamming 比较，这是算法成本，不是语言成本；即使换成 C++ 也到不了 5ms。JNI 只值得用于“前置信息校验 + 解码 + 64×64 + 哈希 + 颜色”的快速通道。
5. 当前链路在它自己的场景里是有证据、工程化较好的：同源完整帧 Top-1 98%、局部 Top-1 95%、错误 EXACT 0，且有目录版本缓存、诊断快照和失败可见性。审查意见是“定位与硬约束不匹配”，不是“算法写得差”。

## 1. 当前算法事实基线

### 1.1 链路

```text
浏览器压缩：最长边 384px JPEG（纸色底 #F7F5EF）
  → 服务端 ImageIO 解码 BufferedImage
  → 归一化到最长边 384px，灰度 + 5 级尺度金字塔
  → 每级 FAST-9 + 5×5 Harris 排序，每层 100 个、总共 500 个关键点
  → 旋转 256-bit BRIEF 描述子

召回（两路取并集）：
  A. 全局：8 个旋转/镜像粗变体；63-bit DCT pHash + 4×4×4 Lab 直方图 + 12-bin 方向直方图
     排序分 = 0.40·color + 0.30·edge，取 Top-8
  B. 局部：查询关键点扫描 50 个参考的全部关键点，Hamming ≤ 70 且 ratio ≤ 0.86
     每参考关键点最多一票，取 Top-8（至少 3 票）

验证：最多约 16 个候选
  → 最近邻 + Lowe ratio 0.78（必要时互近邻回退）
  → 两点 RANSAC 相似变换（360–800 次，置信度 0.995 自适应）
  → 10 维逻辑回归融合
  → 通用门槛：geomValid / inliers ≥ 6 / ratio ≥ 0.25 / 双向覆盖 ≥ 0.1875 ...
  → EXACT 还要求 localSupport ≥ 8，且 score ≥ 0.90 或 localSupport ≥ 12 或 inliers ≥ 8
  → 每条查询最多一个 EXACT，返回最多 3 条
```

对应实现：`src/main/java/cn/qingxiu/service/PatternRecognitionService.java`、`OrbLite.java`；设计说明见 [识别算法](../../recognition-algorithm.md)。

### 1.2 已有评测数字

全部来自 `TASKS.md` 与 [识别算法 §10](../../recognition-algorithm.md#10-性能与参数设计2026-12-24)：
| 指标 | 数值 | 备注 |
| --- | ---: | --- |
| 完整帧 100 queries Top-1 | 98% | 同源增强，held-out |
| 局部裁剪 200 queries Top-1 | 95% | center52/center38/tilted55/small55 |
| 错误 EXACT（完整帧/局部） | 0 / 0 | 同样本集 |
| 未收录图版负样本 EXACT | 0/60 | 同源图版 |
| 完整帧延迟 mean / p50 / p95 | 97.1 / 93.4 / 158.4 ms | 热身后，**不含解码** |
| 局部延迟平均 | 107.9 ms | 同上 |

复杂度（来自设计文档 §11.6）：

```text
局部候选投票： O(Σ_c N_q·N_r,c) ≤ 50·500·500 = 12.5×10^6 次 Hamming
候选验证：     O(C·(N_q·N_r + T·M))，C≤16、T≤800、M≤160
```

### 1.3 当前已有的保护

- 请求体 `readNBytes(220KB+1)`，压缩图上限 180KB；
- 识别目录启动时后台预热，索引以目录内容 hash 为版本；
- 索引/模型失败进入日志、`/api/health` 和识别响应；
- 没有 native 库，因此**目前不存在** `UnsatisfiedLinkError` 热部署问题，也不存在 native 内存泄漏；
- 识别不落盘、不写库、不调用外部视觉服务。

## 2. 与提示词逐项对照

| 约束 | 提示词目标 | 当前实现 | 判定 |
| --- | --- | --- | --- |
| 图像解码/缩放/特征 | C++ + stb，绕开 Java 堆 | Java `ImageIO` + `Graphics2D` + 纯 Java ORB | 不满足（且不是当前第一优先级） |
| 防恶意大图 | `stbi_info_from_memory` 解码前校验，>2048×2048 拒绝 | 解码完成后才检查 2048×2048 | **不满足（P0）** |
| 单样本、50 类 | 支持 | 支持；50 枚 gallery | 满足 |
| 新增类别不重训 | 支持，最好有热刷新 | 融合器是成对分类，不用重训；但目录缓存在 `ServletContext`，需重载 WAR，且无 HTTP 刷新入口 | 部分 |
| 特征融合 | 64-bit hash 60% + 4×4 颜色 40% | pHash + 全局 Lab + 方向 + 256-bit BRIEF + RANSAC + 逻辑回归 | 超出目标场景；颜色没有空间网格 |
| 单次耗时 | < 5ms | 97.1ms mean / 158.4ms p95，不含解码 | **不满足（P0）** |
| 内存安全 | RAII、拒绝内存炸弹、2G 稳定 | 纯堆内存；每请求约 10MB 临时数组；无识别专用限流 | **不满足风险（P0）** |
| 并发限流 | `Semaphore(4)` + 500ms 超时 + 429 | 全 `/api/*` 共享 `Semaphore(48)`，无超时，返回 503 | 不满足 |
| JNI 热部署隔离 | 独立 bridge JAR 放 `$CATALINA_BASE/lib` | 当前无 JNI，问题不存在；若新增 JNI 才需要 | 不适用 |

## 3. 问题清单

### P0-1 解码前不校验尺寸，存在 OOM 压缩炸弹

证据：`src/main/java/cn/qingxiu/web/ApiServlet.java:126-127`

```java
BufferedImage image = ImageIO.read(new ByteArrayInputStream(imageBytes));
if (image == null || image.getWidth() < 8 || image.getHeight() < 8
        || image.getWidth() > 2048 || image.getHeight() > 2048) { ... }
```

`imageBytes.length ≤ 180KB` 限制的是压缩后字节，不是解码后像素。一个纯色 PNG/JPEG 可以用很小的压缩体积表示 10000×10000 以上图像；`ImageIO.read` 会在检查宽高之前分配整张图。按 4 字节/像素估算，16384×16384 约 1GB，足以在 `-Xmx512m` 下触发 OOM Killer。另外，`ImageIO.read` 抛出的 `IIOException`（`IOException`）不在该段 `catch (RuntimeException)` 的覆盖范围内，可能把本应是 400 的请求变成 500。

建议（纯 Java 也成立）：先读图片头，再解码；把边长和像素总量都卡住；禁用 ImageIO 磁盘缓存。

```java
private static final int MAX_SIDE = 512;             // 客户端契约是 384，留 1.33 倍余量
private static final long MAX_PIXELS = 512L * 512L;  // 显式限制总像素

private static BufferedImage decodeBounded(byte[] bytes) throws IOException {
    // MemoryCacheImageInputStream：不写磁盘缓存
    ImageInputStream stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes));
    try {
        Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
        if (!readers.hasNext()) throw new IIOException("unsupported image");
        ImageReader reader = readers.next();
        try {
            reader.setInput(stream, true, true);      // seekForwardOnly=true, ignoreMetadata=true
            int width = reader.getWidth(0);           // 只解析头，不分配像素
            int height = reader.getHeight(0);
            if (width < 8 || height < 8 || width > MAX_SIDE || height > MAX_SIDE
                    || (long) width * height > MAX_PIXELS) {
                throw new IllegalArgumentException("image dimensions rejected: " + width + "x" + height);
            }
            BufferedImage image = reader.read(0);      // 到这里才按已校验的尺寸解码
            if (image == null) throw new IIOException("decode failed");
            return image;
        } finally {
            reader.dispose();
        }
    } finally {
        stream.close();
    }
}
```

调用侧：

```java
BufferedImage image;
try {
    image = decodeBounded(imageBytes);
} catch (IllegalArgumentException badSize) {
    send(res, 400, Map.of("error", "识别缩略图尺寸不支持", "code", "BAD_IMAGE"));
    return;
} catch (IOException badImage) {
    send(res, 400, Map.of("error", "识别缩略图无法读取", "code", "BAD_IMAGE"));
    return;
}
```

若按提示词走 JNI，则应先 `stbi_info_from_memory` 校验宽高与 `w*h*4` 溢出，再 `stbi_load_from_memory`；两者要同时存在，不能只靠客户端压缩。

### P0-2 5ms 目标与当前算法成本不匹配

即使把解码、JNI 调用、HTTP 开销都算成 0，当前管线单次也要做：

- 50 个参考 × 500 个参考关键点 × 500 个查询关键点 = 12,500,000 次 256-bit Hamming 比较，每次 4 个 `popcount`；
- 之后最多 16 个候选再各做一遍最近邻（必要时互近邻回退是第二遍），再做最多 800 轮 RANSAC × 最多 160 对匹配。

12.5M 次比较已经是“固定成本”，不会因为换成 C++ 消失。换 C++ 只能改善常数，不能在 5ms 内完成这个量级。因此：

- 如果 5ms 是硬指标，必须改变算法：固定角度图标不应进入 ORB-lite 全库扫描；
- 如果保留局部/旋转能力，就必须接受“典型 100ms、p95 约 160ms”这个量级，并把 5ms 只作为快速通道的指标。

建议：新增独立的 `icon` 模式（或独立端点）走廉价快速通道；`photo` 模式继续使用现有链路。不要把两套目标压在一个函数里。

### P0-3 识别接口没有独立并发与超时控制

证据：`src/main/java/cn/qingxiu/web/CapacityFilter.java:12`

```java
private final Semaphore slots = new Semaphore(AppConfig.integer("API_MAX_CONCURRENT", 48, 4, 128), true);
```

- 48 是全部 `/api/*` 共享，不是识别专用；
- 没有 500ms 准入超时，没有 429，也没有请求内 deadline；
- 当前识别是 CPU 密集型，2 核机器同时跑 48 个识别会严重争抢 CPU。

按代码中的数组尺寸估算，单次识别的临时内存量级：

| 分配 | 量级 |
| --- | ---: |
| 384 灰度 `float[]` | ≈ 0.59MB |
| 5 级金字塔 `float[]` | ≈ 0.68MB |
| 5 级积分图（3 × double 数组） | ≈ 7.7MB |
| 归一化 RGB `BufferedImage` | ≈ 0.59MB |
| 查询解码 + 小对象 | 约 1–2MB |
| **合计峰值** | **约 10–11MB/请求** |

48 个同时进入，理论峰值可到 500MB 左右，与 `-Xmx512m` 重叠。即使不 OOM，GC 也会把延迟进一步推高。

建议：

```java
private static final Semaphore RECOGNIZE_SLOTS = new Semaphore(4, true);

if (!RECOGNIZE_SLOTS.tryAcquire(500, TimeUnit.MILLISECONDS)) {
    res.setHeader("Retry-After", "1");
    send(res, 429, Map.of("error", "识别请求较多，请稍后重试", "code", "RECOGNIZE_BUSY"));
    return;
}
try {
    long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500);
    var results = PatternRecognitionService.recognize(assets, image, loader, deadline);
    ...
} finally {
    RECOGNIZE_SLOTS.release();
}
```

`recognize` 增加 `deadlineNanos` 参数，在每个候选验证前检查；超时就停止验证并返回已有强结果或 429。仅靠 `Future.get(500ms)` 不能取消正在运行的 CPU 计算，线程仍会占用核心，所以 deadline 必须进算法内部。2 核机器建议先从 2–4 个许可开始实测；提示词的 4 是起点，不是定论。

### P1-1 融合模型过期，EXACT 可以绕开模型

证据：

- `docs/recognition-algorithm.md` §4 明确说明现有权重仍是 2026-12-21 训练的 `logistic-fusion-v1`，之后加入五尺度局部特征、Harris 排序和更严格的几何门槛，但**没有重训**；
- `recognition-model.json` 的权重里 `pHashSim = -0.9363`、`edgeSim = -0.4966`、`matchesNorm = -1.3616`，与当前特征分布已经漂移；
- `PatternRecognitionService.relation()` 的 EXACT 条件是：
  `exactGeometry && localSupport >= 8 && (score >= 0.90 || localSupport >= 12 || inliers >= 8)`。

也就是说，只要局部支持 ≥ 12 或 inliers ≥ 8，即使模型分不到 0.90 也会给 EXACT。模型只在 `localSupport` 8–11 且 inliers 6–7 的窄带里真正起决定作用。响应里的 `confidence = score × 100` 也不是经过校准的概率，UI 显示“置信度 99”容易被误读为准确率。

建议：

1. 用当前运行时特征重新训练并做概率校准（Platt/isotonic），或干脆在独立数据不足时去掉学习模型，改用可解释的固定门槛；
2. 在独立验证集上重新标定 `exactThreshold`；报告中分开写“模型分”和“规则门槛”；
3. 对 `pHashSim` 做独立消融（TASKS 待办第 2 项已经有这条），确认负权重不是同源数据过拟合；
4. 保留 `confidence` 字段名则必须标注为 score，不要当作概率。

### P1-2 几何验证完全不看颜色，同形异色仍可能 EXACT

ORB-lite 的描述子是灰度 BRIEF；RANSAC 只验证几何。颜色只通过全局召回和逻辑回归进入，但 EXACT 规则里有两条绕开模型分的通道（`localSupport ≥ 12`、`inliers ≥ 8`）。因此“形状相同、颜色不同”的两个图标，在局部支持足够时仍可能得到 EXACT。这正是提示词要用 4×4 网格颜色解决的问题。

建议：

- 如果产品存在“固定角度图标”场景，在 icon 模式的 EXACT 门槛中加颜色约束：`colorSim ≥ T_color`（或 4×4 网格颜色 L1 距离 ≤ T_grid），形状与颜色一起过门槛；
- 当前全局 Lab 直方图只有 4×4×4 的全局分布，没有空间位置；对纸面背景还容易背景主导。应计算前景掩码（服务端已经合成到 `#F7F5EF`，可按纸色过滤；没有透明底时用四角估计背景色），再做空间网格颜色；
- 建立“同形异色”硬负样本集（对 gallery 做换色），专门测错误 EXACT，而不是只测形状不一致的负样本；
- 对 photo 模式，颜色应作为证据之一，不要因为色偏直接拒绝；两个模式的判定门槛应明确分开。

### P1-3 描述子扫描重复且候选验证过多

- `localSupport` 对 50 个参考各做一次 500×500 最近邻 + 次近邻；
- `OrbLite.verify` 又对每个候选调用 `match`，重新做一遍甚至两遍同样的最近邻；
- `recall` 返回 8–16 个候选，当前实现全部验证后才排序；命中强 EXACT 后没有提前退出；
- `match` 在 ratio 匹配 `<10` 时还会做反向最近邻扫描。

建议：

1. 在 `localSupport` 里缓存每个已接受匹配的 `(queryIndex, refIndex, distance)`，`verify` 接受预计算匹配，避免重复扫描；
2. 按召回排序逐个验证；一旦出现满足强 EXACT 的候选就停止（若接口必须返回 Top-3，只为展示补 `SIMILAR` 或延迟验证其余候选）；
3. 没有局部通道的 icon 模式直接跳过全库描述子扫描；
4. 对 photo 模式，如果候选仍多，可在局部投票前用颜色/方向做粗筛，避免对所有 50 个参考都做全量 Hamming。

### P1-4 预热竞态与热刷新缺失

- `ApiServlet.init()` 启动 `recognition-warmup` 线程后立即返回；如果识别请求先到，`features()` 会在 `synchronized` 块内阻塞，等待 50 张图的解码与 ORB 提取完成，可能持续数秒，且多个请求会一起排队；
- `invalidateIndex()` 已定义但没有生产调用点；
- 目录缓存在 `ServletContext` 中，新增素材需要重载 WAR 或重启，没有 HTTP 热刷新入口。

建议：

- 用 `AtomicReference<State>` 或 `CompletableFuture` 标记 `WARMING/READY/FAILED`；预热中返回 503/429 + `Retry-After`，或最多等待几百毫秒后降级，不要让 Tomcat 线程长时间停在类锁上；
- 提供管理员可用的热刷新接口（校验登录、CSRF、审计）：重新读取目录、`invalidateIndex()`、重新预热；失败时保留旧索引并返回明确错误；
- 新增类别流程写进文档：改 manifest/图片 → 触发刷新 → 确认 `/api/health` 新 `cacheVersion` 与 `indexedAssets` 数量。

### P1-5 服务端接受 2048px，客户端只发 384px

浏览器端固定压缩到 384px（`recognize.js`），服务端却接受最长边 2048px 的输入。对正常客户端这是浪费（先解码 4M 像素再缩到 384），对恶意客户端这是放大 CPU/内存的入口。建议服务端按契约限制到 512px（或 384+余量），超限直接 400/413；若未来需要接收大图，显式提高上限并在解码时做源采样（`ImageReadParam.setSourceSubsampling`），不要先全量解码再缩。

### P2 细节

- `PatternRecognitionService.phash()` 实际是 63-bit DCT 哈希（32×32 缩略图、跳过 DC、中位数含 DC），与“64-bit pHash”不是同一约定；如果用于新快速通道，统一写成 63-bit 或改成标准 64-bit，并在测试里固定向量；
- `OrbLite.extract()` 的 Javadoc 还写“3-level pyramid (1.0 / 0.65 / 0.42)”，实际是五级 `1.0 / 0.75 / 0.56 / 0.42 / 0.31`；
- `exactGeometry()` 的注释说“two separate grid axes must be covered”，代码只数了覆盖格子数 ≥ 0.1875，没有检查两个轴；要么实现轴覆盖，要么修正注释；
- `coverage` 的分母是“关键点外接范围”，不是图像宽高。关键点集中在局部时，外接范围会缩小，覆盖率可能被放大；这在局部提示和 EXACT 门槛里都会产生偏差，建议文档明确语义，或在 EXACT 里结合 `matchedQueryRegion.area()`；
- `ApiServlet` 的 `catch (RuntimeException)` 不覆盖 `ImageIO.read` 的 `IOException`，应按 P0-1 的写法单独映射为 400；
- 50 类 × 500 关键点的全库扫描是 O(类数·N²)，当前 50 类可接受；如果未来扩到几百类，必须换倒排/分桶/LSH，不能线性外推；
- 现有评测都是同源增强/同批图版，没有独立手机实拍集；任何“5ms 达标”或“置信度 99”的结论都不能从同源数据外推。

## 4. 建议的目标方案

### 4.1 推荐先做：双通道分级（不新增 native 依赖）

```text
请求 → 安全解码（头校验 + 512px 上限）
     → 快速通道（icon 模式）
         64×64 灰度：dHash 64-bit + pHash 63-bit
         64×64 前景掩码：4×4 网格 × RGB 均值
         形状分 = 1 - min(hamming(dHash)/64, hamming(pHash)/63)
         颜色分 = 1 - 网格平均 L1/255
         综合分 = 0.60·形状分 + 0.40·颜色分
         Top-1 ≥ T_accept 且 与 Top-2 的间隔 ≥ T_margin → 直接返回
      → 不确定 → 进入现有 ORB-lite 全链路（photo 模式）
```

说明：

- `T_accept` / `T_margin` 必须用独立数据标定。可以从 0.86 / 0.04 开始做离线试验，但不能直接写死上线；
- 快速通道的分数只能当“快捷命中”的依据；在灰度发布期先“影子运行”：每次仍跑完整链路，记录快速通道结果是否与完整链路一致，一致率达到目标后再开启短路；
- 颜色用前景掩码，纸色 `#F7F5EF` 可直接作为背景阈值；不能把大片纸面算进 4×4 网格；
- 这个方案纯 Java 即可先实现，目标是把“整图、固定角度、干净背景”的查询压到毫秒级；它不会改善局部裁剪，后者仍走 ORB。

### 4.2 如果 5ms（含解码）是硬指标：只把快速通道下沉 C++/JNI

按提示词的工程约束，工程布局建议：

```text
native/
  icon_matcher.cpp        # 只做 probe / decode / resize / dHash / pHash / 4×4 颜色 / top1
  stb_image.h
  stb_image_resize2.h
jni-bridge/
  src/main/java/cn/qingxiu/icon/IconNativeBridge.java
  pom.xml                 # 产出 icon-jni-bridge.jar
```

部署要点：

1. `icon-jni-bridge.jar` 放 `$CATALINA_BASE/lib`，由 Tomcat 公共类加载器加载；WAR 的 `pom.xml` 中该依赖必须是 `provided`，并确认 `maven-war-plugin` 不会把它打进 `WEB-INF/lib`；
2. `libicon_matcher.so` 放固定目录（如 `/opt/qingxiu/native`），`setenv.sh` 加 `-Djava.library.path=...`；`x86_64` 与 `aarch64` 分别编译，不要把 `.so` 放进 WAR；
3. 在 bridge 的静态初始化里 `System.loadLibrary("icon_matcher")`；用 try/catch `UnsatisfiedLinkError` 暴露 `isAvailable()`，缺失时 Java 侧回退到纯 Java 快速通道，而不是让应用启动失败；
4. **不要在 WAR 的 `WEB-INF/lib` 里再放一份 bridge**；那样新 classloader 会再次加载同名 native 库，仍会得到 `Native Library already loaded in another classloader`；
5. 如果 native 侧持有索引句柄，必须在 `ServletContextListener.contextDestroyed` 里释放；否则热部署会留下 native 泄漏。更简单的做法是特征仍由 Java 持有，`matchTop1(byte[] query, byte[][] features)` 每次传数组，避免跨部署状态；
6. JNI 内存纪律：`GetByteArrayElements`/`ReleaseByteArrayElements` 成对出现在 `finally` 等价路径；循环中 `GetObjectArrayElement` 后 `DeleteLocalRef`（特征数扩张时尤其重要）；`std::unique_ptr<unsigned char, decltype(&stbi_image_free)>` 管理解码指针；`stbi_info_from_memory` 先校验；宽高乘法用 64 位防溢出；C++ 异常不得穿过 JNI 边界；
7. 算法仍按 4.1 的快速通道实现，不要把 ORB-lite/RANSAC 搬进 native 期待 5ms；
8. 编译：`g++ -O3 -fPIC -shared -fno-rtti -fno-exceptions -fvisibility=hidden ... -o libicon_matcher.so`，`strip --strip-unneeded`；确认 `ldd` 只依赖 libc/libstdc++/libm（或静态链接 libstdc++）。

提示词里的 `matchTop1(byte[] query, byte[][] galleryFeatures)` 可以工作，但每次跨界拷贝 50 个数组；如果后续要扩类，建议改成 `long createIndex(...)` / `int matchTop1(long handle, byte[] query, float[] out)`，并在 `contextDestroyed` 释放句柄。当前 50 类规模下，前者足够，保持简单优先。

### 4.3 不应照搬提示词的部分

- 不要用“64×64 hash + 颜色”替换整个 ORB-lite 链路：当前局部裁剪 Top-1 95% 是 ORB-lite + RANSAC 换来的，哈希方案在 center38 这种场景会失效；
- 不要让 `matchTop1` 每次传 50 个数组成为长期架构；50 类可以，扩类后应换 native 句柄或 Java 侧扁平 `ByteBuffer`；
- 不要把上传上限从 180KB 放宽到 2MB：浏览器端本来只发 384px，放大上限只会放大攻击面；
- 不要把“C++ 化”当作性能目标本身：当前瓶颈的 12.5M 次描述子比较是算法复杂度问题；
- 不要在没有独立实拍/硬负样本验证前，用“inliers 多 / localSupport 多”直接放行 EXACT。

## 5. 验收与压测方案

### 5.1 指标

| 维度 | 验收口径 |
| --- | --- |
| 功能回归 | 现有 `RecognitionSmokeTest`、`RecognitionPartialEval --assert`、`RecognitionRuntimeEval --assert`、`RecognitionPaperEval` 不回退；错误 EXACT 仍为 0 |
| 快速通道精度 | 影子模式下，与完整链路 Top-1 一致率 ≥ 99.5%；同形异色硬负样本错误接受为 0 |
| 延迟 | icon 模式：2C/2G、热身后 p50/p95/p99 分别记录，目标 p95 < 5ms（明确是否含 HTTP 与解码）；photo 模式 p95 ≤ 200ms |
| 内存 | `-Xms512m -Xmx512m` 下连续 1000 次请求，`VmRSS` 热身后进入平台期（波动 ≤ 5%），无 `OutOfMemoryError`，无 native 泄漏 |
| 并发 | 48 并发客户端下识别专用许可生效，未准入请求快速 429；无 OOM / GC 崩溃 |
| 恶意输入 | 20000×20000 纯色 PNG（< 180KB）、坏 JPEG、截断 PNG、16-bit PNG、CMYK JPEG：全部 400/413，RSS 峰值增量可解释 |
| 兼容 | JNI 缺失时 Java 回退可用；`/api/health` 的 `recognition` 字段反映实际 engine/degraded |

### 5.2 具体命令

```bash
# 现有契约测试
python -S scripts/run_java_tests.py --only RecognitionSmokeTest,RecognitionDiagnosticsTest,RecognitionHintContractTest

# 现有离线识别门禁
java -cp "target/classes:target/test-classes:.tools/lib/*" cn.qingxiu.service.RecognitionPartialEval --assert
java -cp "target/classes:target/test-classes:.tools/lib/*" cn.qingxiu.service.RecognitionRuntimeEval --assert
java -cp "target/classes:target/test-classes:.tools/lib/*" cn.qingxiu.service.RecognitionPaperEval

# 2C 模拟 + 512MB 堆
taskset -c 0,1 java -Xms512m -Xmx512m -XX:MaxMetaspaceSize=128m \
  -cp "target/classes:target/test-classes:.tools/lib/*" \
  cn.qingxiu.service.RecognitionRuntimeEval
```

压测脚本建议单独写一个 `RecognitionSoak`（或 shell + curl）：

```bash
# 1000 次请求；每 100 次记录 RSS
for i in $(seq 1 1000); do
  curl -s -o /dev/null -w "%{http_code} %{time_total}\n" \
    -H "Content-Type: application/json" \
    -H "X-CSRF-Token: $CSRF" \
    --data @thumb-request.json \
    "http://127.0.0.1:8080/api/recognize"
  if [ $((i % 100)) -eq 0 ]; then
    awk '/VmRSS/{print "'$i'", $2}' /proc/$(pgrep -f 'org.apache.catalina.startup.Bootstrap' | head -1)/status
  fi
done
```

压测必须区分“冷启动首个请求”和“热身后”；当前 97.1ms 的文档口径是热身后、已解码、离线调用 `recognize()`，不能和端到端 5ms 直接比。

## 6. 本轮没有做的事

- 没有修改识别代码、融合模型、阈值或部署配置；
- 没有重新运行 `RecognitionPartialEval` / `RecognitionRuntimeEval` / `RecognitionPaperEval`，本文引用的指标全部来自仓库现有记录；
- 没有在真实 2 核 2G Linux 上测量，也没有构造 PNG/JPEG 压缩炸弹做实测；
- 没有新增独立手机实拍集或同形异色负样本集；这正是当前评测最大的空白。
