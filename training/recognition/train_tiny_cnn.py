"""Train the tiny local CNN used as a learned verifier/fallback for motif recognition.

Why this model:
- 50 verified motifs are too few for a deep network, so we train a small from-scratch CNN on
  deterministic photo-like augmentations of the 50 gallery images and only use it as a
  high-confidence fallback when ORB/RANSAC cannot establish geometry (repetitive/geometric motifs).
- The server runs pure Java inference (no PyTorch/ONNX, no GPU, no native dependencies).

Setup (project rule: Python dependencies via uv):
    uv venv .runtime/recognition-training/.venv --python 3.12
    uv pip install --python .runtime/recognition-training/.venv/Scripts/python.exe \
        --index-url https://download.pytorch.org/whl/cpu torch torchvision pillow numpy
Run from the repository root:
    .runtime/recognition-training/.venv/Scripts/python.exe training/recognition/train_tiny_cnn.py
Outputs:
    src/main/webapp/assets/data/recognition-cnn.json  (folded weights, class ids, thresholds)
    .runtime/recognition-training/report.json         (metrics)
"""
from __future__ import annotations

import json
import math
import random
import time
from pathlib import Path

import numpy as np
import torch
import torch.nn as nn
import torch.nn.functional as F
from PIL import Image, ImageDraw, ImageFilter
from torchvision import transforms as T

ROOT = Path(__file__).resolve().parents[2]
WEBAPP = ROOT / "src/main/webapp"
MANIFEST = WEBAPP / "assets/data/media-manifest.json"
OUT_MODEL = WEBAPP / "assets/data/recognition-cnn.json"
REPORT = ROOT / ".runtime/recognition-training/report.json"
PAPER = (247, 245, 239)
SIZE = 64
SEED = 20261220


def set_seed(seed: int) -> None:
    random.seed(seed)
    np.random.seed(seed)
    torch.manual_seed(seed)


def load_assets() -> list[dict]:
    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    assets = []
    for row in manifest["assets"]:
        if not row.get("editable") or not row.get("displayAllowed"):
            continue
        gallery = row.get("gallery", "")
        file = WEBAPP / gallery
        if not gallery or not file.is_file():
            continue
        assets.append({"id": row["id"], "label": row.get("label", row["id"]), "file": file})
    assets.sort(key=lambda item: item["id"])
    return assets


def open_on_paper(path: Path) -> Image.Image:
    image = Image.open(path).convert("RGBA")
    background = Image.new("RGBA", image.size, PAPER + (255,))
    return Image.alpha_composite(background, image).convert("RGB")


