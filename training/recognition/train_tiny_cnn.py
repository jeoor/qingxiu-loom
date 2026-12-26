"""Train the tiny local CNN used as a learned recognition fallback.

The 50 verified motifs are too few for a deep CNN, so this trainer:
  * uses the gallery image, the reviewed cutout and the approved display
    derivative as three views of the same class when available;
  * adds a 51st __unknown__ class from held-out source plates, motif collages
    and synthetic textures/backgrounds so out-of-catalog images can be rejected;
  * generates many phone-photo-like views with rotation (including arbitrary
    angles and 90-degree phone orientation), crop, scale, mirroring,
    perspective, cloth/table/paper backgrounds, shadows and glare, white
    balance drift, motion/defocus blur, sensor noise, finger occlusion and
    JPEG compression;
  * trains a 64x64, four-convolution CNN with only ~84k parameters;
  * writes folded weights to src/main/webapp/assets/data/recognition-cnn.json.

The server runs pure-Java inference (no PyTorch/ONNX at runtime, no GPU and no
native dependency). A trained model is only a fallback; if it is missing or
invalid, the existing ORB/RANSAC path keeps working unchanged.

Setup (project rule: Python dependencies via uv):
    uv venv .runtime/recognition-training/.venv --python 3.12
    uv pip install --python .runtime/recognition-training/.venv/Scripts/python.exe \
        --index-url https://download.pytorch.org/whl/cpu torch pillow numpy
Run from the repository root:
    .runtime/recognition-training/.venv/Scripts/python.exe \
        training/recognition/train_tiny_cnn.py
Outputs:
    src/main/webapp/assets/data/recognition-cnn.json
    .runtime/recognition-training/report.json
"""
from __future__ import annotations

import argparse
import io
import json
import math
import random
import sys
import time
from pathlib import Path

print("[青绣训练] 正在导入 numpy / torch / Pillow（首次导入可能较慢，请稍候）...", flush=True)
import numpy as np
import torch
import torch.nn as nn
import torch.nn.functional as F
from PIL import Image, ImageDraw, ImageEnhance, ImageFilter

ROOT = Path(__file__).resolve().parents[2]
WEBAPP = ROOT / "src/main/webapp"
MANIFEST = WEBAPP / "assets/data/media-manifest.json"
DEFAULT_OUT = WEBAPP / "assets/data/recognition-cnn.json"
DEFAULT_REPORT = ROOT / ".runtime/recognition-training/report.json"
PAPER = (247, 245, 239)
SIZE = 64
SEED = 20261225
UNKNOWN_ID = "__unknown__"
MEAN = [0.485, 0.456, 0.406]
STD = [0.229, 0.224, 0.225]
LIGHT_CLOTH_COLORS = [(188, 178, 158), (221, 213, 199), (150, 142, 127), (120, 110, 96)]
DARK_CLOTH_COLORS = [(28, 38, 42), (43, 55, 58), (70, 39, 37), (91, 67, 48), (36, 34, 35)]
TABLE_COLORS = [(89, 61, 42), (118, 84, 56), (72, 55, 43), (143, 112, 81)]
SKIN_COLORS = [(190, 142, 113), (210, 164, 132), (156, 112, 86), (224, 183, 150)]


def status_bar(done: int, total: int, width: int = 26) -> str:
    total = max(1, total)
    ratio = max(0.0, min(1.0, done / total))
    filled = int(round(width * ratio))
    return "[" + "#" * filled + "." * (width - filled) + f"] {done}/{total} {ratio * 100:3.0f}%"


def status_line(label: str, done: int, total: int, started: float | None = None, extra: str = "") -> str:
    line = f"{label} {status_bar(done, total)}"
    if started is not None:
        elapsed = max(0.0, time.time() - started)
        eta = elapsed / done * (total - done) if done > 0 and total > done else 0.0
        line += f" elapsed={elapsed:5.1f}s ETA={eta:5.1f}s"
    if extra:
        line += f" {extra}"
    return line


def show_status(line: str) -> None:
    """In-place progress line; safe on PowerShell/Windows Terminal with -u."""
    sys.stdout.write("\r" + line + " " * 12)
    sys.stdout.flush()


def end_status() -> None:
    sys.stdout.write("\n")
    sys.stdout.flush()


def set_seed(seed: int) -> None:
    random.seed(seed)
    np.random.seed(seed)
    torch.manual_seed(seed)


def load_assets() -> list[dict]:
    """Return exactly the approved catalog assets and every local view of each."""
    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    assets = []
    for row in manifest["assets"]:
        if not row.get("editable") or not row.get("displayAllowed"):
            continue
        views = []
        # The gallery is the primary catalog image. The reviewed cutout and the
        # approved display derivative are the same motif in two more states,
        # not two additional classes.
        candidates = [row.get("gallery"), row.get("cutout")]
        variant = row.get("displayVariant")
        if isinstance(variant, dict):
            candidates.append(variant.get("image"))
        seen = set()
        for relative in candidates:
            if not relative or relative in seen:
                continue
            path = WEBAPP / relative
            if path.is_file():
                views.append(path)
                seen.add(relative)
        if not views:
            continue
        assets.append({"id": row["id"], "label": row.get("label", row["id"]), "views": views})
    assets.sort(key=lambda item: item["id"])
    return assets


def open_on_paper(path: Path, max_edge: int = 512) -> Image.Image:
    image = Image.open(path).convert("RGBA")
    if max(image.size) > max_edge:
        scale = max_edge / max(image.size)
        image = image.resize((max(1, round(image.width * scale)), max(1, round(image.height * scale))),
                             Image.Resampling.LANCZOS)
    background = Image.new("RGBA", image.size, PAPER + (255,))
    return Image.alpha_composite(background, image).convert("RGB")


