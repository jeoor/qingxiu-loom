# 青绣素材 AI 展示复绘提示词与回填规范

更新：2026-12-10。用于用户将原图交给 GPT 做“清晰化 / 网页适配复绘”，再由用户上传图床。它不是新的文化证据，也不能替代原件。

> 历史工作记录：本文中的 58 张图版 / 27 枚素材是 2026-12-10 前后批次的数字口径，不是当前站点发布数。当前活动素材、待审与隔离状态统一看 [TASKS.md](../TASKS.md) 和 [活动素材范围](active-asset-scope-20261211.md)；本文件只保留复绘提示词、回填字段和边界规则。

本次用户执行覆盖项：在项目内用内置生图工具逐张生成，每枚只留一个当前版本；用户随后明确要求“提取出的图案”，因此输出改为独立透明纹样，矩形取样也不保留布底或器物外形。选择完整核心花头、主体组合或重复单元时须在同名 JSON 中明确记录所选范围；不能把删去外围内容的局部提取称为整幅保真复绘。以下通用模板中“矩形取样保留布底”和“生成两个版本”不适用于本批。具体完成状态、实际尺寸、工具中断及未验证项以 [TASKS.md](../TASKS.md) 和 [逐枚报告](../src/main/webapp/assets/data/redraw-report.json) 为准；没有披露的实际模型名记空，不猜测。

## 先看边界

- **已有 58 张 AHP36 研究图版、27 枚可编辑纹样**。27 枚的来源、ROI、哈希、许可与图版对应已登记；MySQL 也已同步 27 条。
- **可做**：对已有 27 枚、且原始裁图完整的主体做展示复绘；对后续新母题，必须先有完整、可核验、许可清楚的原图。
- **不可做**：图 49、50、54 不是独立可编辑母题；H02 尚无授权映射；没有原图的“五瓣梅/云纹/菱形”等名称不能生成图片；不能拿旧 AI 图或程序化纹样补空缺。
- **不能做的判断**：如果输入裁图已经切掉花瓣、叶子、边饰或主体，GPT 必须返回 `SOURCE_INCOMPLETE`，不要自行补画。缺失部分不能由模型发明。
- 复绘结果标记为 **AI 辅助展示复绘**，不能写成“原件”“传统原样”“实物复原”，也不回写为传统纹样。原图始终保留。

## 一、单张主提示词（直接复制）

把 `{{...}}` 替换为当前素材的信息；一次只给一张原图，不要拼图。

```text
You are a textile conservation illustrator, not a designer.
The supplied historical embroidery photograph is the only authority.
Do not use outside references, do not invent missing content, and do not
"improve" the design.

ASSET_ID: {{ASSET_ID}}
SOURCE_TYPE: {{RECTANGULAR_SAMPLE_OR_MASKED_CUTOUT}}
SOURCE_DESCRIPTION: {{ONE_SENTENCE_VISIBLE_DESCRIPTION}}
TARGET_ASPECT: {{1:1_OR_ORIGINAL_ASPECT}}

Redraw this single source as a faithful web-display plate.

Preserve exactly:
- the complete motif silhouette
- the number, shape, placement and direction of petals, leaves, buds,
  stems, knots and border stitches
- the visible stitch direction and relative stitch density
- the thread colours, including faded, uneven and repaired areas
- the handmade asymmetry and irregular spacing
- the original proportion and orientation

Framing:
- show the complete motif with at least 10% clear margin on every side
- no petal, leaf, stem, knot, thread or border may touch the image edge
- do not crop to the bounding box
- no neighbouring motif, other garment part, hand, tool, table, wall,
  selection box, handle, guide, crop mark or interface overlay
- if the source already cuts the motif, stop and return exactly
  SOURCE_INCOMPLETE; do not reconstruct the missing part

Remove only:
- background cloth when SOURCE_TYPE is MASKED_CUTOUT
- photographic lighting, shadow and colour cast

Do not:
- invent flowers, leaves, buds, knots, borders or missing sections
- symmetrize, beautify, idealize or simplify into a vector icon
- add gradients, glow, 3D, neon, particles or decorative frames
- add text, labels, watermarks or logos
- change the palette or recolour faded thread
- add a "handmade" filter or synthetic fabric texture

Keep a subtle thread texture only where the source actually shows thread.
If a detail is unclear, leave it unresolved rather than guessing.

Output:
- PNG, 2048 px on the long edge
- cutout: square 1:1, transparent background, complete motif centred
- rectangular cloth sample: preserve the original aspect ratio and the
  cloth ground; do not cut it out
- clean alpha edges for cutouts; no halo, no white matte, no drop shadow
- no border, no frame, no caption
```

## 二、负向提示词

