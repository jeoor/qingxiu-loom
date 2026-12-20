"""Build a source-linked working collection and local review sheet. No image synthesis."""
from collections import Counter
from datetime import datetime, timezone
import hashlib
from html import escape
import json
from pathlib import Path
import re
import struct
import zlib

ROOT = Path(__file__).resolve().parents[1]
WEB = ROOT / "src/main/webapp"
DATA = WEB / "assets/data"
CURATION = ROOT / "data/curation"


def read(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def write(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def png_check(path):
    data = path.read_bytes()
    assert data[:8] == b"\x89PNG\r\n\x1a\n", path
    pos = 8
    while pos < len(data):
        length = struct.unpack(">I", data[pos:pos + 4])[0]
        kind = data[pos + 4:pos + 8]
        payload = data[pos + 8:pos + 8 + length]
        expected = struct.unpack(">I", data[pos + 8 + length:pos + 12 + length])[0]
        assert zlib.crc32(kind + payload) & 0xffffffff == expected, path
        pos += length + 12
        if kind == b"IEND":
            break
    assert pos == len(data), path
    w, h = struct.unpack(">II", data[16:24])
    return {"width": w, "height": h, "hasAlphaChannel": data[25] in (4, 6),
            "pngSignatureAndChunkCrcValid": True, "sha256": hashlib.sha256(data).hexdigest()}


manifest = read(DATA / "media-manifest.json")
plates = {p["figure"]: p for p in read(DATA / "source-plates.json")["records"]}
patterns = {p["id"]: p for p in read(DATA / "patterns.json")}
jobs = read(CURATION / "embroidery-expansion-jobs.json")["jobs"]
reassessment_file = CURATION / "embroidery-source-reassessment-jobs.json"
reassessment_jobs = read(reassessment_file)["jobs"] if reassessment_file.exists() else []
old_report = read(DATA / "redraw-report.json")
old_status = {a["assetId"]: a for a in old_report["assets"]}
selection = read(CURATION / "embroidery-selection-policy.json")
blocked_figures = {item["figure"]: item for item in selection["excludedSourceFigures"]}
excluded_candidates = []
techniques = {9: "sa（图注）", 13: "khuleghsi ganger；竹片上横排缝绣（图注）",
              14: "十字绣（图注）", 16: "sa（图注）", 28: "十字绣（图注）",
              32: "sa（图注）", 33: "woke（图注）", 41: "丝线刺绣（图注）"}
makers = {37: "Nuo Shuangxihua", 44: "Li Baoshou", 47: "Xin Youfang"}
records = []
checks = []


def embroidery_evidence(asset_id, figure):
    evidence = selection["figureEvidence"].get(str(figure))
    if figure in blocked_figures or evidence is None:
        excluded_candidates.append({"assetId": asset_id, "figure": figure,
            "reason": blocked_figures.get(figure, {}).get("reason", "缺少该原件为刺绣的已登记依据，先不收录。")})
        return None
    return {"sourceId": "H05", "referenceUrl": selection["textEvidence"]["referenceUrl"], **evidence}


def source_fields(figure):
    plate = plates[figure]
    source = ROOT / plate["originalFile"]
    assert sha(source) == plate["originalSha256"], source
    assert (WEB / plate["image"]).exists(), plate["image"]
    return {"sourceId": "H05", "sourceFigure": figure, "printedPage": plate["printedPage"],
            "sourceFile": plate["originalFile"], "sourceImage": plate["image"],
            "sourceSha256": plate["originalSha256"], "referenceUrl": plate["referenceUrl"],
            "sourceCaption": plate["caption"], "sourceTitle": plate["title"],
            "attribution": f"Aila Pullinen, 2015, AHP 36, Fig.{figure}, p.{plate['printedPage']}. Photo: {plate['photographer']}.",
            "license": plate["license"], "licenseUrl": "https://creativecommons.org/licenses/by-nc/3.0/"}


def attach_derivative(record):
    path = WEB / f"assets/images/derivatives/{record['assetId']}__gpt-v1.png"
    if not path.exists():
        record.update(status="SOURCE_INCOMPLETE", derivative=None, reviewStatus="NOT_REVIEWED")
        return
    meta = read(path.with_suffix(".json"))
    check = png_check(path)
    assert check["sha256"] == meta["sha256"]
    assert (check["width"], check["height"]) == (meta["width"], meta["height"])
    assert check["hasAlphaChannel"], "Generated motif lacks alpha"
    actual_input = ROOT / meta["derivativeOf"]
    if not actual_input.exists():
        actual_input = WEB / meta["derivativeOf"]
    assert sha(actual_input) == meta["sourceSha256"], actual_input
    assert meta["reviewStatus"] == "PENDING"
    record.update(status="GENERATED", derivative=meta["outputPath"],
                  metadata=path.with_suffix(".json").relative_to(WEB).as_posix(),
                  reviewStatus="PENDING", extractionScope=meta.get("extractionScope", meta.get("reviewNotes")),
                  generationInput=meta["derivativeOf"], generationInputSha256=meta["sourceSha256"],
                  model=meta["model"], generationTool=meta["generationTool"],
                  generatedAt=meta["generatedAt"], validation=check)
    record.pop("deferralReason", None)
    if meta.get("technicalValidation"):
        record["technicalValidation"] = meta["technicalValidation"]
    if meta.get("sourceReassessment"):
        record["sourceReassessment"] = meta["sourceReassessment"]
        record["originalName"] = record["name"]
        record["name"] = meta.get("name", record["name"])
    checks.append({"assetId": record["assetId"], **check})


for asset in manifest["assets"]:
    if not asset.get("editable"):
        continue
    figure = int(re.search(r"\d+$", asset["originEvidence"]["referenceImageId"]).group())
    evidence = embroidery_evidence(asset["id"], figure)
    if evidence is None:
        continue
    assert sha(WEB / asset["cutout"]) == asset["originEvidence"]["outputSha256"]
    pattern = patterns[asset["id"]]
    record = {"assetId": asset["id"], "name": asset["label"], "batch": "ORIGINAL_27",
              "category": pattern.get("category"), "originalSample": asset["cutout"],
              "description": pattern.get("description"), "originalPixelsSha256": asset["originEvidence"]["outputSha256"],
              "maker": makers.get(figure), "technique": techniques.get(figure),
              "objectContext": plates[figure]["title"], "artifactDate": None, "documentedByYear": 2015,
              "historyNote": "依据2015年研究图版与原图注整理；实物制作年代未确定。",
              "meaning": None, "meaningStatus": "尚无该枚具体寓意的直接依据",
              "embroideryEvidence": evidence, **source_fields(figure)}
    if figure == 58:
        record["associatedPerson"] = "Bao Sibeihua（原物持有者/图注关联者，不据此认定为制作者）"
    if figure == 37 and asset["id"] in {"minhe-pocket-fruits", "minhe-pocket-butterfly-peony", "minhe-pocket-butterfly-lotus", "minhe-pocket-begonia-cat"}:
        record["technique"] = "Pekinese stitch 金线勾边（图37对下方四组小纹样的说明）"
    if figure == 16:
        record["meaning"] = "图注将该围腰中的牡丹、蝴蝶、桃、石榴与佛手整体列为吉祥题材，未逐项解释本提取图的具体寓意。"
        record["meaningStatus"] = "仅有原器物整体题材说明"
    if figure == 38:
        record["historyNote"] += "图注明确为未完成的背心口袋，不能写作完整成品。"
    if asset["id"] in old_status:
        record["deferralReason"] = old_status[asset["id"]].get("reason")
    attach_derivative(record)
    records.append(record)

registered_ids = {record["assetId"] for record in records}
for job in jobs + [j for j in reassessment_jobs if j["id"] not in registered_ids]:
    evidence = embroidery_evidence(job["id"], job["figure"])
    if evidence is None:
        continue
    record = {"assetId": job["id"], "name": job["name"], "batch": job.get("batch", "EXPANSION_13"),
              "category": job["category"], "maker": job["maker"], "technique": job["technique"],
              "objectContext": job["object"], "extractionScope": job["scope"],
              "artifactDate": None, "documentedByYear": 2015,
              "historyNote": "器物与工艺说明限于原图注；2015为文献出版年，实物制作年代未确定。",
              "meaning": None, "meaningStatus": "原图注未建立该图案的具体寓意",
              "embroideryEvidence": evidence, **source_fields(job["figure"])}
    attach_derivative(record)
    assert record["derivative"], job["id"]
    if job["id"] in {"minhe-heel-pekinese-scroll", "minhe-heel-gourd-pair", "minhe-heel-green-gourd-scroll", "minhe-sole-green-backstitch-flower"}:
        record["visualReviewIssue"] = "线绣输出可见绿色杂色/填色残留及潜在结构偏差，需返工；不能标记已通过。"
    if job.get("visualReviewIssue"):
        record["visualReviewIssue"] = job["visualReviewIssue"]
    records.append(record)

assert len({r["assetId"] for r in records}) == len(records)
counts = Counter(r["status"] for r in records)
summary = {"sourceLinkedRecords": len(records),
           "originalRecords": sum(r["batch"].startswith("ORIGINAL") for r in records),
           "activeCatalogRecords": len([a for a in manifest["assets"] if a.get("editable")]),
           "reassessedOriginalRecords": sum(bool(r.get("sourceReassessment")) for r in records),
           "newRecords": sum(not r["batch"].startswith("ORIGINAL") for r in records),
           "excludedCandidates": len(excluded_candidates),
           "generatedPngs": counts["GENERATED"], "sourceIncompleteDeferred": counts["SOURCE_INCOMPLETE"],
           "sourcePlatesRepresented": len({r["sourceFigure"] for r in records}), "approved": 0}
display_records = [r for r in records if r.get("derivative") and not r.get("visualReviewIssue")]
summary["displayedForReview"] = len(display_records)
summary["knownVisualIssueQuarantined"] = sum(bool(r.get("visualReviewIssue")) for r in records)
collection = {"schemaVersion": 1, "updatedAt": datetime.now(timezone.utc).isoformat(),
              "summary": summary, "scope": "刺绣精选工作集；不等于同等数量的独立原物，也不代表已正式入馆或已收齐青绣。",
              "reviewNotes": "所有生成图待审；存在颜色、结构、针脚、透明边缘及留白问题，实际1254×1254，未达到原请求2048长边。真实刺绣原图、正式catalog及数据库保留；已按用户要求移除6项无实物依据旧演示图及对应映射。",
              "quantityTarget": None, "maximumCount": None,
              "selectionPolicy": "data/curation/embroidery-selection-policy.json",
              "records": records}
write(CURATION / "embroidery-collection.json", collection)
write(CURATION / "embroidery-collection-audit.json", {"checkedAt": collection["updatedAt"], "summary": summary,
      "checks": checks, "originalCutoutHashesVerified": sum("originalSample" in r for r in records), "sourcePhotographHashesVerified": len(records),
      "humanOverlayReviewPerformed": False, "pixelEditsByThisScript": False})
write(CURATION / "embroidery-selection-audit.json", {
    "checkedAt": collection["updatedAt"], "quantityTarget": None, "maximumCount": None,
    "retainedRecords": len(records), "retainedFigures": sorted({r["sourceFigure"] for r in records}),
    "excludedCandidates": excluded_candidates, "excludedSourceFigures": selection["excludedSourceFigures"],
    "unsupportedDemosAlreadyRemoved": selection["unsupportedDemosRemoved"],
    "note": "当前工作集的原件均取得刺绣依据；没有为了降低条数误删经正文确认的刺绣。来源筛选不等于生成质量通过。"})

# Rebuild statuses from real current files, including reassessed original samples.
report_entries = []
for record in records:
    report_entries.append({"index": len(report_entries) + 1, "assetId": record["assetId"],
          "label": record["name"], "status": record["status"], "outputPath": record["derivative"],
          "metadataPath": record.get("metadata"), "derivativeOf": record.get("generationInput", record["sourceFile"]),
          "sourceSha256": record.get("generationInputSha256", record["sourceSha256"]), "sourceFigure": record["sourceFigure"],
          "referenceUrl": record["referenceUrl"], "reviewStatus": record["reviewStatus"], "reason": record.get("deferralReason"),
          "validation": record.get("validation"), "extractionScope": record.get("extractionScope"),
          "technicalValidation": record.get("technicalValidation"),
          "sourceReassessment": record.get("sourceReassessment"),
          "visualReviewIssue": record.get("visualReviewIssue"),
          "approvedForDisplay": False, "requirementsFullyMet": False, "model": None})
background_retries = int((WEB / "assets/images/derivatives/archive/minhe-duoke-blue-flower-cluster__rejected-background.png").exists())
reassessed = sum(bool(r.get("sourceReassessment")) for r in records)
retry_file = CURATION / "embroidery-retry-review.json"
retry_review = read(retry_file) if retry_file.exists() else {"attempts": []}
retry_attempts = retry_review["attempts"]
for attempt in retry_attempts:
    assert png_check(WEB / attempt["outputPath"])["sha256"] == attempt["sha256"]
    attempt_meta = read(WEB / attempt["metadataPath"])
    assert attempt_meta["sha256"] == attempt["sha256"]
    assert sha(ROOT / attempt["derivativeOf"]) == attempt["sourceSha256"]
    for generation_input in attempt.get("generationInputs", []):
        assert sha(ROOT / generation_input["path"]) == generation_input["sha256"]
old_report["retryAttempts"] = retry_attempts
old_report["workStatus"] = retry_review.get("workStatus", "REVIEW_PENDING")
old_report.update(reportedAt=collection["updatedAt"], assets=report_entries,
      manifestSha256=sha(DATA / "media-manifest.json"),
      collectionIndex="data/curation/embroidery-collection.json",
      summary={"total": len(records), "GENERATED": summary["generatedPngs"],
               "SOURCE_INCOMPLETE": summary["sourceIncompleteDeferred"], "FAILED": 0,
               "approved": 0, "requirementsFullyMet": 0, "toolInvocations": 18 + len(jobs) + background_retries + reassessed + len(retry_attempts),
               "completedToolInvocations": 17 + len(jobs) + background_retries + reassessed + len(retry_attempts), "interruptedToolInvocations": 1,
               "additionalRetryOutputs": len(retry_attempts),
               "originalSourceReassessments": reassessed,
               "displayedForReview": len(display_records),
               "knownVisualIssueQuarantined": summary["knownVisualIssueQuarantined"],
               "supersededWholePanelOutputs": 1, "supersededBackgroundOutputs": background_retries})
old_report["limitations"] = [
    f"{len(records)}条来源候选中{summary['generatedPngs']}条有当前模型输出，{summary['sourceIncompleteDeferred']}条因源图不完整暂缓；不是同等数量的独立实物或审核通过的复绘。",
    "全部生成图PENDING，未做50%叠图审核；部分存在结构/颜色/针脚/透明边缘与留白问题。",
    "当前输出尺寸均按文件实际值记录，未达到请求的2048长边；模型名未披露，不虚填。",
    "只查看相关原图、图注及针对所选器物的正文段落，未通读整篇论文；实物年代和无直接证据的寓意留空。",
    "按用户指示移除了6项无实物依据的旧AI演示图、manifest记录及本地图床映射，保存恢复档案；真实刺绣原图、catalog与MySQL未更改，未发布。"]
write(DATA / "redraw-report.json", old_report)

e = lambda value: escape(str(value))
issue_items = []
for record in records:
    if not record.get("visualReviewIssue"):
        continue
    attempts = [a for a in retry_attempts if a["assetId"] == record["assetId"]]
    source_url = "../../src/main/webapp/" + record["sourceImage"]
    attempt_links = " · ".join(
        f'<a href="{e("../../src/main/webapp/" + a["outputPath"])}">返工版本 {i}</a>'
        for i, a in enumerate(attempts, 1))
    issue_items.append(f'<li><strong>{e(record["name"])}</strong>：{e(record["visualReviewIssue"])} '
        f'<a href="{e(source_url)}">查看原图（图{record["sourceFigure"]}）</a> · '
        f'<a href="{e(record["referenceUrl"])}">文献出处</a>'
        f'{(" · " + attempt_links) if attempt_links else ""}</li>')
issue_panel = ('<details id="quality-issues"><summary>待修正的刺绣图案（'
    + str(len(issue_items)) + '枚）</summary><p>原件确有刺绣依据；生成结果有缺陷，未放入主展示。返工链接仅用于检查问题。</p><ul>'
    + ''.join(issue_items) + '</ul></details>') if issue_items else ''
cards = []
for number, record in enumerate(display_records, 1):
    source = "../../src/main/webapp/" + record["sourceImage"]
    images = f'<figure><a href="{e(source)}"><img loading="lazy" src="{e(source)}" alt="{e(record["name"])} 原始图版"></a><figcaption>原始图版 · 图{record["sourceFigure"]}</figcaption></figure>'
    if record["derivative"]:
        image = "../../src/main/webapp/" + record["derivative"]
        images += f'<figure><a class="motif" href="{e(image)}"><img loading="lazy" src="{e(image)}" alt="{e(record["name"])} 待审提取图"></a><figcaption>AI 辅助提取 · 待审核</figcaption></figure>'
    else:
        sample = "../../src/main/webapp/" + record["originalSample"]
        images += f'<figure><a class="motif" href="{e(sample)}"><img loading="lazy" src="{e(sample)}" alt="{e(record["name"])} 现有原图取样"></a><figcaption>原图取样 · 待重裁，未生成</figcaption></figure>'
    cards.append(f'''<article data-generated="{int(bool(record['derivative']))}"><h2>{number:02d}　{e(record['name'])}</h2>
<p class="status">{'新增资料 · ' if record['batch']!='ORIGINAL_27' else ''}{'已保存 PNG，待审' if record['derivative'] else '原图不完整，暂缓'}</p>
{('<p class="issue">透明边缘仍有残点，四边至少10%完全透明留白检查未通过；待修正。</p>') if record.get('technicalValidation', {}).get('atLeast10PercentTransparentMarginEverySide') is False else ''}
<div class="images">{images}</div><dl><dt>原器物 / 背景</dt><dd>{e(record['objectContext'])}</dd>
<dt>作者</dt><dd>{e(record.get('maker') or '未确定')}</dd><dt>工艺</dt><dd>{e(record.get('technique') or '本图注未明确具体针法')}</dd>
<dt>刺绣依据</dt><dd>{e(record['embroideryEvidence']['basis'])}（原文页码：{e('、'.join(map(str, record['embroideryEvidence']['printedPages']))) }）</dd>
<dt>年代</dt><dd>实物制作年代未确定；研究文献出版于2015年。</dd><dt>寓意</dt><dd>{e(record.get('meaning') or '暂无该图案具体寓意的直接依据，待补证。')}</dd>
<dt>所选范围 / 待办</dt><dd>{e(record.get('extractionScope') or record.get('deferralReason') or '待核对原图')}</dd>
{('<dt>重新核对</dt><dd>已查看完整原始图版并重新定位主体。原先的局部裁图判断不再适用；具体提取范围见上。</dd>') if record.get('sourceReassessment') else ''}
<dt>出处与使用条件</dt><dd>{e(record['attribution'])}<br>{e(record['license'])} · <a href="{e(record['referenceUrl'])}">来源文献</a></dd></dl>
<details><summary>原图注及文件记录</summary><p lang="en">{e(record['sourceCaption'])}</p><p>{e(record['assetId'])}<br>源图 SHA-256：{e(record['sourceSha256'])}</p></details>
{('<p class="issue">'+e(record['visualReviewIssue'])+'</p>') if record.get('visualReviewIssue') else ''}</article>''')
review = ROOT / "output/embroidery-review/index.html"
review.parent.mkdir(parents=True, exist_ok=True)
page_start = '''<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>刺绣图案整理 · 本地审阅</title><link rel="icon" href="../../src/main/webapp/assets/images/favicon.svg" type="image/svg+xml"><link rel="stylesheet" href="../../src/main/webapp/assets/css/ui-state.css"><link rel="stylesheet" href="../../src/main/webapp/assets/css/motion.css"><style>
*{box-sizing:border-box}body{margin:0;background:#f6f3ec;color:#172c35;font:15px/1.7 system-ui,sans-serif}header,main{max-width:1280px;margin:auto;padding:28px}h1{font-family:serif;font-size:32px;margin:0}header{border-bottom:1px solid #bbb}button,input{font:inherit;padding:7px 12px;margin:4px;border:1px solid #9ca6a7;background:white;color:inherit;border-radius:3px}button{cursor:pointer}input{width:min(100%,320px)}main{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:22px}article{border:1px solid #c9c8bd;background:#fff;padding:18px;min-width:0}h2{font:600 21px/1.4 serif;margin:0}.status{margin:4px 0 14px;color:#725124}.images{display:grid;grid-template-columns:1fr 1fr;gap:12px}figure{margin:0;min-width:0}figure>a{display:block;height:250px;border:1px solid #ddd;background:#eee}.motif{background-color:white;background-image:conic-gradient(#dfe4e5 25%,transparent 0 50%,#dfe4e5 0 75%,transparent 0);background-size:20px 20px}body[data-bg="white"] .motif{background:white}body[data-bg="dark"] .motif{background:#172c35}img{width:100%;height:100%;object-fit:contain}figcaption{font-size:13px;color:#526167}dl{display:grid;grid-template-columns:112px 1fr;gap:8px;font-size:14px}dt{font-weight:600}dd{margin:0;overflow-wrap:anywhere}details{border-top:1px solid #ddd;padding-top:8px;font-size:13px}details p{overflow-wrap:anywhere}a{color:#125e74}.issue{color:#a13625}article[hidden]{display:none}@media(max-width:800px){main{grid-template-columns:1fr;padding:14px}header{padding:20px}.images figure>a{height:210px}dl{grid-template-columns:92px 1fr}}
</style><header><h1>刺绣图案整理 · 本地审阅</h1>'''
controls = '''<div><button type="button" data-bg="check">棋盘格</button><button type="button" data-bg="white">白底</button><button type="button" data-bg="dark">深底</button>
<input id="search" aria-label="搜索图案" placeholder="搜索名称、器物或工艺"></div><p id="filter-status" role="status" aria-live="polite"></p></header><main>'''
card_grid = "\n".join(cards) + "</main>"
review.write_text(page_start +
f'''<p>已生成图案 {summary['generatedPngs']} 张 · 当前对照展示 {len(display_records)} 组 · 已知缺陷隔离 {summary['knownVisualIssueQuarantined']} 张 · 审核通过 0 张</p>'''+
(f'''<p class="issue">已按用户要求暂停。另存 {len(retry_attempts)} 张返工版本，仍有绿色残留，未替换主展示，也不计为新增图案。</p>''' if retry_review.get("workStatus") == "PAUSED_USER_REQUEST" else '')+
(f'''<p class="issue">另存 {len(retry_attempts)} 张返工版本，仍有绿色残留，未替换主展示；版本不计为新增图案。</p>''' if retry_attempts and retry_review.get("workStatus") != "PAUSED_USER_REQUEST" else '')+
issue_panel+
'''<p>原件照片与独立图案并排保留。每组附出处、许可和所取范围。生成图仍待保真复核。点击图片可查看原始文件。</p>'''+
controls + card_grid +
'<script defer src="../../src/main/webapp/assets/js/embroidery-review.js"></script></html>', encoding="utf-8")

site_page = WEB / "WEB-INF/views/pages/embroidery-review.jsp"
site_header = page_start.replace("刺绣图案整理 · 本地审阅", "刺绣图案对照")
site_header = site_header.replace("<header><h1>", '<header><a href="catalog">← 返回纹样图鉴</a><h1>')
site_intro = (f"<p>民和土族刺绣 · {len(display_records)} 组原图与提取图</p>"
    "<p>每组附研究图版、文献出处和使用条件。AI 辅助提取图仍待保真复核。</p>")
site_page.write_text(('<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" %>\n'
    + site_header + site_intro + controls + card_grid
    + '<script type="module" src="assets/js/embroidery-review.js?v=20261220a"></script></html>')
    .replace('href="../../src/main/webapp/', 'href="/')
    .replace('src="../../src/main/webapp/', 'src="/'), encoding="utf-8")
print(json.dumps(summary, ensure_ascii=False))
print(review.relative_to(ROOT).as_posix())
print(site_page.relative_to(ROOT).as_posix())