def open_view(path: Path, max_edge: int = 512) -> Image.Image:
    """Keep alpha so a transparent cutout can be placed on a new background.

    Sources are capped at 512px: the model still sees 64px, and this keeps a
    104-view in-memory cache comfortably inside a 2GB training budget.
    """
    image = Image.open(path).convert("RGBA")
    if max(image.size) > max_edge:
        scale = max_edge / max(image.size)
        image = image.resize((max(1, round(image.width * scale)), max(1, round(image.height * scale))),
                             Image.Resampling.LANCZOS)
    return image


def visible_luma(image: Image.Image) -> float:
    """Mean luminance of non-transparent motif pixels (for contrast-safe backgrounds)."""
    pixels = np.asarray(image)
    if pixels.ndim != 3:
        return 128.0
    if pixels.shape[2] == 4:
        mask = pixels[..., 3] > 32
        if not mask.any():
            return 128.0
        rgb = pixels[..., :3][mask].astype(np.float32)
    else:
        rgb = pixels.reshape(-1, 3).astype(np.float32)
    return float(np.mean(0.299 * rgb[:, 0] + 0.587 * rgb[:, 1] + 0.114 * rgb[:, 2]))


def make_background(rng: random.Random, size: int = SIZE, motif_luma: float | None = None) -> Image.Image:
    """Synthetic table/cloth/paper backgrounds; never tied to a class label."""
    if motif_luma is not None and motif_luma < 95:
        kinds, weights = ("paper", "light_cloth", "table"), (0.35, 0.45, 0.20)
    elif motif_luma is not None and motif_luma > 175:
        kinds, weights = ("dark_cloth", "table", "dark", "paper"), (0.45, 0.25, 0.20, 0.10)
    else:
        kinds, weights = ("dark_cloth", "light_cloth", "table", "paper", "dark"), (0.30, 0.25, 0.20, 0.17, 0.08)
    kind = rng.choices(kinds, weights=weights, k=1)[0]
    yy, xx = np.mgrid[0:size, 0:size].astype(np.float32)
    if kind == "paper":
        base = np.asarray(rng.choice([PAPER, (238, 232, 219), (228, 220, 204)]), dtype=np.float32)
        arr = np.broadcast_to(base, (size, size, 3)).copy()
        arr += np.random.normal(0, rng.uniform(1.2, 3.5), (size, size, 1))
        arr += (rng.uniform(0.015, 0.05) * np.sin(xx * rng.uniform(0.08, 0.3)))[..., None]
    elif kind in ("cloth", "light_cloth", "dark_cloth"):
        palette = LIGHT_CLOTH_COLORS if kind == "light_cloth" else DARK_CLOTH_COLORS
        base = np.asarray(rng.choice(palette), dtype=np.float32)
        weave = np.sin(xx * rng.uniform(0.55, 0.95)) * np.sin(yy * rng.uniform(0.55, 0.95))
        fold = np.sin((xx * rng.uniform(0.025, 0.08) + yy * rng.uniform(-0.05, 0.05)) + rng.uniform(0, 6.28))
        arr = np.broadcast_to(base, (size, size, 3)).copy()
        arr *= 1.0 + rng.uniform(0.025, 0.075) * weave[..., None] + rng.uniform(0.015, 0.05) * fold[..., None]
        arr += np.random.normal(0, rng.uniform(1.0, 4.0), (size, size, 1))
    elif kind == "table":
        base = np.asarray(rng.choice(TABLE_COLORS), dtype=np.float32)
        grain = 0.5 + 0.5 * np.sin(yy * rng.uniform(0.10, 0.28) + rng.uniform(0, 6.28))
        arr = np.broadcast_to(base, (size, size, 3)).copy()
        arr *= (0.82 + rng.uniform(0.12, 0.28) * grain)[..., None]
        arr += np.random.normal(0, rng.uniform(1.2, 4.5), (size, size, 1))
    else:
        base = np.asarray(rng.choice([(22, 25, 28), (35, 37, 40), (49, 45, 43)]), dtype=np.float32)
        arr = np.broadcast_to(base, (size, size, 3)).copy()
        arr *= (0.85 + 0.20 * (xx / max(1, size - 1)))[..., None]
        arr += np.random.normal(0, rng.uniform(1.0, 3.5), (size, size, 1))
    image = Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8), "RGB")
    if rng.random() < 0.45:
        image = image.filter(ImageFilter.GaussianBlur(rng.uniform(0.2, 0.8)))
    return image


def find_coeffs(dst: list[tuple[float, float]], src: list[tuple[float, float]]) -> list[float]:
    """PIL perspective coefficients mapping output(dst) back to source(src)."""
    matrix = []
    for p1, p2 in zip(dst, src):
        matrix.append([p1[0], p1[1], 1, 0, 0, 0, -p2[0] * p1[0], -p2[0] * p1[1]])
        matrix.append([0, 0, 0, p1[0], p1[1], 1, -p2[1] * p1[0], -p2[1] * p1[1]])
    try:
        return np.linalg.solve(np.asarray(matrix, dtype=np.float64),
                               np.asarray(src, dtype=np.float64).reshape(8)).tolist()
    except np.linalg.LinAlgError:
        return [1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0]


def perspective_warp(image: Image.Image, rng: random.Random, strength: float = 1.0) -> Image.Image:
    """Mild keystone/tilt; a phone is not held perfectly parallel to the cloth."""
    if rng.random() >= 0.38:
        return image
    w, h = image.size
    jitter = 0.10 * strength
    dst = [
        (rng.uniform(-jitter, jitter) * w, rng.uniform(-jitter, jitter) * h),
        (w + rng.uniform(-jitter, jitter) * w, rng.uniform(-jitter, jitter) * h),
        (w + rng.uniform(-jitter, jitter) * w, h + rng.uniform(-jitter, jitter) * h),
        (rng.uniform(-jitter, jitter) * w, h + rng.uniform(-jitter, jitter) * h),
    ]
    src = [(0.0, 0.0), (float(w), 0.0), (float(w), float(h)), (0.0, float(h))]
    coeffs = find_coeffs(dst, src)
    fill = tuple(int(v) for v in np.asarray(image).reshape(-1, 3).mean(axis=0))
    return image.transform(
        (w, h), Image.Transform.PERSPECTIVE, coeffs,
        resample=Image.Resampling.BILINEAR, fillcolor=fill,
    )


