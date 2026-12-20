"""Save an imagegen retry without overwriting prior images or editing pixels."""
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import shutil
import struct
import sys

ROOT = Path(__file__).resolve().parents[1]
WEB = ROOT / "src/main/webapp"
request = json.load(sys.stdin)
asset_id = request["assetId"]
base = WEB / f"assets/images/derivatives/{asset_id}__gpt-v1.json"
meta = json.loads(base.read_text(encoding="utf-8"))
assert meta["assetId"] == asset_id
heritage_source = meta.get("heritageSourceFile", meta["derivativeOf"])
source = ROOT / heritage_source
source_sha = hashlib.sha256(source.read_bytes()).hexdigest()
assert source_sha == meta.get("heritageSourceSha256", meta["sourceSha256"])
edit_target = (ROOT / request["editTarget"]).resolve() if request.get("editTarget") else source
assert edit_target.is_relative_to(ROOT) and edit_target.is_file()
input_sha = hashlib.sha256(edit_target.read_bytes()).hexdigest()
generation_inputs = [{"role": "EDIT_TARGET" if edit_target != source else "SOURCE_REFERENCE",
    "path": edit_target.relative_to(ROOT).as_posix(), "sha256": input_sha}]
if edit_target != source:
    generation_inputs.append({"role": "HERITAGE_GEOMETRY_REFERENCE",
        "path": heritage_source, "sha256": source_sha})
generated = Path(request["toolOutput"])
data = generated.read_bytes()
assert data[:8] == b"\x89PNG\r\n\x1a\n"
width, height = struct.unpack(">II", data[16:24])
assert data[25] in (4, 6), "Retry must preserve alpha"
version = 2
while (base.parent / f"{asset_id}__gpt-v{version}.png").exists():
    version += 1
destination = base.parent / f"{asset_id}__gpt-v{version}.png"
shutil.copy2(generated, destination)
meta.update(derivativeOf=edit_target.relative_to(ROOT).as_posix(), sourceSha256=input_sha,
    heritageSourceFile=heritage_source, heritageSourceSha256=source_sha,
    generationInputs=generation_inputs,
    generationInstruction=request["prompt"], promptVersion=request.get("promptVersion", "2026-12-11-green-thread-retry"),
    generatedAt=datetime.fromtimestamp(generated.stat().st_mtime, timezone.utc).isoformat(),
    width=width, height=height, colorType=data[25], hasAlphaChannel=True,
    fileName=destination.name, outputPath=destination.relative_to(WEB).as_posix(),
    sha256=hashlib.sha256(data).hexdigest(), retryOf=base.relative_to(ROOT).as_posix(),
    reviewStatus="PENDING", approvedForDisplay=False,
    visualReviewIssue=request.get("visualReviewIssue"),
    reviewNotes="Non-destructive retry; exact edit input and original heritage reference are recorded separately. Visual issue review does not authenticate the derivative.")
destination.with_suffix(".json").write_text(json.dumps(meta, ensure_ascii=False, indent=2)+"\n", encoding="utf-8")
ledger = ROOT / "data/curation/embroidery-retry-review.json"
review = json.loads(ledger.read_text(encoding="utf-8")) if ledger.exists() else {"schemaVersion": 1, "attempts": []}
review["updatedAt"] = datetime.now(timezone.utc).isoformat()
review["attempts"].append({"assetId": asset_id, "name": meta["name"],
    "outputPath": meta["outputPath"], "metadataPath": destination.with_suffix(".json").relative_to(WEB).as_posix(),
    "derivativeOf": meta["derivativeOf"], "sourceSha256": input_sha,
    "generationInputs": generation_inputs,
    "generatedAt": meta["generatedAt"], "sha256": meta["sha256"],
    "status": "GENERATED", "reviewStatus": "PENDING", "approvedForDisplay": False,
    "visualReviewIssue": meta["visualReviewIssue"], "prompt": request["prompt"],
    "generationTool": meta["generationTool"], "model": meta["model"]})
ledger.write_text(json.dumps(review, ensure_ascii=False, indent=2)+"\n", encoding="utf-8")
print(json.dumps({"assetId": asset_id, "outputPath": meta["outputPath"], "visualReviewIssue": meta["visualReviewIssue"]}, ensure_ascii=False))