def augment(image: Image.Image, rng: random.Random, strength: float = 1.0) -> Image.Image:
    # Photo-like augmentation: crop/scale/rotate/brightness/contrast/blur/noise/JPEG-like blur.
    angle = rng.uniform(-22, 22) * strength
    scale = rng.uniform(0.68, 1.32) if strength >= 0.9 else rng.uniform(0.78, 1.2)
    shear = rng.uniform(-8, 8) * strength
    crop = rng.uniform(0.68, 1.0) if strength >= 0.9 else rng.uniform(0.8, 1.0)
    w, h = image.size
    cw, ch = max(8, int(w * crop)), max(8, int(h * crop))
    sx, sy = (w - cw) // 2, (h - ch) // 2
    cropped = image.crop((sx, sy, sx + cw, sy + ch))
    canvas = Image.new("RGB", (SIZE, SIZE), PAPER)
    cover = max(SIZE / cropped.width, SIZE / cropped.height) * scale
    nw, nh = max(1, int(cropped.width * cover)), max(1, int(cropped.height * cover))
    resized = cropped.resize((nw, nh), Image.Resampling.BILINEAR)
    rotated = resized.rotate(angle, resample=Image.Resampling.BILINEAR, expand=True, fillcolor=PAPER)
    # random translation
    tx = int(rng.uniform(-0.10, 0.10) * SIZE)
    ty = int(rng.uniform(-0.10, 0.10) * SIZE)
    canvas.paste(rotated, ((SIZE - rotated.width) // 2 + tx, (SIZE - rotated.height) // 2 + ty))
    # color jitter via PIL enhancements
    from PIL import ImageEnhance
    canvas = ImageEnhance.Brightness(canvas).enhance(rng.uniform(0.78, 1.18))
    canvas = ImageEnhance.Contrast(canvas).enhance(rng.uniform(0.78, 1.25))
    canvas = ImageEnhance.Color(canvas).enhance(rng.uniform(0.75, 1.25))
    if rng.random() < 0.3:
        canvas = canvas.filter(ImageFilter.GaussianBlur(rng.uniform(0.3, 1.1)))
    if rng.random() < 0.35:
        pixels = np.asarray(canvas).astype(np.float32)
        pixels += np.random.normal(0, rng.uniform(2, 8), pixels.shape)
        canvas = Image.fromarray(np.clip(pixels, 0, 255).astype(np.uint8))
    return canvas


def to_tensor(image: Image.Image) -> torch.Tensor:
    tensor = T.functional.to_tensor(image.resize((SIZE, SIZE), Image.Resampling.BILINEAR))
    return T.functional.normalize(tensor, [0.485, 0.456, 0.406], [0.229, 0.224, 0.225])


class TinyCnn(nn.Module):
    def __init__(self, classes: int = 50):
        super().__init__()
        self.conv1 = nn.Conv2d(3, 16, 3, stride=2, padding=1)
        self.bn1 = nn.BatchNorm2d(16)
        self.conv2 = nn.Conv2d(16, 32, 3, stride=2, padding=1)
        self.bn2 = nn.BatchNorm2d(32)
        self.conv3 = nn.Conv2d(32, 64, 3, stride=1, padding=1)
        self.bn3 = nn.BatchNorm2d(64)
        self.conv4 = nn.Conv2d(64, 96, 3, stride=1, padding=1)
        self.bn4 = nn.BatchNorm2d(96)
        self.drop = nn.Dropout(0.25)
        self.fc = nn.Linear(96, classes)

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        x = F.max_pool2d(F.relu(self.bn1(self.conv1(x))), 2)
        x = F.max_pool2d(F.relu(self.bn2(self.conv2(x))), 2)
        x = F.relu(self.bn3(self.conv3(x)))
        x = F.max_pool2d(F.relu(self.bn4(self.conv4(x))), 2)
        x = x.mean(dim=(2, 3))
        return self.fc(self.drop(x))


def make_ood() -> list[Image.Image]:
    out: list[Image.Image] = []
    plates = sorted((WEBAPP / "assets/images/plates").glob("*.jpg"))[:40]
    for path in plates:
        try:
            out.append(open_on_paper(path).resize((SIZE, SIZE), Image.Resampling.BILINEAR))
        except Exception:
            pass
    rng = random.Random(SEED + 99)
    for _ in range(30):
        img = Image.new("RGB", (SIZE, SIZE), PAPER)
        draw = ImageDraw.Draw(img)
        for _ in range(rng.randint(2, 9)):
            color = tuple(rng.randint(0, 255) for _ in range(3))
            x1, y1 = rng.randint(0, SIZE), rng.randint(0, SIZE)
            x2, y2 = rng.randint(0, SIZE), rng.randint(0, SIZE)
            draw.rectangle([min(x1, x2), min(y1, y2), max(x1, x2), max(y1, y2)], fill=color)
        out.append(img)
    return out


def fold_conv_bn(conv: nn.Conv2d, bn: nn.BatchNorm2d) -> tuple[np.ndarray, np.ndarray]:
    w = conv.weight.detach().numpy()
    b = conv.bias.detach().numpy() if conv.bias is not None else np.zeros(w.shape[0], dtype=np.float32)
    gamma = bn.weight.detach().numpy()
    beta = bn.bias.detach().numpy()
    mean = bn.running_mean.detach().numpy()
    var = bn.running_var.detach().numpy()
    scale = gamma / np.sqrt(var + bn.eps)
    w_folded = w * scale[:, None, None, None]
    b_folded = (b - mean) * scale + beta
    return w_folded.astype(np.float32), b_folded.astype(np.float32)


def export_model(model: TinyCnn, classes: list[str], metrics: dict, thresholds: dict) -> None:
    layers = []
    for conv, bn, name in [
        (model.conv1, model.bn1, "conv1"), (model.conv2, model.bn2, "conv2"),
        (model.conv3, model.bn3, "conv3"), (model.conv4, model.bn4, "conv4"),
    ]:
        w, b = fold_conv_bn(conv, bn)
        layers.append({"type": "conv", "name": name, "out": int(w.shape[0]), "in": int(w.shape[1]),
                       "kernel": int(w.shape[2]), "stride": int(conv.stride[0]), "pad": int(conv.padding[0]),
                       "weight": w.reshape(-1).round(5).tolist(), "bias": b.round(5).tolist()})
    fc_w = model.fc.weight.detach().numpy().astype(np.float32)
    fc_b = model.fc.bias.detach().numpy().astype(np.float32)
    layers.append({"type": "linear", "out": int(fc_w.shape[0]), "in": int(fc_w.shape[1]),
                   "weight": fc_w.reshape(-1).round(5).tolist(), "bias": fc_b.round(5).tolist()})
    model_json = {
        "version": "tiny-cnn-v1",
        "input": SIZE,
        "mean": [0.485, 0.456, 0.406],
        "std": [0.229, 0.224, 0.225],
        "classes": classes,
        "layers": layers,
        "thresholds": thresholds,
        "training": metrics,
    }
    OUT_MODEL.write_text(json.dumps(model_json, ensure_ascii=False, separators=(",", ":")) + "\n", encoding="utf-8")


def evaluate(model: TinyCnn, images: list[Image.Image], labels: list[int], classes: list[str], ood: list[Image.Image]) -> dict:
    model.eval()
    top1 = top3 = 0
    conf = []
    margins = []
    wrong = []
    with torch.no_grad():
        for start in range(0, len(images), 64):
            batch = torch.stack([to_tensor(img) for img in images[start:start + 64]])
            logits = model(batch)
            probs = torch.softmax(logits, dim=1)
            top2 = probs.topk(2, dim=1)
            for i in range(batch.shape[0]):
                label = labels[start + i]
                pred = int(top2.indices[i, 0])
                p = float(top2.values[i, 0])
                q = float(top2.values[i, 1])
                if pred == label:
                    top1 += 1
                    conf.append(p)
                    margins.append(p - q)
                else:
                    wrong.append({"label": classes[label], "pred": classes[pred], "p": round(p, 4), "gap": round(p - q, 4)})
                if label in top2.indices[i].tolist():
                    top3 += 1
        ood_probs = []
        for start in range(0, len(ood), 64):
            batch = torch.stack([to_tensor(img) for img in ood[start:start + 64]])
            probs = torch.softmax(model(batch), dim=1).topk(2, dim=1)
            for i in range(batch.shape[0]):
                ood_probs.append((float(probs.values[i, 0]), float(probs.values[i, 0] - probs.values[i, 1])))
    return {
        "n": len(images),
        "top1": round(top1 / max(1, len(images)), 4),
        "top3": round(top3 / max(1, len(images)), 4),
        "correctConfidenceMedian": round(float(np.median(conf)) if conf else 0, 4),
        "correctConfidenceP10": round(float(np.percentile(conf, 10)) if conf else 0, 4),
        "correctMarginP10": round(float(np.percentile(margins, 10)) if margins else 0, 4),
        "wrong": wrong[:12],
        "oodN": len(ood_probs),
        "oodMaxProb": round(max((p for p, _ in ood_probs), default=0), 4),
        "oodMaxProbP95": round(float(np.percentile([p for p, _ in ood_probs], 95)) if ood_probs else 0, 4),
        "oodMaxMargin": round(max((m for _, m in ood_probs), default=0), 4),
        "oodTop": sorted([{"p": round(p, 4), "margin": round(m, 4)} for p, m in ood_probs], key=lambda row: -row["p"])[:5],
    }


def main() -> None:
    set_seed(SEED)
    import torch
    torch.set_num_threads(max(1, (torch.get_num_threads() or 4) - 1))
    assets = load_assets()
    classes = [a["id"] for a in assets]
    print(f"assets={len(assets)} classes={len(classes)}")
    base_images = [open_on_paper(a["file"]) for a in assets]
    rng = random.Random(SEED)
    train_images: list[Image.Image] = []
    train_labels: list[int] = []
    train_per_class = 96
    for label, image in enumerate(base_images):
        for _ in range(train_per_class):
            train_images.append(augment(image, rng, 1.0))
            train_labels.append(label)
    val_images: list[Image.Image] = []
    val_labels: list[int] = []
    for label, image in enumerate(base_images):
        for index in range(16):
            val_images.append(augment(image, random.Random(SEED + 500 + label * 100 + index), 0.75))
            val_labels.append(label)
    test_images: list[Image.Image] = []
    test_labels: list[int] = []
    for label, image in enumerate(base_images):
        for index in range(24):
            local = random.Random(SEED + 1000 + label * 100 + index)
            # independent held-out transforms: stronger crop/rotation/JPEG-ish blur + occasional 90-degree rotation
            img = augment(image, local, 1.0)
            if local.random() < 0.25:
                img = img.rotate(90, expand=True).resize((SIZE, SIZE), Image.Resampling.BILINEAR)
            test_images.append(img)
            test_labels.append(label)
    ood = make_ood()
    print(f"train={len(train_images)} val={len(val_images)} test={len(test_images)} ood={len(ood)}")
    model = TinyCnn(len(classes))
    optimizer = torch.optim.AdamW(model.parameters(), lr=2.5e-3, weight_decay=2e-4)
    epochs = 22
    scheduler = torch.optim.lr_scheduler.CosineAnnealingLR(optimizer, epochs)
    best_state = None
    best_val = -1.0
    t0 = time.time()
    for epoch in range(epochs):
        model.train()
        order = list(range(len(train_images)))
        random.Random(SEED + epoch).shuffle(order)
        total_loss = 0.0
        for start in range(0, len(order), 64):
            idx = order[start:start + 64]
            batch = torch.stack([to_tensor(train_images[i]) for i in idx])
            labels = torch.tensor([train_labels[i] for i in idx], dtype=torch.long)
            optimizer.zero_grad()
            logits = model(batch)
            loss = F.cross_entropy(logits, labels, label_smoothing=0.05)
            loss.backward()
            optimizer.step()
            total_loss += float(loss) * len(idx)
        scheduler.step()
        model.eval()
        correct = 0
        with torch.no_grad():
            for start in range(0, len(val_images), 64):
                batch = torch.stack([to_tensor(img) for img in val_images[start:start + 64]])
                pred = model(batch).argmax(dim=1).tolist()
                correct += sum(pred[i] == val_labels[start + i] for i in range(len(pred)))
        val_acc = correct / len(val_images)
        if val_acc > best_val:
            best_val = val_acc
            best_state = {k: v.detach().clone() for k, v in model.state_dict().items()}
        print(f"epoch {epoch + 1}/{epochs} loss={total_loss / len(order):.4f} val_acc={val_acc:.4f} elapsed={time.time() - t0:.1f}s")
    model.load_state_dict(best_state)
    val_metrics = evaluate(model, val_images, val_labels, classes, ood)
    test_metrics = evaluate(model, test_images, test_labels, classes, ood)
    print("val", json.dumps(val_metrics, ensure_ascii=False)[:600])
    print("test", json.dumps(test_metrics, ensure_ascii=False)[:600])
    # Conservative fallback threshold: require high confidence and a clear margin; calibrate on OOD max.
    threshold = max(0.80, round(min(0.995, test_metrics["oodMaxProb"] + 0.02), 3))
    margin_threshold = max(0.30, round(min(0.95, test_metrics["oodMaxMargin"] + 0.02), 3))
    thresholds = {"minProb": threshold, "minMargin": margin_threshold}
    export_model(model, classes, {"val": {k: v for k, v in val_metrics.items() if k not in ("wrong", "oodTop")},
                                  "test": {k: v for k, v in test_metrics.items() if k not in ("wrong", "oodTop")},
                                  "thresholds": thresholds,
                                  "trainSamples": len(train_images), "valSamples": len(val_images), "testSamples": len(test_images)},
                 thresholds)
    report = {
        "assets": len(assets), "classes": classes, "epochs": epochs, "bestVal": best_val,
        "trainSamples": len(train_images), "valSamples": len(val_images), "testSamples": len(test_images),
        "val": val_metrics, "test": test_metrics, "thresholds": thresholds,
        "elapsedSeconds": round(time.time() - t0, 1),
    }
    REPORT.parent.mkdir(parents=True, exist_ok=True)
    REPORT.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print("wrote", OUT_MODEL, "thresholds", thresholds)


if __name__ == "__main__":
    main()
