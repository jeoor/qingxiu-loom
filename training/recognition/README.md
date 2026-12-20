# 本地训练的小型 CNN（实验，未启用）

## 目的
验证“本机训练、把权重推到服务器、纯 Java 推理（不引入 PyTorch/ONNX）”这条路能否补足
ORB/RANSAC 在重复/几何纹样上的 EXACT 漏检。

## 模型
- 输入 64×64 RGB；4 层卷积（16/32/64/96）+ BN + ReLU + 池化 + 全局平均池化 + 50 类线性层；
- 参数量约 8.4 万；BN 折叠后导出为 JSON（`src/main/webapp/assets/data/recognition-cnn.json`，约 1.7MB）；
- 纯 Java 推理不需要新增依赖（但当前**未启用**，见下）。

## 数据与训练
- 50 枚已核验 gallery 素材；每类 96 张训练增强（裁切/缩放/旋转/亮度/对比度/模糊/噪声），共 4800 张；
- 验证 16/类、测试 24/类（固定随机种子，独立增强）；
- 数据与增强均为同源合成，不是独立手机实拍集。

## 结果（独立增强测试 1200 张）
| 指标 | 结果 |
| --- | --- |
| Top-1 | 90.0% |
| Top-3 | 94.75% |
| 正确样本置信度 p10 / 中位数 | 0.124 / 0.254 |
| 非图鉴图版 OOD 最大置信度 | 0.672 |

## 为什么不启用
模型在已知 50 类上的排序能力尚可，但**开放集置信度不可靠**：正确样本置信度中位数只有
0.254，而非图鉴图版最高可到 0.672。若把它作为 EXACT 兜底，会破坏当前“负候选误接受 EXACT
= 0”的安全属性。因此权重保留为实验资产，不参与线上识别判定。

## 复现
```powershell
uv venv .runtime/recognition-training/.venv --python 3.12
uv pip install --python .runtime/recognition-training/.venv/Scripts/python.exe `
  --index-url https://download.pytorch.org/whl/cpu torch torchvision pillow numpy
.runtime/recognition-training/.venv/Scripts/python.exe training/recognition/train_tiny_cnn.py
.runtime/recognition-training/.venv/Scripts/python.exe training/recognition/evaluate_tiny_cnn.py
```
训练环境在 `.runtime/`，不提交；只提交脚本与导出权重。后续若启用，需要：更多真实/困难负样本、
温度缩放/能量分数等开放集校准、纯 Java 推理与 Java held-out 评测，再重新评估误接受率。
