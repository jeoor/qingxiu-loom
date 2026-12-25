package cn.qingxiu.service;

import cn.qingxiu.domain.CatalogEntry;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Renders the recognition result card on the server so the JSP/Java layer owns the
 * result markup, provenance labels and DNA presentation. The browser only handles
 * capture, upload and the AI vision review request.
 */
public final class RecognitionCardRenderer {
    private RecognitionCardRenderer() { }

    public static String render(CatalogEntry entry, String relation, int confidence,
                                List<PatternRecognitionService.Result> results, String base, Map<String, Object> topEvidence) {
        Relation rel = relation(relation);
        String display = entry.getDisplayImage();
        String plate = entry.getReferenceImage();
        List<String[]> dna = dnaItems(entry);
        String description = entry.getDescription().isBlank()
            ? "这枚纹样的文字记录还比较少，建议打开完整档案查看来源图版、审核说明与更多资料。"
            : entry.getDescription();
        List<PatternRecognitionService.Result> others = new ArrayList<>();
        if (results != null) {
            for (int index = 1; index < results.size(); index++) {
                PatternRecognitionService.Result item = results.get(index);
                if (item.entry() != null && !item.entry().getId().equals(entry.getId()) && !"UNKNOWN".equals(item.relation())) {
                    others.add(item);
                }
            }
        }
        String patternUrl = esc(base + "patterns/" + url(entry.getId()));
        String studioUrl = esc(base + "studio?motif=" + url(entry.getId()));
        String where = where(entry);
        String sourceIds = String.join("、", entry.getSourceIds());
        String meta = joinNonBlank(" · ", entry.getCategory(), entry.getProject());
        if (meta.isBlank()) meta = "青绣纹样档案";
        String kind = sampleKind(entry.getSampleType());

        StringBuilder html = new StringBuilder(4096);
        html.append("\n      <article class=\"recognize-card\">\n")
            .append("        <div class=\"recognize-card-media\">\n")
            .append("          <figure class=\"recognize-media recognize-media-match\">\n");
        if (!display.isBlank()) {
            html.append("            <img src=\"").append(esc(base + display)).append("\" alt=\"")
                .append(esc(entry.getName())).append("\" loading=\"eager\" decoding=\"async\">\n");
        }
        html.append("            <figcaption>识别到的纹样</figcaption>\n")
            .append("          </figure>\n");
        if (!plate.isBlank()) {
            html.append("          <figure class=\"recognize-media recognize-media-plate\">\n")
                .append("            <img src=\"").append(esc(base + plate)).append("\" alt=\"来源图版\" loading=\"eager\" decoding=\"async\">\n")
                .append("            <figcaption>来源图版 · 实物照片</figcaption>\n")
                .append("          </figure>\n");
        }
        html.append("        </div>\n")
            .append("        <div class=\"recognize-card-body\">\n")
            .append("          <div class=\"recognize-verdict ").append(rel.css()).append("\">\n")
            .append("            <span class=\"recognize-verdict-tag\">").append(esc(rel.tag())).append("</span>\n")
            .append("            <div><strong>").append(esc(rel.label())).append("</strong><small>模型融合分 ")
            .append(confidence).append(" · 非准确率</small></div>\n")
            .append("          </div>\n");
        String localNote = localNote(relation, topEvidence);
        if (!localNote.isBlank()) {
            html.append("          <p class=\"recognize-caution\">").append(esc(localNote)).append("</p>\n");
        }
        if ("SIMILAR".equals(relation)) {
            html.append("          <p class=\"recognize-caution\">形态相近，仅作参考；请对照来源图版。</p>\n");
        }
        html.append("          <h2>").append(esc(entry.getName())).append("</h2>\n")
            .append("          <p class=\"recognize-card-meta\">").append(esc(meta)).append("</p>\n\n")
            .append("          <section class=\"recognize-section\">\n")
            .append("            <h3>纹样小记</h3>\n")
            .append("            <p>").append(esc(description)).append("</p>\n");
        if (!dna.isEmpty()) {
            html.append("            <dl class=\"recognize-dna\">");
            for (String[] row : dna) {
                html.append("<div><dt>").append(esc(row[0])).append("</dt><dd>").append(esc(row[1])).append("</dd></div>");
            }
            html.append("</dl>\n");
        } else {
            html.append("            <p class=\"recognize-dna-pending\">六维 DNA 暂无登记，先以来源图版与档案为准。</p>\n");
        }
        html.append("          </section>\n\n")
            .append("          <section class=\"recognize-source\">\n")
            .append("            <p class=\"recognize-source-label\">来源与授权</p>\n");
        if (!entry.getAttribution().isBlank()) {
            html.append("            <p>").append(esc(entry.getAttribution())).append("</p>\n");
        } else {
            html.append("            <p>来源图版与摄影署名见完整档案。</p>\n");
        }
        if (!where.isBlank()) {
            html.append("            <p>来源图版位置：").append(esc(where));
            if (!sourceIds.isBlank()) html.append(" · 来源 ").append(esc(sourceIds));
            html.append("</p>\n");
        }
        if (!entry.getLicense().isBlank()) {
            html.append("            <p>许可：").append(esc(entry.getLicense())).append("</p>\n");
        }
        if (!kind.isBlank()) {
            html.append("            <p class=\"recognize-source-kind\">").append(esc(kind)).append("</p>\n");
        }
        html.append("          </section>\n\n")
            .append("          <section class=\"recognize-ai\" data-ai-block>\n")
            .append("            <header class=\"recognize-ai-head\">\n")
            .append("              <span class=\"recognize-ai-mark\" aria-hidden=\"true\">✦</span>\n")
            .append("              <div><strong>青绣 AI · 视觉复核</strong><small>对照图片与候选 · 可能出错</small></div>\n")
            .append("            </header>\n")
            .append("            <div class=\"recognize-ai-body\" data-ai-body>\n")
            .append("              <div class=\"recognize-ai-loading\"><span class=\"recognize-spinner\" aria-hidden=\"true\"></span><span>AI 正在看图比对…</span></div>\n")
            .append("            </div>\n")
            .append("          </section>\n\n")
            .append("          <div class=\"recognize-actions\">\n")
            .append("            <a class=\"btn primary\" href=\"").append(patternUrl).append("\">查看完整档案 <span>↗</span></a>\n")
            .append("            <a class=\"btn secondary\" href=\"").append(studioUrl).append("\">带入共创工坊</a>\n")
            .append("          </div>\n");
        if (!others.isEmpty()) {
            html.append("          <div class=\"recognize-others\"><span>也看看：</span>");
            for (PatternRecognitionService.Result item : others) {
                Relation other = relation(item.relation());
                html.append("<a href=\"").append(esc(base + "patterns/" + url(item.entry().getId()))).append("\"><span>")
                    .append(esc(other.tag())).append("</span>").append(esc(item.entry().getName())).append("</a>");
            }
            html.append("</div>\n");
        }
        html.append("        </div>\n      </article>");
        return html.toString();
    }

