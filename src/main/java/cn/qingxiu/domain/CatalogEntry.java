package cn.qingxiu.domain;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Canonical catalog item shared by JSP pages, REST DTO and internal Agent tools. The image
 * fields refer to repository-local asset paths; provenance, license and DNA travel with the
 * item so no entry point has to hardcode a source or license.
 */
public final class CatalogEntry {
    private final String id, name, category, project, description, image, asset, region, license, referenceImage, sampleType, sourceType;
    private JsonObject dna = new JsonObject();
    private final int pixelWidth, pixelHeight;
    private String displayImage = "", redrawNote = "";
    private String attribution = "", originFigure = "", originPage = "";
    private final boolean editable;
    private final List<String> sourceIds;

    public CatalogEntry(String id, String name, String category, String project, String description,
                        String image, String asset, boolean editable, List<String> sourceIds,
                        String region, String license, String referenceImage, String sampleType,
                        String sourceType, int pixelWidth, int pixelHeight) {
        this.id = id;
        this.name = name;
        this.category = category;
        this.project = project;
        this.description = description;
        this.image = image;
        this.asset = asset;
        this.editable = editable;
        this.sourceIds = sourceIds;
        this.region = region;
        this.license = license;
        this.referenceImage = referenceImage;
        this.sampleType = sampleType;
        this.sourceType = sourceType == null ? "" : sourceType;
        this.pixelWidth = pixelWidth;
        this.pixelHeight = pixelHeight;
    }

    public String getId() { return id; }
    public String getName() { return name; }
    public String getCategory() { return category; }
    public String getProject() { return project; }
    public String getDescription() { return description; }
    public String getImage() { return image; }
    public String getAsset() { return asset; }
    public boolean isEditable() { return editable; }
    public List<String> getSourceIds() { return sourceIds; }
    public String getRegion() { return region; }
    public String getLicense() { return license; }
    public String getReferenceImage() { return referenceImage; }
    public String getSourceType() { return sourceType; }
    public String getDisplayImage() { return displayImage.isBlank() ? image : displayImage; }
    public String getAttribution() { return attribution; }
    public String getOriginFigure() { return originFigure; }
    public String getOriginPage() { return originPage; }
    public boolean isHasRedraw() { return !displayImage.isBlank(); }
    public String getRedrawNote() { return redrawNote; }
    public String getSampleType() { return sampleType; }
    public String getSampleLabel() {
        return switch (sampleType) {
            case "RECTANGULAR_SAMPLE" -> "矩形取样 · 含布底";
            case "MASKED_CUTOUT" -> "背景剥离抠图";
            case "AI_EXTRACTION_REDRAW" -> "AI 提取重绘";
            default -> "原图有据";
        };
    }

    public JsonObject getDna() { return dna.deepCopy(); }
    public String getDnaJson() { return dna.toString(); }
    public String getDnaCategory() { return dnaString("category"); }
    public List<String> getDnaElements() { return dnaList("elements"); }
    public List<String> getDnaColors() { return dnaList("colors"); }
    public List<String> getDnaComposition() { return dnaList("composition"); }
    public List<String> getDnaMeaning() { return dnaList("meaning"); }
    public String getDnaRegion() { return dnaString("region"); }
    public int getDnaFilled() {
        int count = 0;
        if (!getDnaCategory().isBlank()) count++;
        if (!getDnaElements().isEmpty()) count++;
        if (!getDnaColors().isEmpty()) count++;
        if (!getDnaComposition().isEmpty()) count++;
        if (!getDnaMeaning().isEmpty()) count++;
        if (!getDnaRegion().isBlank()) count++;
        return count;
    }
    private String dnaString(String key) {
        JsonElement value = dna.get(key);
        return value == null || value.isJsonNull() ? "" : value.getAsString();
    }
    public String getDnaColorHex(String name) {
        return switch (name) {
            case "墨绿" -> "#1f4d3a"; case "明黄" -> "#f2c14e"; case "朱红" -> "#c43b2f";
            case "橘红" -> "#e56b3f"; case "橙红" -> "#d9542b"; case "橙黄" -> "#e8a33d";
            case "正红" -> "#b52a2a"; case "洋红" -> "#c2185b"; case "深红" -> "#7f1d1d";
            case "深绿" -> "#14532d"; case "湖蓝" -> "#2a7f8f"; case "灰" -> "#8a8f8c";
            case "玫红" -> "#d94f70"; case "白色" -> "#f5f2e9"; case "米白" -> "#e8dfcf";
            case "粉红" -> "#e8a0b0"; case "粉色" -> "#e6b3c0"; case "紫红" -> "#7e2a53";
            case "翠绿" -> "#2e8b57"; case "金黄" -> "#d4a017"; case "靛蓝" -> "#264e70";
            default -> "#BE925B";
        };
    }
    private List<String> dnaList(String key) {
        JsonElement value = dna.get(key);
        if (value == null || !value.isJsonArray()) return List.of();
        List<String> values = new ArrayList<>();
        for (JsonElement item : value.getAsJsonArray()) {
            if (!item.isJsonNull() && !item.getAsString().isBlank()) values.add(item.getAsString());
        }
        return List.copyOf(values);
    }
    public int getPixelWidth() { return pixelWidth; }
    public int getPixelHeight() { return pixelHeight; }
    public String getPixelSize() { return pixelWidth > 0 && pixelHeight > 0 ? pixelWidth + " × " + pixelHeight + " px" : ""; }

    // Loader-owned presentation metadata.
    public void setDna(JsonObject dna) { this.dna = dna == null ? new JsonObject() : dna.deepCopy(); }
    public void setAttribution(String attribution) { this.attribution = attribution == null ? "" : attribution; }
    public void setOriginFigure(String originFigure) { this.originFigure = originFigure == null ? "" : originFigure; }
    public void setOriginPage(String originPage) { this.originPage = originPage == null ? "" : originPage; }
    public void setDisplayImage(String displayImage) { this.displayImage = displayImage == null ? "" : displayImage; }
    public void setRedrawNote(String redrawNote) { this.redrawNote = redrawNote == null ? "" : redrawNote; }

    /** Read-only JSON projection for map-based API consumers; contains no mutable internals. */
    public JsonObject dnaCopy() { return dna.deepCopy(); }

    public JsonArray sourceIdArray() {
        JsonArray array = new JsonArray();
        sourceIds.forEach(array::add);
        return array;
    }
}
