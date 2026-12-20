"""Remove six unsupported demo images from public assets; preserve a recovery archive."""
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import shutil

ROOT = Path(__file__).resolve().parents[1]
WEB = ROOT / "src/main/webapp"
DATA = WEB / "assets/data"
ids = {"diamond", "lotus", "peony", "rosette", "star", "vine"}
manifest_path = DATA / "media-manifest.json"
map_path = DATA / "imagebed-map.json"
manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
mapping = json.loads(map_path.read_text(encoding="utf-8"))
removed = [a for a in manifest["assets"] if a["id"] in ids]
archive = ROOT / "docs/archive/removed-unverified-demo-assets"
assert archive.resolve().is_relative_to(ROOT.resolve()) and not archive.resolve().is_relative_to(WEB.resolve())
archive.mkdir(parents=True, exist_ok=True)
receipt_path = archive / "removal-receipt.json"
if not removed:
    assert receipt_path.exists()
    print("Already removed: six unsupported demo records and public image files.")
    raise SystemExit(0)
assert len(removed) == 6
records = []
for asset in removed:
    assert asset["verificationStatus"] == "QUARANTINED" and not asset["editable"] and not asset["displayAllowed"]
    assert not asset.get("sourceIds"), asset["id"]
    public = (WEB / asset["gallery"]).resolve()
    assert public.is_relative_to((WEB / "assets/images/gallery").resolve())
    target = (archive / "images" / public.name).resolve()
    assert target.is_relative_to(archive.resolve())
    digest = hashlib.sha256(public.read_bytes()).hexdigest()
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(public, target)
    assert hashlib.sha256(target.read_bytes()).hexdigest() == digest
    records.append({"asset": asset, "oldImagebedMapping": mapping.pop(asset["gallery"], None),
                    "sha256": digest, "archivedImage": target.relative_to(ROOT).as_posix()})
receipt = {"removedAt": datetime.now(timezone.utc).isoformat(),
           "reason": "User requested embroidery-only collection. These six generated demo images have no corresponding verified embroidery artifact, so cannot be retained as heritage motifs.",
           "records": records, "remoteObjectsDeleted": False}
receipt_path.write_text(json.dumps(receipt, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
manifest["assets"] = [a for a in manifest["assets"] if a["id"] not in ids]
assert len([a for a in manifest["assets"] if a.get("editable")]) == 27
manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
map_path.write_text(json.dumps(mapping, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
for record in records:
    # Explicit, validated individual files only; no recursive deletion.
    public = (WEB / record["asset"]["gallery"]).resolve()
    assert public.is_relative_to((WEB / "assets/images/gallery").resolve())
    public.unlink()
print("Removed 6 unsupported public images, 6 manifest records, 6 local imagebed mappings; recovery archive saved. No original embroidery images or database changed.")
