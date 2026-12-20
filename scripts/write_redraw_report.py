"""Audit existing PNGs and record visual source decisions; does not draw images."""
from collections import Counter
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import struct
import subprocess
import sys
import zlib

ROOT = Path(__file__).resolve().parents[1]
WEB = ROOT / "src/main/webapp"
MANIFEST = WEB / "assets/data/media-manifest.json"
ASSETS = [a for a in json.loads(MANIFEST.read_text(encoding="utf-8"))["assets"] if a.get("editable")]
# Decisions follow individual source-image inspection, in manifest order.
INCOMPLETE = {
    "minhe-bamboo-bands": "旧局部裁图截断连续绣带；完整图版应按重复单元重新判断。",
    "minhe-collar-floral-band": "旧局部裁图截断衣领花卉；须查看完整图版。",
    "minhe-cross-heart": "旧心形ROI边缘截断；须查看完整图版中的完整重复单元。",
    "minhe-insole-red-lattice": "旧矩形ROI裁断连续十字绣；须按完整图版的重复周期判断。",
    "minhe-insole-stepped": "旧阶梯纹ROI裁断连续十字绣；须查看完整图版。",
    "minhe-layered-flower": "旧ROI裁断周边；完整图版应核对完整花头。",
    "minhe-pillow-butterfly": "旧ROI裁断翼尖；完整图版需重新定位。",
    "minhe-pillow-crane-butterfly": "旧ROI裁断下缘；完整图版需重新定位。",
    "minhe-pocket-begonia-cat": "旧ROI裁断下缘；完整图版需重新定位。",
    "minhe-pocket-fruits": "旧ROI裁断果实与枝叶；完整图版需重新定位。",
    "minhe-pocket-phoenix-flower": "旧ROI裁断枝条；完整图版需重新定位。",
}


def inspect_png(path):
    data = path.read_bytes()
    assert data[:8] == b"\x89PNG\r\n\x1a\n", path
    pos, chunks, packed = 8, [], bytearray()
    width = height = color = depth = interlace = None
    while pos < len(data):
        size = struct.unpack(">I", data[pos:pos + 4])[0]
        kind = data[pos + 4:pos + 8]
        payload = data[pos + 8:pos + 8 + size]
        crc = struct.unpack(">I", data[pos + 8 + size:pos + 12 + size])[0]
        assert zlib.crc32(kind + payload) & 0xffffffff == crc, (path, kind)
        chunks.append(kind.decode("ascii"))
        if kind == b"IHDR":
            width, height, depth, color, _, _, interlace = struct.unpack(">IIBBBBB", payload)
        if kind == b"IDAT":
            packed.extend(payload)
        pos += 12 + size
        if kind == b"IEND":
            break
    assert chunks[-1] == "IEND" and pos == len(data), path
    raw = zlib.decompress(packed)
    result = {"pngSignatureAndChunkCrcValid": True, "width": width, "height": height,
              "bitDepth": depth, "colorType": color, "hasAlphaChannel": color in (4, 6),
              "longEdge2048": max(width, height) == 2048}
    if depth != 8 or color not in (2, 6) or interlace != 0:
        result["alphaMarginCheck"] = "NOT_SUPPORTED"
        return result
    bpp = 4 if color == 6 else 3
    stride = width * bpp
    assert len(raw) == height * (stride + 1), path
    if color != 6:
        result["alphaMarginCheck"] = "NOT_APPLICABLE_CLOTH_SAMPLE"
        return result
    previous = bytearray(stride)
    xmin, ymin, xmax, ymax = width, height, -1, -1
    transparent = 0
    for y in range(height):
        offset = y * (stride + 1)
        method = raw[offset]
        row = bytearray(raw[offset + 1:offset + 1 + stride])
        for i in range(stride):
            a = row[i - bpp] if i >= bpp else 0
            b = previous[i]
            c = previous[i - bpp] if i >= bpp else 0
            if method == 0:
                predictor = 0
            elif method == 1:
                predictor = a
            elif method == 2:
                predictor = b
            elif method == 3:
                predictor = (a + b) // 2
            elif method == 4:
                p = a + b - c
                distances = (abs(p - a), abs(p - b), abs(p - c))
                predictor = (a, b, c)[distances.index(min(distances))]
            else:
                raise ValueError(f"Unknown PNG filter: {method}")
            row[i] = (row[i] + predictor) & 255
        for x in range(width):
            if row[x * 4 + 3]:
                xmin, ymin, xmax, ymax = min(xmin, x), min(ymin, y), max(xmax, x), max(ymax, y)
            else:
                transparent += 1
        previous = row
    result["fullyTransparentPixels"] = transparent
    result["alphaBoundingBox"] = [xmin, ymin, xmax + 1, ymax + 1]
    margins = {"left": xmin / width, "right": (width - xmax - 1) / width,
               "top": ymin / height, "bottom": (height - ymax - 1) / height}
    result["clearMarginFractions"] = margins
    result["atLeast10PercentTransparentMarginEverySide"] = min(margins.values()) >= 0.1
    return result