```text
cropped motif, cut petal, cut leaf, cut border, object touching edge,
neighbouring motif, other garment part, hand, tool, selection box,
bounding box, white handles, crop marks, UI overlay, new flowers,
extra leaves, missing stitches, symmetrical rearrangement, vector
simplification, cartoon, 3D render, embroidery filter, heavy shadow,
glossy plastic thread, neon, gradient background, text, watermark,
frame, collage, multiple objects, distorted petals, invented detail
```

## 三、逐张操作

1. 先确认原始裁图有至少 8–10% 留白；贴边图先返工，不直接送 GPT。
2. 一次只上传一张原图；同一张生成 **2 个版本**，不要批量拼图。
3. 原图与复绘以 **50% 透明度叠看**，再并排看。检查：
   - 花瓣/叶片/边饰数量是否一致；
   - 是否有新增、缺失、对称化；
   - 主体是否触边或被裁；
   - 背景是否误带相邻纹样/布边/界面控件；
   - 颜色是否被“美化”或偏移；
   - 透明边缘是否有白边/光晕。
4. 任一不合格直接废弃；不要用第二版掩盖第一版的结构错误。
5. 通过后按下面命名与回填。

## 四、命名与图床回填

派生图不覆盖原图，放在独立目录：

```text
src/main/webapp/assets/images/derivatives/{asset-id}__gpt-v1.png
src/main/webapp/assets/images/derivatives/{asset-id}__gpt-v1.json
```

图床路径保持同样的 key，例如：

```text
assets/images/derivatives/minhe-pocket-begonia-cat__gpt-v1.png
```

上传后必须回填一条**可审计的派生记录**；示例：

```json
{
  "assetId": "minhe-pocket-begonia-cat",
  "derivativeType": "AI_ASSISTED_DISPLAY_REDRAW",
  "derivativeOf": "assets/images/motifs/minhe-pocket-begonia-cat.png",
  "sourceSha256": "<original sha256>",
  "promptVersion": "2026-12-10",
  "model": "<actual model name>",
  "generatedAt": "<ISO-8601>",
  "fileName": "minhe-pocket-begonia-cat__gpt-v1.png",
  "imagebedKey": "assets/images/derivatives/minhe-pocket-begonia-cat__gpt-v1.png",
  "imagebedUrl": "<public URL>",
  "sha256": "<derivative sha256>",
  "width": 2048,
  "height": 2048,
  "reviewStatus": "PENDING",
  "reviewer": "<name>",
  "reviewNotes": "<overlay result; no invented detail>"
}
```

规则：

- `reviewStatus` 先 `PENDING`；通过叠图与人工检查后才 `APPROVED`。
- 进入公开 catalog、图鉴或 AI `search_motif_assets` 的素材都必须保留来源图版、许可与当前展示版本登记；AI 提取重绘必须明确标注不是历史原件，不能冒充独立原始提取件。
- 通过后只在展示层使用派生图；原图、原始 ROI 与来源链接保留。
- 已获展示确认的 `displayVariant` 可进入数字共创工作台；当前工作台只使用这类当前 AI 提取重绘图，原始抠图与旧 `redraws` 不作为工坊花纹。画布读取同源派生图副本，展示缩略图可走图床。
- 图床 URL 必须公开可读、CORS 允许站点来源；不能是需登录的临时链接。
- 不提供原图下载链接；不把图床 URL 写进文化事实字段。
- 页面必须同时显示“AI 辅助展示复绘”与原件来源/许可；不能只显示复绘图。

## 五、给 GPT 的整批说明（放在单张提示词前）

```text
We are preparing museum display derivatives for a Qinghai embroidery
archive. Each request contains exactly one source photograph and one
asset record. The source photograph is the only authority.

Your task is display clarification only, not creative restoration.
Do not add missing cultural content. If the source crop is incomplete,
return SOURCE_INCOMPLETE and stop.

We will check your result by overlaying it on the source at 50% opacity.
Any invented petal, leaf, knot, border, extra motif, crop, or colour
change will cause rejection. The original photograph remains the
catalogue record; your image will be labelled as an AI-assisted display
redraw and will not be presented as the original object.
```

## 六、当前不能交给 GPT 的内容

- 图 49：居室生活场景，不是独立纹样。
- 图 50：横向挂幅包含多组文字与纹样，缺少干净单母题边界；先补拍/重裁，不生成。
- 图 54：礼俗长枕语境，不是通用创作母题。
- H02：授权/来源映射未完成。
- 任何裁图已切掉主体的候选：先返回重裁，不能用生成补全。
- 旧六张无逐图依据 AI 图与六枚程序化演示纹样：继续隔离，不作为输入。

## 七、验收记录应写到哪里

- 派生图与 JSON 放 `assets/images/derivatives/`。
- 图床映射更新 `assets/data/imagebed-map.json`。
- 素材/派生关系更新 `assets/data/media-manifest.json`（新增字段，不覆盖原件条目）。
- 统计口径更新时，同时写 `TASKS.md`；不要只改页面数字。
