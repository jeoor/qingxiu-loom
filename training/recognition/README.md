# 本地训练轻量纹样模型

目标：用现有 **50 个已核验纹样素材 + 1 个 `__unknown__` 拒识类**训练一个能在 2 核 2GB CPU 环境运行的小模型，补足不同角度、裁剪、光照下的识别，并避免把图库外图片强行判成 50 类之一；训练后的权重由 Java 直接推理，不需要在服务器安装 PyTorch、ONNX 或 GPU 环境。

## 样本与增强

- 类别固定为 `media-manifest.json` 中的 50 个素材 id，不把增强图当成新类别。
- 第 51 类固定为 `__unknown__`：训练时混合**图库外图版**（55 张 `assets/images/plates` 中按 5 张留 1 张作为评估、其余用于训练）、**2–4 枚已知纹样拼贴的难负样本**、**随机纹理/背景**、**纯色块和随机噪声**；不要把这些图片并入 50 个已知类别。
- 每个素材使用三类视图：`gallery`、`cutout`、已审核的 `displayVariant`（工作台展示重绘）；它们是同一个纹样的不同状态。
- 训练时随机生成不同角度：小幅旋转、90°/180°/270° 手机方向、任意角度旋转；同时包含裁剪、缩放、平移、左右翻转、轻微错切。
- **模拟手机拍照**：透明抠图会随机放到布料、桌面、纸张或暗色背景；叠加软阴影、随机侧光、暗角、局部阴影/反光、白平衡偏移、运动模糊、失焦模糊、噪声、手指边缘、局部遮挡和 JPEG 压缩。
- 背景会根据纹样亮度选择对比度合适的色系，避免深色纹样全部落在深色背景上；所有类别共享同一组随机背景，不把背景当成类别线索。
- 不透明视图保留自身原背景，但仍会经历透视、光照、模糊、噪声和压缩变化。
- 验证/测试仍使用同一源素材的独立随机增强。因此报告中的 Top-1 是“同源增强”指标，不是独立手机实拍准确率。
- 这些仍然是合成近似，不是真实手机实拍；正式验收应另留少量真实拍摄图做验证，不要把该模型的 `SIMILAR` 当成原件认证。
- 报告会分别输出 `val/test`（已知 50 类）、`unknownVal/unknownTest`（unknown 拒识）和 `ood`；已知类正确、unknown 被识别为 unknown 才是可用的拒识。Java 端遇到 unknown 类会返回无匹配，不再继续走 ORB；模型缺失/损坏或已知类低置信度时仍回退 ORB。

## 安装依赖

项目规则要求使用 `uv` 隔离环境，不修改全局 Python：

```powershell
uv venv .runtime/recognition-training/.venv --python 3.12
uv pip install --python .runtime/recognition-training/.venv/Scripts/python.exe `
  --index-url https://download.pytorch.org/whl/cpu torch pillow numpy
```

2 核 2GB 建议用 CPU 版 torch；训练脚本默认只开 2 个线程，64×64 输入、约 8.4 万参数模型。

## 训练

在仓库根目录运行：

```powershell
.runtime/recognition-training/.venv/Scripts/python.exe -u training/recognition/train_tiny_cnn.py
```

运行时会在终端显示 `[1/5]` 到 `[5/5]` 阶段；数据生成会按类别显示当前类名、已生成张数和 ETA；训练会按每轮、每个 batch 刷新进度条、loss、耗时、ETA 和当前最佳验证准确率；验证/测试也会显示 batch 进度和 Top-1/Top-3。首次 `import torch` 可能较慢；如果长时间停在“正在导入 numpy / torch / Pillow”，先确认环境中的 `python -c "import torch; print(torch.__version__)"` 能正常返回。

默认训练量已提高：已知每类 160 张、unknown 训练 2400 张、已知测试 32 张/类、unknown 测试 800 张、40 轮。相比之前 96 张/类、22 轮，训练大约会从约 1.5 分钟增加到数分钟（取决于 CPU）；这是为了提高已知类稳定性和 unknown 拒识质量。先快速试跑可以显式回到小配置：

```powershell
.runtime/recognition-training/.venv/Scripts/python.exe -u training/recognition/train_tiny_cnn.py `
  --per-class 96 --val-per-class 16 --test-per-class 24 `
  --unknown-samples 1600 --unknown-val 300 --unknown-test 500 --epochs 22
```

先只看增强图、不开始训练：

```powershell
.runtime/recognition-training/.venv/Scripts/python.exe -u training/recognition/train_tiny_cnn.py `
  --preview .runtime/recognition-training/preview-augment.png --preview-only
```

预览图会按 6 类 × 5 个样本输出实际用于训练的 64×64 图，方便检查透视、背景、光照、模糊和遮挡是否过强。

常用参数：

```powershell
# 机器更慢时先减少样本/训练轮次
.runtime/recognition-training/.venv/Scripts/python.exe -u training/recognition/train_tiny_cnn.py `
  --per-class 64 --epochs 16 --threads 2
```

输出：

- `src/main/webapp/assets/data/recognition-cnn.json`：折叠 BatchNorm 后的权重、51 类顺序、阈值。
- `.runtime/recognition-training/report.json`：训练/验证/测试指标、unknown 拒识指标与耗时。

## 接入

`RecognitionCnn.java` 会自动读取上面的模型文件。当前仓库中的 `src/main/webapp/assets/data/recognition-cnn.json` 已随 WAR 发布（`version:"tiny-cnn-v2"`、`enabled:true`、`minProb=0.35`、`minMargin=0.1`）；文件不存在、损坏或 `enabled` 为 false 时，服务继续使用原来的 ORB/RANSAC 路径。实际 `/api/recognize` 链路为：

1. `auto`/`icon` 先尝试固定角度快速通道，命中时直接返回；
2. 快速通道未命中时运行轻量 CNN；CNN 明确判为 `__unknown__` 时直接返回无匹配，不再让旧 ORB 兜底给出低置信度候选；
3. CNN 命中已知类时仍按请求模式进入几何验证（`icon` 模式跳过几何链）；几何结果优先，只有几何链为空时才把 CNN 候选作为 `SIMILAR` 返回；
4. CNN 无结果、已知类置信度不足或模型不可用时，继续原 ORB-lite + RANSAC + 逻辑回归链路。

当前权重内嵌的同源增强测试指标为已知 50 类 Top-1 96.5%、unknownTest Top-1 93.9%；这不是独立手机实拍准确率，评测边界见 [识别算法](../../docs/recognition-algorithm.md)。

训练完成后重新构建/重启本地服务再验证。模型只用于“相似候选”，不替代原件、来源和民族/地域判断。