def paste_with_shadow(canvas: Image.Image, layer: Image.Image, pos: tuple[int, int],
                      rng: random.Random) -> Image.Image:
    """Paste an RGBA motif and optionally a soft cast shadow onto the background."""
    alpha = layer.getchannel("A")
    if alpha.getextrema()[0] < 250 and rng.random() < 0.65:
        shadow_alpha = alpha.filter(ImageFilter.GaussianBlur(rng.uniform(1.2, 3.2)))
        shadow = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
        dx = rng.randint(-4, 6)
        dy = rng.randint(2, 7)
        shadow.paste((0, 0, 0, rng.randint(35, 90)), (pos[0] + dx, pos[1] + dy), shadow_alpha)
        canvas = Image.alpha_composite(canvas.convert("RGBA"), shadow).convert("RGB")
    canvas.paste(layer, pos, layer)
    return canvas


def motion_blur(image: Image.Image, rng: random.Random) -> Image.Image:
    """Short directional blur for hand movement; kept very small for a 64px model."""
    if rng.random() >= 0.20:
        return image
    direction = rng.choice((0, 45, 90, 135))
    points = {
        0: [(i, 2) for i in range(5)],
        45: [(i, i) for i in range(5)],
        90: [(2, i) for i in range(5)],
        135: [(i, 4 - i) for i in range(5)],
    }[direction]
    weights = [0.0] * 25
    for x, y in points:
        weights[y * 5 + x] = 1.0
    return image.filter(ImageFilter.Kernel((5, 5), weights, scale=float(len(points))))


def jpeg_roundtrip(image: Image.Image, rng: random.Random) -> Image.Image:
    """Simulate a phone/gallery JPEG (including chroma subsampling losses)."""
    if rng.random() >= 0.35:
        return image
    buffer = io.BytesIO()
    image.save(buffer, "JPEG", quality=rng.randint(32, 92),
               subsampling=rng.choice((0, 1, 2)))
    buffer.seek(0)
    with Image.open(buffer) as decoded:
        return decoded.convert("RGB")


def make_random_texture(rng: random.Random) -> Image.Image:
    """Backgrounds and random marks that are not any one of the 50 catalog motifs."""
    image = make_background(rng, SIZE)
    draw = ImageDraw.Draw(image, "RGBA")
    for _ in range(rng.randint(4, 14)):
        color = (rng.randint(0, 255), rng.randint(0, 255), rng.randint(0, 255), rng.randint(80, 215))
        kind = rng.choice(("line", "ellipse", "rect"))
        if kind == "line":
            x1, y1 = rng.randint(0, SIZE), rng.randint(0, SIZE)
            x2, y2 = rng.randint(0, SIZE), rng.randint(0, SIZE)
            draw.line((x1, y1, x2, y2), fill=color, width=rng.randint(1, 5))
        elif kind == "ellipse":
            x1, y1 = rng.randint(0, SIZE), rng.randint(0, SIZE)
            x2, y2 = rng.randint(0, SIZE), rng.randint(0, SIZE)
            draw.ellipse((min(x1, x2), min(y1, y2), max(x1, x2), max(y1, y2)), fill=color)
        else:
            x1, y1 = rng.randint(0, SIZE), rng.randint(0, SIZE)
            x2, y2 = rng.randint(0, SIZE), rng.randint(0, SIZE)
            draw.rectangle((min(x1, x2), min(y1, y2), max(x1, x2), max(y1, y2)), fill=color)
    if rng.random() < 0.45:
        image = image.filter(ImageFilter.GaussianBlur(rng.uniform(0.2, 1.1)))
    return jpeg_roundtrip(image, rng)


def make_solid_or_noise(rng: random.Random) -> Image.Image:
    """Hard OOD probes: pure colour fields and camera-like noise, not a motif."""
    if rng.random() < 0.55:
        color = np.asarray([rng.randint(0, 255) for _ in range(3)], dtype=np.float32)
        arr = np.broadcast_to(color, (SIZE, SIZE, 3)).copy()
        arr += np.random.normal(0, rng.uniform(1.0, 10.0), (SIZE, SIZE, 1))
        image = Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8), "RGB")
    else:
        image = Image.effect_noise((SIZE, SIZE), rng.randint(10, 80)).convert("RGB")
    if rng.random() < 0.5:
        image = ImageEnhance.Brightness(image).enhance(rng.uniform(0.7, 1.3))
    return jpeg_roundtrip(image, rng)