assert ASSETS and len({asset["id"] for asset in ASSETS}) == len(ASSETS)
entries = []
for number, asset in enumerate(ASSETS, 1):
    source = WEB / asset["cutout"]
    digest = hashlib.sha256(source.read_bytes()).hexdigest()
    assert digest == asset["originEvidence"]["outputSha256"], asset["id"]
    relative = f"assets/images/derivatives/{asset['id']}__gpt-v1.png"
    output = WEB / relative
    entry = {"index": number, "assetId": asset["id"], "label": asset["label"],
             "sourceType": asset["sampleType"], "derivativeOf": asset["cutout"],
             "sourceSha256": digest, "originalCutoutHashMatchesManifest": True,
             "sourceVisuallyInspected": True, "expectedOutputPath": relative}
    if asset["id"] in INCOMPLETE and not output.exists():
        entry.update(status="SOURCE_INCOMPLETE", outputPath=None, metadataPath=None,
                     reason=INCOMPLETE[asset["id"]], toolCalled=False)
    else:
        metadata_path = output.with_suffix(".json")
        metadata = json.loads(metadata_path.read_text(encoding="utf-8"))
        assert metadata["assetId"] == asset["id"] and metadata["reviewStatus"] == "PENDING"
        actual_source = ROOT / metadata["derivativeOf"]
        if not actual_source.exists():
            actual_source = WEB / metadata["derivativeOf"]
        actual_digest = hashlib.sha256(actual_source.read_bytes()).hexdigest()
        assert metadata["sourceSha256"] == actual_digest
        assert metadata["sha256"] == hashlib.sha256(output.read_bytes()).hexdigest()
        validation = inspect_png(output)
        assert (metadata["width"], metadata["height"]) == (validation["width"], validation["height"])
        entry.update(status="GENERATED", outputPath=relative,
                     derivativeOf=metadata["derivativeOf"], sourceSha256=actual_digest,
                     metadataPath=metadata_path.relative_to(WEB).as_posix(), reason=None,
                     toolCalled=True, reviewStatus="PENDING", model=metadata["model"],
                     generatedAt=metadata["generatedAt"], validation=validation,
                     reviewNotes=metadata["reviewNotes"], approvedForDisplay=False,
                     requirementsFullyMet=False, overlayReviewPerformed=False)
    entries.append(entry)

counts = Counter(e["status"] for e in entries)
report = {
    "schemaVersion": 1,
    "reportedAt": datetime.now(timezone.utc).isoformat(),
    "manifest": "assets/data/media-manifest.json",
    "manifestSha256": hashlib.sha256(MANIFEST.read_bytes()).hexdigest(),
    "promptReference": "docs/ai-redraw-prompt.md",
    "userCorrection": "独立图案提取：去掉布底、器物轮廓和摄影背景；可以选择完整核心形态或重复单元，但必须注明提取范围，不冒充整幅完整复绘。",
    "promptPolicy": "单张输入、单张模型输出；原图为唯一依据；保留选定主体的数量、结构、方向、色彩与手工不对称；透明背景和至少10%留白；禁止补造、对称化、矢量简化、文字、拼图和界面元素。各张具体提取范围见reviewNotes。",
    "generationTool": "image_gen.imagegen",
    "model": None,
    "modelDisclosure": "实际模型名称未由工具返回；未猜测或伪造模型名。",
    "statusMeaning": "GENERATED 仅表示已保存真实模型输出，不代表满足全部要求或审核通过。SOURCE_INCOMPLETE 根据用户第6条跳过生图。",
    "summary": {"total": 27, "GENERATED": counts["GENERATED"],
                "SOURCE_INCOMPLETE": counts["SOURCE_INCOMPLETE"], "FAILED": counts["FAILED"],
                "approved": 0, "requirementsFullyMet": 0, "toolInvocations": 18,
                "completedToolInvocations": 17, "interruptedToolInvocations": 1,
                "supersededWholePanelOutputs": 1},
    "toolEvents": [{"assetId": "minhe-wallet-symmetrical-floral", "rawToolError": "aborted",
                    "reason": "Server restart interrupted invocation; no output found on disk.",
                    "recovered": True, "recovery": "Checked disk before retrying; retry produced the saved PNG."}],
    "limitations": [
        "27枚均逐张查看；16枚保存模型输出，11枚因目标主体/连续结构裁断而不补画。部分输出只提取明确记录的核心花头、主体组合或重复单元，不能视为整幅原图完整复绘。",
        "当前16张输出均为1254×1254，未达到请求的2048像素长边，未用代码放大或伪造。",
        "工具未披露实际模型标识，metadata model=null；该要求未满足。",
        "未进行50%透明叠图审核，全部PENDING；模型可能改变结构、颜色或针脚，不能宣称精准保真。",
        "严格alpha检查会把极淡散点计入主体边界；真实留白和透明边缘仍有问题，未通过全要求验收。",
        "初版第16枚整块布片输出已被独立纹样替换，旧版及其旧元数据保存在derivatives/archive/，不得用于展示。",
        "未修改catalog、MySQL、图床映射、manifest或原图，未发布。"
    ],
    "assets": entries,
}
destination = WEB / "assets/data/redraw-report.json"
destination.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(json.dumps(report["summary"], ensure_ascii=False))
for entry in entries:
    if entry["status"] == "GENERATED":
        print(json.dumps({"assetId": entry["assetId"], "validation": entry["validation"]}, ensure_ascii=False))

# Preserve the expanded working collection when the complete expansion batch is present.
expansion = ROOT / "data/curation/embroidery-expansion-jobs.json"
if expansion.exists():
    jobs = json.loads(expansion.read_text(encoding="utf-8"))["jobs"]
    if all((WEB / f"assets/images/derivatives/{job['id']}__gpt-v1.json").exists() for job in jobs):
        subprocess.run([sys.executable, "-S", str(ROOT / "scripts/build_embroidery_collection.py")], check=True)