    private static List<String[]> dnaItems(CatalogEntry entry) {
        List<String[]> rows = new ArrayList<>();
        addIfPresent(rows, "类别", entry.getDnaCategory());
        addIfPresent(rows, "元素", String.join("、", entry.getDnaElements()));
        addIfPresent(rows, "配色", String.join("、", entry.getDnaColors()));
        addIfPresent(rows, "构图", String.join("、", entry.getDnaComposition()));
        addIfPresent(rows, "寓意", String.join("、", entry.getDnaMeaning()));
        addIfPresent(rows, "地域", entry.getDnaRegion());
        return rows;
    }

    private static void addIfPresent(List<String[]> rows, String label, String value) {
        if (value != null && !value.isBlank()) rows.add(new String[]{label, value.trim()});
    }

    private static String sampleKind(String sampleType) {
        if ("AI_EXTRACTION_REDRAW".equals(sampleType)) return "AI 提取重绘 · 非原件";
        if ("MASKED_CUTOUT".equals(sampleType)) return "实物取样 · 蒙版提取";
        if ("RECTANGULAR_SAMPLE".equals(sampleType)) return "实物取样";
        return "";
    }

    private static String where(CatalogEntry entry) {
        List<String> parts = new ArrayList<>();
        if (!entry.getOriginFigure().isBlank()) parts.add("Fig." + entry.getOriginFigure());
        if (!entry.getOriginPage().isBlank()) parts.add("p." + entry.getOriginPage());
        return String.join(" · ", parts);
    }

    private static String joinNonBlank(String separator, String first, String second) {
        List<String> parts = new ArrayList<>();
        if (first != null && !first.isBlank()) parts.add(first.trim());
        if (second != null && !second.isBlank()) parts.add(second.trim());
        return String.join(separator, parts);
    }

    private static Relation relation(String relation) {
        if ("EXACT".equals(relation)) return new Relation("EXACT", "强几何对应", "is-exact");
        if ("SIMILAR".equals(relation)) return new Relation("SIMILAR", "形态相近", "is-similar");
        return new Relation("MATCH", "相近图样", "is-similar");
    }

    private static String url(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String esc(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;").replace("'", "&#39;");
    }

    /** Tells the user when EXACT came from a crop/local region instead of a whole-motif frame. */
    static String localNote(String relation, Map<String, Object> evidence) {
        // EXACT already requires exactGeometry + localSupport >= 8 (see
        // PatternRecognitionService.localExact), so the hint depends only on how much of the
        // motif/frame the transform actually covers. This keeps low-coverage EXACT hints even
        // if an older caller did not compute matchMode.
        if (!"EXACT".equals(relation) || evidence == null) return "";
        double coverage = number(evidence.get("coverage"));
        double queryCoverage = number(evidence.get("queryCoverage"));
        double regionArea = 1;
        if (evidence.get("matchedQueryRegion") instanceof Map<?, ?> region && region.get("area") instanceof Number area) {
            regionArea = area.doubleValue();
        }
        if (coverage >= 0.6 && queryCoverage >= 0.6 && regionArea >= 0.5) return "";
        return "局部特征匹配：画面只包含纹样的一部分，结果按可见区域与图库比对。";
    }

    private static double number(Object value) {
        return value instanceof Number number ? number.doubleValue() : 0;
    }

    private record Relation(String tag, String label, String css) { }
}
