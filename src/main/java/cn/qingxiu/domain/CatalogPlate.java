package cn.qingxiu.domain;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** Curated source plate (original scanned page/figure) with attribution and license. */
public final class CatalogPlate {
    private final String id, title, context, contextLabel, image, thumbnail, photographer, license, referenceUrl, caption, captionScope;
    private final int figure, printedPage;

    public CatalogPlate(JsonObject row) {
        id = string(row, "id");
        title = string(row, "title");
        context = string(row, "context");
        contextLabel = string(row, "contextLabel");
        image = string(row, "image");
        thumbnail = string(row, "thumbnail");
        photographer = string(row, "photographer");
        license = string(row, "license");
        referenceUrl = string(row, "referenceUrl");
        caption = string(row, "caption");
        captionScope = string(row, "captionScope");
        figure = row.get("figure").getAsInt();
        printedPage = row.get("printedPage").getAsInt();
    }

    private static String string(JsonObject row, String key) {
        JsonElement value = row.get(key);
        return value == null || value.isJsonNull() ? "" : value.getAsString();
    }

    public String getId() { return id; }
    public String getTitle() { return title; }
    public String getContext() { return context; }
    public String getContextLabel() { return contextLabel; }
    public String getImage() { return image; }
    public String getThumbnail() { return thumbnail; }
    public String getPhotographer() { return photographer; }
    public String getLicense() { return license; }
    public String getReferenceUrl() { return referenceUrl; }
    public String getCaption() { return caption; }
    public String getCaptionScope() { return captionScope; }
    public int getFigure() { return figure; }
    public int getPrintedPage() { return printedPage; }
}
