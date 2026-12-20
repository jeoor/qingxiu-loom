"""Copy real imagegen output and record source evidence; never draws pixels."""
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import shutil
import struct
import sys

ROOT = Path(__file__).resolve().parents[1]
WEB = ROOT / "src/main/webapp"
jobs = json.loads((ROOT / "data/curation/embroidery-expansion-jobs.json").read_text(encoding="utf-8"))["jobs"]
reassessment = ROOT / "data/curation/embroidery-source-reassessment-jobs.json"
if reassessment.exists():
    jobs += json.loads(reassessment.read_text(encoding="utf-8"))["jobs"]
job = next(j for j in jobs if j["id"] == sys.argv[1])
plates = json.loads((WEB / "assets/data/source-plates.json").read_text(encoding="utf-8"))["records"]
plate = next(p for p in plates if p["figure"] == job["figure"])
original = ROOT / plate["originalFile"]
source_sha = hashlib.sha256(original.read_bytes()).hexdigest()
assert source_sha == plate["originalSha256"], "Source hash differs from source-plate record"
generated = Path(sys.argv[2])
data = generated.read_bytes()
assert data[:8] == b"\x89PNG\r\n\x1a\n", "Tool output is not PNG"
width, height = struct.unpack(">II", data[16:24])
destination = WEB / f"assets/images/derivatives/{job['id']}__gpt-v1.png"
parent_input = (ROOT / sys.argv[3]).resolve() if len(sys.argv) > 3 else None
if destination.exists():
    if parent_input is None:
        raise FileExistsError(destination)
    assert parent_input.is_relative_to((WEB / "assets/images/derivatives/archive").resolve())
    assert parent_input.exists()
    assert hashlib.sha256(parent_input.read_bytes()).hexdigest() == hashlib.sha256(destination.read_bytes()).hexdigest(), "Archive must preserve the superseded input before replacement"
destination.parent.mkdir(parents=True, exist_ok=True)
shutil.copy2(generated, destination)
record = {
    "assetId": job["id"], "name": job["name"],
    "sourceType": "AI_GENERATED", "derivativeType": "AI_ASSISTED_DISPLAY_REDRAW",
    "derivativeOf": parent_input.relative_to(ROOT).as_posix() if parent_input else plate["originalFile"],
    "sourceSha256": hashlib.sha256(parent_input.read_bytes()).hexdigest() if parent_input else source_sha,
    "heritageSourceFile": plate["originalFile"], "heritageSourceSha256": source_sha,
    "sourceId": "H05", "sourceFigure": job["figure"], "printedPage": plate["printedPage"],
    "referenceUrl": plate["referenceUrl"], "sourceImage": plate["image"],
    "sourceCaption": plate["caption"],
    "attribution": f"Aila Pullinen, 2015, AHP 36, Fig.{job['figure']}, p.{plate['printedPage']}. Photo: {plate['photographer']}.",
    "license": plate["license"], "licenseUrl": "https://creativecommons.org/licenses/by-nc/3.0/",
    "model": None, "modelDisclosure": "Actual model identifier was not disclosed by image_gen.imagegen.",
    "generationTool": "image_gen.imagegen", "promptVersion": job.get("promptVersion", "2026-12-10-extraction"),
    "generationInstruction": job["instruction"], "extractionScope": job["scope"],
    "generatedAt": datetime.fromtimestamp(generated.stat().st_mtime, timezone.utc).isoformat(),
    "width": width, "height": height, "colorType": data[25],
    "hasAlphaChannel": data[25] in (4, 6),
    "fileName": destination.name, "outputPath": destination.relative_to(WEB).as_posix(),
    "sha256": hashlib.sha256(data).hexdigest(),
    "reviewStatus": "PENDING", "approvedForDisplay": False,
    "reviewNotes": "Model-generated extraction; structure, colors, stitch counts, carrier removal and alpha margins require review. Not an original artifact or heritage authentication.",
    "category": job["category"], "objectContext": job["object"],
    "maker": job["maker"], "technique": job["technique"],
    "artifactDate": None, "documentedByYear": 2015,
    "historyNote": "器物与工艺说明限于原图注；2015是文献出版年，不是实物制作年代。",
    "meaning": None, "meaningStatus": "NOT_ESTABLISHED_BY_THIS_FIGURE_CAPTION",
    "evidenceRead": "Relevant figure caption and source photograph; not the entire paper.",
    "sourceReassessment": job.get("sourceReassessment"),
    "visualReviewIssue": job.get("visualReviewIssue"),
}
destination.with_suffix(".json").write_text(json.dumps(record, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(json.dumps({"assetId": job["id"], "saved": record["outputPath"], "width": width, "height": height, "hasAlphaChannel": record["hasAlphaChannel"]}, ensure_ascii=False))
