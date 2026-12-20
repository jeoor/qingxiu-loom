"""Evaluate the exported tiny CNN without retraining; independent per-image test set.

Run with the same uv environment as train_tiny_cnn.py:
    .runtime/recognition-training/.venv/Scripts/python.exe training/recognition/evaluate_tiny_cnn.py
"""
from __future__ import annotations

import json
import random
from pathlib import Path

import numpy as np
import torch
import torch.nn.functional as F

from train_tiny_cnn import ROOT, WEBAPP, SIZE, SEED, REPORT, load_assets, open_on_paper, augment, to_tensor, make_ood

MODEL = WEBAPP / "assets/data/recognition-cnn.json"


def forward(model: dict, images: list) -> torch.Tensor:
    x = torch.stack([to_tensor(img) for img in images])
    convs = [layer for layer in model["layers"] if layer["type"] == "conv"]
    linear = [layer for layer in model["layers"] if layer["type"] == "linear"][0]
    for i, layer in enumerate(convs):
        w = torch.tensor(layer["weight"], dtype=torch.float32).reshape(layer["out"], layer["in"], layer["kernel"], layer["kernel"])
        b = torch.tensor(layer["bias"], dtype=torch.float32)
        x = F.conv2d(x, w, b, stride=layer["stride"], padding=layer["pad"])
        x = F.relu(x)
        if i in (0, 1):
            x = F.max_pool2d(x, 2)
    x = x.mean(dim=(2, 3))
    w = torch.tensor(linear["weight"], dtype=torch.float32).reshape(linear["out"], linear["in"])
    b = torch.tensor(linear["bias"], dtype=torch.float32)
    return x @ w.T + b


def main() -> None:
    model = json.loads(MODEL.read_text(encoding="utf-8"))
    classes = model["classes"]
    assets = load_assets()
    assert [a["id"] for a in assets] == classes, "manifest order changed; retrain or realign class ids"
    base = [open_on_paper(a["file"]) for a in assets]
    images, labels = [], []
    for label, image in enumerate(base):
        for index in range(24):
            local = random.Random(SEED + 1000 + label * 100 + index)
            img = augment(image, local, 1.0)
            if local.random() < 0.25:
                from PIL import Image
                img = img.rotate(90, expand=True).resize((SIZE, SIZE), Image.Resampling.BILINEAR)
            images.append(img)
            labels.append(label)
    ood = make_ood()
    with torch.no_grad():
        logits = forward(model, images)
        probs = torch.softmax(logits, dim=1)
        topk = probs.topk(3, dim=1)
        top1 = (topk.indices[:, 0] == torch.tensor(labels)).sum().item()
        top3 = sum(int(labels[i]) in topk.indices[i].tolist() for i in range(len(labels)))
        rows = []
        for i in range(len(labels)):
            pred = int(topk.indices[i, 0])
            p = float(topk.values[i, 0])
            q = float(topk.values[i, 1])
            rows.append({"true": classes[labels[i]], "pred": classes[pred], "correct": pred == labels[i], "p": p, "margin": p - q, "recalled": pred == labels[i]})
        ood_logits = forward(model, ood)
        ood_probs = torch.softmax(ood_logits, dim=1).topk(2, dim=1)
        ood_max = max((float(ood_probs.values[i, 0]) for i in range(len(ood))), default=0)
        ood_margin = max((float(ood_probs.values[i, 0] - ood_probs.values[i, 1]) for i in range(len(ood))), default=0)
    result = {
        "n": len(images), "distinctPerClass": 24, "top1": round(top1 / len(images), 4), "top3": round(top3 / len(images), 4),
        "correctConfidenceP10": round(float(np.percentile([r["p"] for r in rows if r["correct"]], 10)), 4),
        "correctConfidenceMedian": round(float(np.median([r["p"] for r in rows if r["correct"]])), 4),
        "correctMarginP10": round(float(np.percentile([r["margin"] for r in rows if r["correct"]], 10)), 4),
        "oodN": len(ood), "oodMaxProb": round(ood_max, 4), "oodMaxMargin": round(ood_margin, 4),
        "wrongExamples": [{"true": r["true"], "pred": r["pred"], "p": round(r["p"], 4), "gap": round(r["margin"], 4)} for r in rows if not r["correct"]][:15],
        "fallbackAt": {},
    }
    for threshold in (0.90, 0.95, 0.97, 0.98, 0.99):
        positive = sum(1 for r in rows if r["correct"] and r["p"] >= threshold and r["margin"] >= threshold - 0.15)
        result["fallbackAt"][str(threshold)] = {"correctTop1AboveThreshold": positive, "rate": round(positive / len(rows), 4)}
    out = ROOT / ".runtime/recognition-training/eval-report.json"
    out.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(result, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
