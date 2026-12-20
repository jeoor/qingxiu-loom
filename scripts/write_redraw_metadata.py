"""Write truthful provenance for a built-in imagegen PNG; never creates images."""
import hashlib
import json
from datetime import datetime, timezone
from pathlib import Path
import struct
import sys

ROOT = Path(__file__).resolve().parents[1]
WEB = ROOT / "src/main/webapp"
asset_id = sys.argv[1]
asset = next(a for a in json.loads((WEB / "assets/data/media-manifest.json").read_text(encoding="utf-8"))["assets"] if a["id"] == asset_id and a.get("editable"))
gallery_inputs = {
    "minhe-apron-peony-medallion", "minhe-basket-bouquet", "minhe-hat-yellow-flower",
    "minhe-insole-cross", "minhe-insole-diamonds", "minhe-insole-pink-grid",
    "minhe-insole-red-lattice", "minhe-insole-roundels", "minhe-insole-stepped",
    "minhe-pillow-end-flower", "minhe-pillow-end-flower-right",
    "minhe-pocket-butterfly-lotus", "minhe-pocket-butterfly-peony",
    "minhe-pocket-peacock-lotus", "minhe-vest-phoenix-fish", "minhe-wallet-grey-floral",
}
source_key = "gallery" if asset_id in gallery_inputs else "cutout"
source = WEB / asset[source_key]
output = WEB / f"assets/images/derivatives/{asset_id}__gpt-v1.png"
data = output.read_bytes()
if data[:8] != b"\x89PNG\r\n\x1a\n":
    raise ValueError("Generated output is not a PNG")
width, height = struct.unpack(">II", data[16:24])
record = {
    "assetId": asset_id,
    "derivativeType": "AI_ASSISTED_DISPLAY_REDRAW",
    "derivativeOf": asset[source_key],
    "sourceSha256": hashlib.sha256(source.read_bytes()).hexdigest(),
    "promptVersion": "2026-12-10",
    "model": None,
    "modelDisclosure": "Built-in image_gen.imagegen returned no model identifier; actual model cannot be verified and is not guessed.",
    "generationTool": "image_gen.imagegen",
    "generatedAt": datetime.fromtimestamp(output.stat().st_mtime, timezone.utc).isoformat(),
    "fileName": output.name,
    "outputPath": output.relative_to(WEB).as_posix(),
    "sha256": hashlib.sha256(data).hexdigest(),
    "width": width,
    "height": height,
    "reviewStatus": "PENDING",
    "reviewNotes": (json.loads(output.with_suffix(".json").read_text(encoding="utf-8"))["reviewNotes"]
                    if sys.argv[2] == "--refresh" else sys.argv[2]),
    "outputIntent": "ISOLATED_EMBROIDERY_MOTIF_EXTRACTION",
    "promptReference": "docs/ai-redraw-prompt.md; user correction: extract motif, remove photographed cloth/panel",
    "attribution": asset.get("attribution"),
    "license": asset.get("license"),
    "licenseUrl": asset.get("licenseUrl"),
}
output.with_suffix(".json").write_text(json.dumps(record, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(json.dumps({"assetId": asset_id, "width": width, "height": height, "model": None, "reviewStatus": "PENDING"}))