def make_mosaic_negative(rng: random.Random, known_base: list[list[Image.Image]]) -> Image.Image:
    """Hard negative: a collage of several known motifs; it is not any single catalog item."""
    canvas = make_background(rng, SIZE).convert("RGBA")
    for _ in range(rng.randint(2, 4)):
        views = rng.choice(known_base)
        source = rng.choice(views)
        w, h = source.size
        cw, ch = max(8, int(w * rng.uniform(0.5, 1.0))), max(8, int(h * rng.uniform(0.5, 1.0)))
        sx, sy = rng.randint(0, max(0, w - cw)), rng.randint(0, max(0, h - ch))
        piece = source.crop((sx, sy, sx + cw, sy + ch))
        target = rng.randint(max(12, SIZE // 5), max(22, SIZE // 2))
        piece = piece.resize((target, target), Image.Resampling.BILINEAR)
        piece = piece.rotate(rng.uniform(-180, 180), expand=True, fillcolor=(0, 0, 0, 0))
        x = rng.randint(-target // 2, SIZE - target // 2)
        y = rng.randint(-target // 2, SIZE - target // 2)
        canvas.paste(piece, (x, y), piece)
    return jpeg_roundtrip(canvas.convert("RGB"), rng)


def make_unknown_image(rng: random.Random, known_base: list[list[Image.Image]],
                       plate_images: list[Image.Image]) -> Image.Image:
    """Mix out-of-gallery plates, hard collage negatives and synthetic textures."""
    roll = rng.random()
    if plate_images and roll < 0.45:
        return augment(rng.choice(plate_images).convert("RGBA"), rng, 1.0)
    if known_base and roll < 0.70:
        return make_mosaic_negative(rng, known_base)
    if roll < 0.88:
        return make_random_texture(rng)
    return make_solid_or_noise(rng)


def write_preview(assets: list[dict], base: list[list[Image.Image]], path: Path,
                  seed: int, classes: int = 6, samples: int = 5) -> None:
    """Write a small contact sheet so the user can inspect the actual 64px training views."""
    if not base:
        return
    count = max(1, min(classes, len(base)))
    step = max(1, len(base) // count)
    chosen = list(range(0, len(base), step))[:count]
    sheet = Image.new("RGB", (SIZE * samples, SIZE * count), (255, 255, 255))
    for row, index in enumerate(chosen):
        views = base[index]
        for col in range(samples):
            rng = random.Random(seed + row * 1000 + col)
            view = views[rng.randrange(len(views))]
            sheet.paste(augment(view, rng, 1.0), (col * SIZE, row * SIZE))
    path.parent.mkdir(parents=True, exist_ok=True)
    sheet.save(path)
    print(f"       preview: {path} ({', '.join(assets[i]['id'] for i in chosen)})", flush=True)


def random_angle(rng: random.Random, strength: float) -> float:
    """Cover phone rotation, small skew and genuinely arbitrary angles."""
    roll = rng.random()
    if roll < 0.30:
        return rng.uniform(-28, 28) * strength
    if roll < 0.78:
        return rng.choice([0, 90, 180, 270]) + rng.uniform(-12, 12) * strength
    return rng.uniform(-180, 180)


def augment(image: Image.Image, rng: random.Random, strength: float = 1.0) -> Image.Image:
    """Return a square phone-photo-like view, not just a rotated clean asset.

    A transparent cutout receives a random cloth/table/paper background and a
    soft cast shadow. Opaque views keep their own source background but still
    receive perspective, lighting, glare/shadow, motion blur, noise and JPEG
    losses. The same random background pool is shared by every class.
    """
    angle = random_angle(rng, strength)
    scale = rng.uniform(0.68, 1.32) if strength >= 0.9 else rng.uniform(0.78, 1.20)
    crop = rng.uniform(0.68, 1.0) if strength >= 0.9 else rng.uniform(0.80, 1.0)
    w, h = image.size
    cw, ch = max(8, int(w * crop)), max(8, int(h * crop))
    sx = max(0, (w - cw) // 2 + rng.randint(-max(1, (w - cw) // 4), max(1, (w - cw) // 4)))
    sy = max(0, (h - ch) // 2 + rng.randint(-max(1, (h - ch) // 4), max(1, (h - ch) // 4)))
    cropped = image.crop((sx, sy, min(w, sx + cw), min(h, sy + ch)))

    canvas = make_background(rng, SIZE, visible_luma(image))
    cover = max(SIZE / cropped.width, SIZE / cropped.height) * scale
    nw, nh = max(1, int(cropped.width * cover)), max(1, int(cropped.height * cover))
    resized = cropped.resize((nw, nh), Image.Resampling.BILINEAR)
    if rng.random() < 0.20:
        resized = resized.transpose(Image.Transpose.FLIP_LEFT_RIGHT)
    rotated = resized.rotate(angle, resample=Image.Resampling.BILINEAR, expand=True,
                             fillcolor=(0, 0, 0, 0))
    tx = int(rng.uniform(-0.10, 0.10) * SIZE)
    ty = int(rng.uniform(-0.10, 0.10) * SIZE)
    canvas = paste_with_shadow(
        canvas, rotated, ((SIZE - rotated.width) // 2 + tx, (SIZE - rotated.height) // 2 + ty), rng)

    # Small shear plus real keystone perspective from a handheld camera.
    if rng.random() < 0.30:
        shear = rng.uniform(-0.12, 0.12) * strength
        fill = tuple(int(v) for v in np.asarray(canvas).reshape(-1, 3).mean(axis=0))
        canvas = canvas.transform(
            (SIZE, SIZE), Image.Transform.AFFINE,
            (1, shear, -shear * SIZE / 2, 0, 1, 0),
            resample=Image.Resampling.BILINEAR, fillcolor=fill,
        )
    canvas = perspective_warp(canvas, rng, strength)

    canvas = ImageEnhance.Brightness(canvas).enhance(rng.uniform(0.80, 1.20))
    canvas = ImageEnhance.Contrast(canvas).enhance(rng.uniform(0.78, 1.28))
    canvas = ImageEnhance.Color(canvas).enhance(rng.uniform(0.72, 1.28))

    # Uneven room light, vignetting, and phone white-balance/exposure drift.
    pixels = np.asarray(canvas).astype(np.float32)
    yy, xx = np.mgrid[0:SIZE, 0:SIZE].astype(np.float32)
    theta = rng.uniform(0, np.pi * 2)
    grad = (np.cos(theta) * (xx - SIZE / 2) / SIZE
            + np.sin(theta) * (yy - SIZE / 2) / SIZE)
    pixels *= (1.0 + rng.uniform(0.07, 0.26) * strength * grad)[..., None]
    radius = np.sqrt(((xx - SIZE / 2) / (SIZE / 2)) ** 2
                     + ((yy - SIZE / 2) / (SIZE / 2)) ** 2) / np.sqrt(2.0)
    pixels *= (1.0 - rng.uniform(0.04, 0.22) * radius ** 2)[..., None]
    pixels *= np.asarray([rng.uniform(0.88, 1.10), rng.uniform(0.93, 1.06),
                          rng.uniform(0.86, 1.14)], dtype=np.float32)
    canvas = Image.fromarray(np.clip(pixels, 0, 255).astype(np.uint8), "RGB")

    # A soft shadow and a small specular hot spot mimic a phone held over cloth.
    if rng.random() < 0.42:
        overlay = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
        draw = ImageDraw.Draw(overlay)
        cx, cy = rng.randint(0, SIZE), rng.randint(0, SIZE)
        rx, ry = rng.randint(SIZE // 8, SIZE // 2), rng.randint(SIZE // 8, SIZE // 2)
        draw.ellipse((cx - rx, cy - ry, cx + rx, cy + ry),
                     fill=(0, 0, 0, rng.randint(12, 36)))
        overlay = overlay.filter(ImageFilter.GaussianBlur(rng.uniform(2.5, 6.0)))
        canvas = Image.alpha_composite(canvas.convert("RGBA"), overlay).convert("RGB")
    if rng.random() < 0.25:
        overlay = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
        draw = ImageDraw.Draw(overlay)
        cx, cy = rng.randint(0, SIZE), rng.randint(0, SIZE)
        rx, ry = rng.randint(SIZE // 10, SIZE // 3), rng.randint(SIZE // 10, SIZE // 3)
        draw.ellipse((cx - rx, cy - ry, cx + rx, cy + ry),
                     fill=(255, 248, 226, rng.randint(18, 55)))
        overlay = overlay.filter(ImageFilter.GaussianBlur(rng.uniform(2.0, 5.0)))
        canvas = Image.alpha_composite(canvas.convert("RGBA"), overlay).convert("RGB")

    canvas = motion_blur(canvas, rng)
    if rng.random() < 0.35:
        canvas = canvas.filter(ImageFilter.GaussianBlur(rng.uniform(0.3, 1.2)))
    if rng.random() < 0.35:
        pixels = np.asarray(canvas).astype(np.float32)
        pixels += np.random.normal(0, rng.uniform(2, 8), pixels.shape)
        canvas = Image.fromarray(np.clip(pixels, 0, 255).astype(np.uint8))
    if rng.random() < 0.16:
        # Simulate a small occluding stitch or phone shadow without destroying
        # most of the motif.
        draw = ImageDraw.Draw(canvas, "RGBA")
        x = rng.randint(0, SIZE - 1)
        y = rng.randint(0, SIZE - 1)
        draw.rectangle(
            [x, y, min(SIZE - 1, x + rng.randint(4, SIZE // 5)),
             min(SIZE - 1, y + rng.randint(4, SIZE // 5))],
            fill=(40, 43, 42, rng.randint(80, 180)),
        )
    if rng.random() < 0.10:
        # A fingertip at an edge; common in hand-held photos.
        overlay = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
        draw = ImageDraw.Draw(overlay)
        edge = rng.choice(("left", "right", "top", "bottom"))
        if edge == "left":
            y1 = rng.randint(0, SIZE - 8)
            box = (-SIZE // 4, y1, rng.randint(SIZE // 5, SIZE // 2), rng.randint(y1 + 8, SIZE))
        elif edge == "right":
            y1 = rng.randint(0, SIZE - 8)
            box = (SIZE - rng.randint(SIZE // 5, SIZE // 2), y1,
                   SIZE + SIZE // 4, rng.randint(y1 + 8, SIZE))
        elif edge == "top":
            x1 = rng.randint(0, SIZE - 8)
            box = (x1, -SIZE // 4, rng.randint(x1 + 8, SIZE), rng.randint(SIZE // 5, SIZE // 2))
        else:
            x1 = rng.randint(0, SIZE - 8)
            box = (x1, SIZE - rng.randint(SIZE // 5, SIZE // 2),
                   rng.randint(x1 + 8, SIZE), SIZE + SIZE // 4)
        draw.ellipse(box, fill=rng.choice(SKIN_COLORS) + (rng.randint(120, 210),))
        overlay = overlay.filter(ImageFilter.GaussianBlur(rng.uniform(1.5, 3.5)))
        canvas = Image.alpha_composite(canvas.convert("RGBA"), overlay).convert("RGB")
    canvas = jpeg_roundtrip(canvas, rng)
    return canvas


def to_tensor(image: Image.Image) -> torch.Tensor:
    pixels = np.asarray(image.resize((SIZE, SIZE), Image.Resampling.BILINEAR), dtype=np.float32) / 255.0
    pixels = (pixels - np.asarray(MEAN, dtype=np.float32)) / np.asarray(STD, dtype=np.float32)
    return torch.from_numpy(pixels.transpose(2, 0, 1))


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


class ManualAdamW:
    """Small AdamW without importing torch.optim.

    torch.optim.AdamW pulls in torch._dynamo/sympy on first use in some CPU
    wheels; on a slow Windows disk that can look like a multi-minute hang
    exactly after data preparation. This tiny optimizer keeps the same
    decoupled weight-decay update and lets training start immediately.
    """

    def __init__(self, parameters, lr: float, betas: tuple[float, float] = (0.9, 0.999),
                 eps: float = 1e-8, weight_decay: float = 2e-4):
        self.params = [p for p in parameters if p.requires_grad]
        self.lr = lr
        self.beta1, self.beta2 = betas
        self.eps = eps
        self.weight_decay = weight_decay
        self.step_count = 0
        self.m = [torch.zeros_like(p) for p in self.params]
        self.v = [torch.zeros_like(p) for p in self.params]

    def zero_grad(self) -> None:
        for param in self.params:
            param.grad = None

    def set_lr(self, lr: float) -> None:
        self.lr = lr

    def step(self) -> None:
        self.step_count += 1
        bias_correction1 = 1.0 - self.beta1 ** self.step_count
        bias_correction2 = 1.0 - self.beta2 ** self.step_count
        with torch.no_grad():
            for param, first, second in zip(self.params, self.m, self.v):
                if param.grad is None:
                    continue
                grad = param.grad
                if self.weight_decay:
                    param.mul_(1.0 - self.lr * self.weight_decay)
                first.mul_(self.beta1).add_(grad, alpha=1.0 - self.beta1)
                second.mul_(self.beta2).addcmul_(grad, grad, value=1.0 - self.beta2)
                denom = (second.sqrt() / math.sqrt(bias_correction2)).add_(self.eps)
                param.addcdiv_(first, denom, value=-self.lr / bias_correction1)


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


def export_model(model: TinyCnn, classes: list[str], metrics: dict, thresholds: dict, output: Path) -> None:
    layers = []
    for conv, bn, name, pool in [
        (model.conv1, model.bn1, "conv1", True),
        (model.conv2, model.bn2, "conv2", True),
        (model.conv3, model.bn3, "conv3", False),
        (model.conv4, model.bn4, "conv4", True),
    ]:
        w, b = fold_conv_bn(conv, bn)
        layers.append({
            "type": "conv", "name": name, "in": int(w.shape[1]), "out": int(w.shape[0]),
            "kernel": int(w.shape[2]), "stride": int(conv.stride[0]), "pad": int(conv.padding[0]),
            "pool": pool, "weight": w.reshape(-1).round(5).tolist(), "bias": b.round(5).tolist(),
        })
    fc_w = model.fc.weight.detach().numpy().astype(np.float32)
    fc_b = model.fc.bias.detach().numpy().astype(np.float32)
    layers.append({
        "type": "linear", "name": "fc", "in": int(fc_w.shape[1]), "out": int(fc_w.shape[0]),
        "weight": fc_w.reshape(-1).round(5).tolist(), "bias": fc_b.round(5).tolist(),
    })
    payload = {
        "version": "tiny-cnn-v2",
        "enabled": True,
        "status": "trained",
        "input": SIZE,
        "mean": MEAN,
        "std": STD,
        "classes": classes,
        "layers": layers,
        "thresholds": thresholds,
        "training": metrics,
    }
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(payload, ensure_ascii=False, separators=(",", ":")) + "\n", encoding="utf-8")


def make_ood(plate_paths: list[Path] | None = None) -> list[Image.Image]:
    """Unseen source-page imagery and synthetic non-motif backgrounds for a sanity check."""
    out: list[Image.Image] = []
    plates = plate_paths if plate_paths is not None else sorted(
        (WEBAPP / "assets/images/plates").glob("*.jpg"))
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


@torch.no_grad()
def evaluate(model: TinyCnn, images: list[Image.Image], labels: list[int],
             classes: list[str], ood: list[Image.Image], phase: str = "") -> dict:
    model.eval()
    top1 = top3 = 0
    correct_conf = []
    correct_margins = []
    wrong = []
    started = time.time()
    total_batches = (len(images) + 63) // 64
    for batch_index, start in enumerate(range(0, len(images), 64), 1):
        batch = torch.stack([to_tensor(img) for img in images[start:start + 64]])
        probs = torch.softmax(model(batch), dim=1)
        top = probs.topk(3, dim=1)
        for i in range(batch.shape[0]):
            label = labels[start + i]
            pred = int(top.indices[i, 0])
            p = float(top.values[i, 0])
            q = float(top.values[i, 1])
            if pred == label:
                top1 += 1
                correct_conf.append(p)
                correct_margins.append(p - q)
            else:
                wrong.append({
                    "label": classes[label], "pred": classes[pred],
                    "p": round(p, 4), "gap": round(p - q, 4),
                })
            if label in top.indices[i].tolist():
                top3 += 1
        seen = min(batch_index * 64, len(images))
        if phase:
            show_status(status_line(
                f"       {phase}", batch_index, total_batches, started,
                f"top1={top1 / max(1, seen):.4f} top3={top3 / max(1, seen):.4f}",
            ))
    if phase:
        end_status()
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
        "correctConfidenceMedian": round(float(np.median(correct_conf)) if correct_conf else 0, 4),
        "correctConfidenceP10": round(float(np.percentile(correct_conf, 10)) if correct_conf else 0, 4),
        "correctMarginP10": round(float(np.percentile(correct_margins, 10)) if correct_margins else 0, 4),
        "wrong": wrong[:12],
        "oodN": len(ood_probs),
        "oodMaxProb": round(max((p for p, _ in ood_probs), default=0), 4),
        "oodMaxProbP95": round(float(np.percentile([p for p, _ in ood_probs], 95)) if ood_probs else 0, 4),
        "oodMaxMargin": round(max((m for _, m in ood_probs), default=0), 4),
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--per-class", type=int, default=160, help="training views per known class")
    parser.add_argument("--val-per-class", type=int, default=24)
    parser.add_argument("--test-per-class", type=int, default=32)
    parser.add_argument("--epochs", type=int, default=40)
    parser.add_argument("--batch-size", type=int, default=32)
    parser.add_argument("--threads", type=int, default=2)
    parser.add_argument("--seed", type=int, default=SEED)
    parser.add_argument("--output", type=Path, default=DEFAULT_OUT)
    parser.add_argument("--report", type=Path, default=DEFAULT_REPORT)
    parser.add_argument("--preview", type=Path, default=None, help="write a contact sheet of actual augmented training views")
    parser.add_argument("--preview-only", action="store_true", help="write --preview and exit without training")
    parser.add_argument("--preview-classes", type=int, default=6)
    parser.add_argument("--preview-samples", type=int, default=5)
    parser.add_argument("--unknown-samples", type=int, default=2400, help="negative/unknown training views")
    parser.add_argument("--unknown-val", type=int, default=500, help="unknown validation views")
    parser.add_argument("--unknown-test", type=int, default=800, help="unknown test views")
    args = parser.parse_args()
    if args.preview_only and args.preview is None:
        args.preview = ROOT / ".runtime/recognition-training/preview-augment.png"
    set_seed(args.seed)
    torch.set_num_threads(max(1, args.threads))
    print(f"[1/5] 读取素材清单... (python={sys.version.split()[0]}, torch={torch.__version__}, threads={args.threads})", flush=True)
    assets = load_assets()
    if not assets:
        raise SystemExit("No assets loaded. Run from the repository root.")
    classes = [a["id"] for a in assets] + [UNKNOWN_ID]
    unknown_label = len(assets)
    print(f"       assets={len(assets)} classes={len(classes)} (含 unknown) "
          f"views={sum(len(a['views']) for a in assets)}", flush=True)
    base = [[open_view(path) for path in a["views"]] for a in assets]
    plate_paths = sorted((WEBAPP / "assets/images/plates").glob("*.jpg"))
    heldout_plates = plate_paths[::5]
    train_plates = [p for p in plate_paths if p not in set(heldout_plates)]
    train_plate_images = [open_on_paper(p) for p in train_plates]
    eval_plate_images = [open_on_paper(p) for p in heldout_plates]
    print(f"       unknown sources: trainPlates={len(train_plate_images)} "
          f"evalPlates={len(eval_plate_images)}", flush=True)
    if args.preview:
        write_preview(assets, base, args.preview, args.seed, args.preview_classes, args.preview_samples)
        if args.preview_only:
            return

    print(f"[2/5] 生成增强图（只是数据准备，不是训练评估）："
          f"训练 {args.per_class}/类，验证 {args.val_per_class}/类，测试 {args.test_per_class}/类...",
          flush=True)
    rng = random.Random(args.seed)
    train_images: list[Image.Image] = []
    train_labels: list[int] = []
    train_started = time.time()
    for label, views in enumerate(base):
        for _ in range(args.per_class):
            view = rng.choice(views)
            train_images.append(augment(view, rng, 1.0))
            train_labels.append(label)
        show_status(status_line("       训练视图", label + 1, len(base), train_started,
                                f"images={len(train_images)} class={classes[label]}"))
    end_status()
    val_images: list[Image.Image] = []
    val_labels: list[int] = []
    val_started = time.time()
    for label, views in enumerate(base):
        local = random.Random(args.seed + 5000 + label * 1000)
        for _ in range(args.val_per_class):
            val_images.append(augment(local.choice(views), local, 0.75))
            val_labels.append(label)
        show_status(status_line("       验证视图", label + 1, len(base), val_started,
                                f"images={len(val_images)} class={classes[label]}"))
    end_status()
    test_images: list[Image.Image] = []
    test_labels: list[int] = []
    test_started = time.time()
    for label, views in enumerate(base):
        local = random.Random(args.seed + 9000 + label * 1000)
        for _ in range(args.test_per_class):
            img = augment(local.choice(views), local, 1.0)
            if local.random() < 0.25:
                img = img.rotate(90, expand=True).resize((SIZE, SIZE), Image.Resampling.BILINEAR)
            test_images.append(img)
            test_labels.append(label)
        show_status(status_line("       测试集增强", label + 1, len(base), test_started,
                                f"images={len(test_images)} class={classes[label]}"))
    end_status()

    unknown_rng = random.Random(args.seed + 13000)
    unknown_started = time.time()
    for index in range(args.unknown_samples):
        train_images.append(make_unknown_image(unknown_rng, base, train_plate_images))
        train_labels.append(unknown_label)
        if index + 1 == args.unknown_samples or (index + 1) % max(1, args.unknown_samples // 8) == 0:
            show_status(status_line(
                "       未知类训练", index + 1, args.unknown_samples, unknown_started,
                f"images={index + 1} mix=plates/collage/texture",
            ))
    end_status()
    unknown_val_images: list[Image.Image] = []
    unknown_val_labels: list[int] = []
    unknown_val_rng = random.Random(args.seed + 17000)
    unknown_val_started = time.time()
    for index in range(args.unknown_val):
        unknown_val_images.append(make_unknown_image(unknown_val_rng, base, eval_plate_images))
        unknown_val_labels.append(unknown_label)
        if index + 1 == args.unknown_val or (index + 1) % max(1, args.unknown_val // 5) == 0:
            show_status(status_line(
                "       未知类验证", index + 1, args.unknown_val, unknown_val_started,
                f"images={index + 1}",
            ))
    end_status()
    unknown_test_images: list[Image.Image] = []
    unknown_test_labels: list[int] = []
    unknown_test_rng = random.Random(args.seed + 21000)
    unknown_test_started = time.time()
    for index in range(args.unknown_test):
        unknown_test_images.append(make_unknown_image(unknown_test_rng, base, eval_plate_images))
        unknown_test_labels.append(unknown_label)
        if index + 1 == args.unknown_test or (index + 1) % max(1, args.unknown_test // 5) == 0:
            show_status(status_line(
                "       未知类测试", index + 1, args.unknown_test, unknown_test_started,
                f"images={index + 1}",
            ))
    end_status()

    ood = make_ood(heldout_plates)
    print(f"       数据准备完成：knownTrain={len(train_images) - args.unknown_samples} "
          f"unknownTrain={args.unknown_samples} knownVal={len(val_images)} "
          f"unknownVal={len(unknown_val_images)} knownTest={len(test_images)} "
          f"unknownTest={len(unknown_test_images)} ood={len(ood)}；下一阶段 [3/5] 开始训练",
          flush=True)

    print("[3/5] 初始化模型与优化器...", flush=True)
    model = TinyCnn(len(classes))
    base_lr = 2.5e-3
    optimizer = ManualAdamW(model.parameters(), lr=base_lr, weight_decay=2e-4)
    best_state = None
    best_val = -1.0
    t0 = time.time()
    print(f"[3/5] 开始训练：{args.epochs} 轮，batch={args.batch_size}，训练图 {len(train_images)} 张", flush=True)
    for epoch in range(args.epochs):
        lr = 0.5 * base_lr * (1.0 + math.cos(math.pi * epoch / max(1, args.epochs)))
        optimizer.set_lr(lr)
        model.train()
        order = list(range(len(train_images)))
        random.Random(args.seed + epoch).shuffle(order)
        total_loss = 0.0
        total_batches = (len(order) + args.batch_size - 1) // args.batch_size
        epoch_started = time.time()
        print(f"       Epoch {epoch + 1}/{args.epochs} 开始（{total_batches} 个 batch，"
              f"已用 {time.time() - t0:.1f}s）", flush=True)
        for batch_index, start in enumerate(range(0, len(order), args.batch_size), 1):
            idx = order[start:start + args.batch_size]
            batch = torch.stack([to_tensor(train_images[i]) for i in idx])
            labels = torch.tensor([train_labels[i] for i in idx], dtype=torch.long)
            optimizer.zero_grad()
            loss = F.cross_entropy(model(batch), labels, label_smoothing=0.05)
            loss.backward()
            optimizer.step()
            total_loss += loss.detach().item() * len(idx)
            processed = min(batch_index * args.batch_size, len(order))
            show_status(status_line(
                f"       Epoch {epoch + 1:2d}/{args.epochs}",
                batch_index, total_batches, epoch_started,
                f"loss={total_loss / processed:.4f} lr={lr:.2e} best={best_val:.4f}",
            ))
        end_status()
        model.eval()
        correct = 0
        val_started = time.time()
        val_batches = (len(val_images) + 63) // 64
        with torch.no_grad():
            for val_index, start in enumerate(range(0, len(val_images), 64), 1):
                batch = torch.stack([to_tensor(img) for img in val_images[start:start + 64]])
                pred = model(batch).argmax(dim=1).tolist()
                correct += sum(pred[i] == val_labels[start + i] for i in range(len(pred)))
                seen = min(val_index * 64, len(val_images))
                show_status(status_line(
                    f"       Epoch {epoch + 1:2d}/{args.epochs} val",
                    val_index, val_batches, val_started, f"acc={correct / max(1, seen):.4f}",
                ))
        end_status()
        val_acc = correct / len(val_images)
        if val_acc > best_val:
            best_val = val_acc
            best_state = {k: v.detach().clone() for k, v in model.state_dict().items()}
        print(f"       Epoch {epoch + 1}/{args.epochs} 完成：loss={total_loss / len(order):.4f} "
              f"val_acc={val_acc:.4f} best={best_val:.4f} elapsed={time.time() - t0:.1f}s", flush=True)
    model.load_state_dict(best_state)

    print("[4/5] 计算验证/测试指标与阈值...", flush=True)
    val_metrics = evaluate(model, val_images, val_labels, classes, ood, phase="验证集")
    test_metrics = evaluate(model, test_images, test_labels, classes, ood, phase="测试集")
    unknown_val_metrics = evaluate(model, unknown_val_images, unknown_val_labels, classes, ood, phase="未知验证")
    unknown_test_metrics = evaluate(model, unknown_test_images, unknown_test_labels, classes, ood, phase="未知测试")
    print("val", json.dumps({k: v for k, v in val_metrics.items() if k != "wrong"}, ensure_ascii=False))
    print("test", json.dumps({k: v for k, v in test_metrics.items() if k != "wrong"}, ensure_ascii=False))
    print("unknownVal", json.dumps({k: v for k, v in unknown_val_metrics.items() if k != "wrong"}, ensure_ascii=False))
    print("unknownTest", json.dumps({k: v for k, v in unknown_test_metrics.items() if k != "wrong"}, ensure_ascii=False))

    # Calibrate on held-out known views. The unknown class is the first-line
    # rejection signal; these lower bounds mainly protect the ORB fallback from
    # accepting a weakly classified known candidate. Caps are intentionally
    # below the old closed-set thresholds because the earlier calibration
    # rejected too many legitimate display-derivative queries.
    min_prob = max(0.10, min(0.35, round(val_metrics["correctConfidenceP10"] - 0.02, 3)))
    min_margin = max(0.02, min(0.10, round(val_metrics["correctMarginP10"] - 0.01, 3)))
    thresholds = {"minProb": min_prob, "minMargin": min_margin}
    metrics = {
        "val": {k: v for k, v in val_metrics.items() if k not in ("wrong",)},
        "test": {k: v for k, v in test_metrics.items() if k not in ("wrong",)},
        "unknownVal": {k: v for k, v in unknown_val_metrics.items() if k not in ("wrong",)},
        "unknownTest": {k: v for k, v in unknown_test_metrics.items() if k not in ("wrong",)},
        "thresholds": thresholds,
        "trainSamples": len(train_images),
        "valSamples": len(val_images),
        "testSamples": len(test_images),
        "unknownTrainSamples": args.unknown_samples,
        "unknownValSamples": len(unknown_val_images),
        "unknownTestSamples": len(unknown_test_images),
        "views": sum(len(a["views"]) for a in assets),
        "anglePolicy": "small(-28..28), 90-degree+jitter, arbitrary(-180..180)",
        "unknownPolicy": "plates held out from training + 2-4 motif collages + synthetic textures/backgrounds + pure colours/noise",
        "note": "51-class model with __unknown__ rejection; same-source augmentation metrics, not independent phone photos",
    }
    print(f"[5/5] 导出模型与报告... thresholds={thresholds}", flush=True)
    export_model(model, classes, metrics, thresholds, args.output)
    report = {
        "assets": len(assets), "classes": classes, "epochs": args.epochs,
        "bestVal": best_val, "trainSamples": len(train_images),
        "valSamples": len(val_images), "testSamples": len(test_images),
        "unknownTrainSamples": args.unknown_samples,
        "unknownValSamples": len(unknown_val_images),
        "unknownTestSamples": len(unknown_test_images),
        "val": val_metrics, "test": test_metrics,
        "unknownVal": unknown_val_metrics, "unknownTest": unknown_test_metrics,
        "thresholds": thresholds,
        "unknownPolicy": "held-out plates + motif collages + random textures/backgrounds + pure colours/noise",
        "elapsedSeconds": round(time.time() - t0, 1),
    }
    args.report.parent.mkdir(parents=True, exist_ok=True)
    args.report.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"训练完成：{args.output}，总耗时 {time.time() - t0:.1f}s", flush=True)


if __name__ == "__main__":
    main()
