"""Recolor the approved raster silhouette with local ImageMagick; no generation.

Run: python -S scripts/correct_brand_colors.py
Only Python's standard library and the already installed magick CLI are used.
"""

import json
import shutil
import subprocess
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
OUTPUT = ROOT / "output"
SOURCE = OUTPUT / "qingxiu-logo-transparent-v6.png"
GOLD = (199, 164, 109)  # #C7A46D, sRGB
INDIGO = (24, 46, 67)  # #182E43, sRGB
SIZE = 1024
ALPHA_LUT = bytes(0 if a <= 3 else 255 if a >= 252 else a for a in range(256))


def main():
    magick = shutil.which("magick")
    if not magick:
        raise SystemExit("Existing ImageMagick executable 'magick' was not found.")
    if not SOURCE.is_file():
        raise SystemExit(f"Missing source: {SOURCE}")

    def run(*args, data=None):
        return subprocess.run(
            [magick, *map(str, args)], input=data, stdout=subprocess.PIPE,
            stderr=subprocess.PIPE, check=True,
        ).stdout

    def rgba(path):
        return run(path, "-colorspace", "sRGB", "-depth", "8", "rgba:-")

    dimensions = run("identify", "-format", "%w %h", SOURCE).decode("ascii")
    if dimensions != f"{SIZE} {SIZE}":
        raise SystemExit(f"Expected 1024x1024 source, received {dimensions}.")

    original = rgba(SOURCE)
    if len(original) != SIZE * SIZE * 4:
        raise SystemExit("Unexpected decoded RGBA byte count.")
    source_alpha = original[3::4]
    corrected_alpha = source_alpha.translate(ALPHA_LUT)
    corrected = bytearray(len(original))
    # Preserve the existing antialiasing; normalize only alpha very near 0/255.
    for channel, value in enumerate(GOLD):
        # Clear invisible RGB so previewers that mishandle alpha show no color field.
        channel_lut = bytes(0 if a == 0 else value for a in range(256))
        corrected[channel::4] = corrected_alpha.translate(channel_lut)
    corrected[3::4] = corrected_alpha

    logo = OUTPUT / "qingxiu-logo-transparent-v7.png"
    favicon = OUTPUT / "qingxiu-favicon-indigo-v7.png"
    preview = OUTPUT / "qingxiu-favicon-preview-64-v7.png"
    run("-size", f"{SIZE}x{SIZE}", "-depth", "8", "rgba:-",
        "-set", "colorspace", "sRGB", "-strip", f"PNG32:{logo}", data=corrected)
    run(logo, "-background", "#182E43", "-alpha", "remove", "-alpha", "off",
        "-strip", f"PNG32:{favicon}")
    run(favicon, "-resize", "64x64", "-strip", f"PNG32:{preview}")

    actual_logo = rgba(logo)
    actual_favicon = rgba(favicon)
    if actual_logo != corrected:
        raise SystemExit("Encoded transparent PNG changed the expected pixels.")
    if actual_favicon[3::4] != bytes([255]) * (SIZE * SIZE):
        raise SystemExit("Favicon should be fully opaque.")
    solid = corrected_alpha.count(255)
    empty = corrected_alpha.count(0)
    if not solid or not empty:
        raise SystemExit("Expected both solid foreground and transparent space.")
    for i, alpha in enumerate(corrected_alpha):
        start = i * 4
        rgb = tuple(actual_favicon[start:start + 3])
        if alpha == 255 and rgb != GOLD:
            raise SystemExit("Favicon foreground differs from #C7A46D.")
        if alpha == 0 and rgb != INDIGO:
            raise SystemExit("Favicon background differs from #182E43.")
    preview_dimensions = run("identify", "-format", "%w %h", preview).decode("ascii")
    if preview_dimensions != "64 64":
        raise SystemExit("Unexpected preview size.")

    report = {
        "source": str(SOURCE.relative_to(ROOT)),
        "method": "Local RGBA recoloring, no image generation or redrawing",
        "foreground_srgb": "#C7A46D",
        "background_srgb": "#182E43",
        "outputs": [
            {"path": str(p.relative_to(ROOT)), "size": [s, s]}
            for p, s in [(logo, SIZE), (favicon, SIZE), (preview, 64)]
        ],
        "alpha_adjustment": "0..3 -> 0; 252..255 -> 255; 4..251 unchanged",
        "antialiased_alpha_4_to_251_preserved": True,
        "solid_foreground_pixels": solid,
        "fully_transparent_pixels": empty,
        "alpha_pixels_normalized": sum(a != b for a, b in zip(source_alpha, corrected_alpha)),
        "checks": {
            "transparent_png_exact_expected_rgba": True,
            "favicon_solid_foreground_exact_hex": True,
            "favicon_background_exact_hex": True,
            "favicon_fully_opaque": True,
            "preview_size_64": True,
        },
    }
    report_path = OUTPUT / "qingxiu-v7-color-check.json"
    report_path.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
