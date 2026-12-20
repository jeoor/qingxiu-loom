# 活动素材范围 · 2026-12-18（50 枚创作素材）

## 当前站点准入

网站当前发布 **50 枚创作素材**，全部进入公开图鉴、`/api/catalog`（MySQL）和数字共创工坊：

- **16 枚**保留独立原图局部与当前 AI 展示复绘的对照；
- **34 枚**由研究图录图版提取，以当前 AI 提取重绘呈现。它们没有登记为历史原件，不冒充独立原始提取件；来源图版、署名和许可逐项保留。其中 23 枚此前只有来源图版和重绘图，11 枚的图档仍留在内部来源档案中。
- 以上 50 枚均有当前派生 PNG、`displayVariant` 和来源图版依据；页面、`patterns.json`、`media-manifest.json` 与 MySQL 的发布数对齐为 50。

详情页对 34 枚来源图版提取素材明确标注“AI 提取重绘”，不把 AI 图称作历史原件；对 16 枚保留原图局部对照。

## 仍隔离，不进入站点

以下 5 组有视觉缺陷，继续隔离，不进入 catalog 或工作台：

- `minhe-sole-green-backstitch-flower`
- `minhe-heel-pekinese-scroll`
- `minhe-heel-gourd-pair`
- `minhe-heel-green-gourd-scroll`
- `minhe-fan-holder-floral-branch`

4 张 v2 返工版本仅作内部档案，未自动替换或接入。

## 图案计数规则

- 贴布造型、纸样、珠饰不单独计作刺绣图案。
- 真正以针线绣成的几何纹保留。
- 围腰、头饰等只有在正文/图注核对了工艺与器物关系后，才补入来源依据。
- 重绘图不增加“传统纹样原件”数量，也不替代原片；页面必须把 AI 提取重绘与原件对照分开标注。

## 数据库与回滚

- `database/017_all_creation_assets.sql` 幂等补齐缺失的 50 枚 `pattern` / `pattern_dna` 记录，不删除既有行。
- Git 提交记录保存本次 50 枚目录的统一变更；`.runtime/media-manifest.before-promotion-*.json` 与 `.runtime/patterns.before-promotion-*.json` 保留变更前清单。
- 早期 2026-12-11 的备份仍在 `.runtime/backup/`。
