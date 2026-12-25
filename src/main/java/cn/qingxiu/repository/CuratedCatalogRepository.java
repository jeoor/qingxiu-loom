package cn.qingxiu.repository;

import cn.qingxiu.domain.CatalogEntry;
import cn.qingxiu.domain.CatalogPlate;
import cn.qingxiu.domain.CatalogSnapshot;
import cn.qingxiu.domain.CatalogSource;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Reads the curated manifest sources and enforces source/admission checks before exposing
 * any asset. This remains the single active catalog: the MySQL pattern tables are an
 * administrative projection without the per-item attribution/display provenance fields, so
 * switching them into the active catalog silently would produce a different item contract.
 * See docs/architecture.md for the migration plan.
 */
public final class CuratedCatalogRepository implements CatalogRepository {
    private final InputStream evidence, manifest, catalog, plateInput;
    private volatile CatalogSnapshot cached;

    public CuratedCatalogRepository(InputStream evidence, InputStream manifest, InputStream catalog, InputStream plateInput) {
        this.evidence = evidence;
        this.manifest = manifest;
        this.catalog = catalog;
        this.plateInput = plateInput;
    }

    @Override
    public CatalogSnapshot load() throws IOException {
        CatalogSnapshot current = cached;
        if (current != null) return current;
        synchronized (this) {
            if (cached != null) return cached;
            cached = parse();
            return cached;
        }
    }

    private CatalogSnapshot parse() throws IOException {
        JsonObject registry = object(evidence);
        List<CatalogSource> sourceList = new ArrayList<>();
        for (JsonElement value : registry.getAsJsonArray("sources")) {
            JsonObject row = value.getAsJsonObject();
            String url = string(row, "url");
            if (!url.startsWith("https://")) throw new IOException("Source links must use HTTPS");
            sourceList.add(new CatalogSource(string(row, "id"), string(row, "title"), string(row, "publisher"), url,
                string(row, "locator"), string(row, "verifiedAt"), string(row, "license")));
        }
        List<CatalogSource> sources = List.copyOf(sourceList);
        Set<String> sourceIds = new HashSet<>();
        sources.forEach(source -> sourceIds.add(source.getId()));

        List<CatalogEntry> documentList = new ArrayList<>();
        for (JsonElement value : registry.getAsJsonArray("records")) {
            JsonObject row = value.getAsJsonObject();
            List<String> refs = references(row);
            if (refs.isEmpty() || !sourceIds.containsAll(refs)) throw new IOException("Document lacks a registered source");
            documentList.add(new CatalogEntry(string(row, "id"), string(row, "name"), string(row, "category"),
                string(row, "project"), string(row, "description"), "", "", false, refs,
                string(row, "region"), "", "", "", "", 0, 0));
        }
        List<CatalogEntry> records = List.copyOf(documentList);

        JsonObject manifestRoot = object(manifest);
        Map<String, JsonObject> eligible = new LinkedHashMap<>();
        for (JsonElement value : manifestRoot.getAsJsonArray("assets")) {
            JsonObject row = value.getAsJsonObject();
            JsonObject proof = row.has("originEvidence") && row.get("originEvidence").isJsonObject()
                ? row.getAsJsonObject("originEvidence") : new JsonObject();
            if (flag(row, "editable") && flag(row, "displayAllowed") && string(row, "sourceType").equals("REAL")
                && string(row, "verificationStatus").equals("VERIFIED") && string(row, "rightsStatus").equals("CLEARED")
                && sourceIds.contains(string(proof, "sourceId")) && !string(proof, "referenceImageId").isBlank()
                && localImage(string(row, "gallery")) && localImage(string(row, "cutout")) && localImage(string(row, "reference"))) {
                eligible.put(string(row, "id"), row);
            }
        }

        List<CatalogEntry> imageList = new ArrayList<>();
        for (JsonElement value : array(catalog)) {
            JsonObject row = value.getAsJsonObject();
            JsonObject media = eligible.get(string(row, "asset"));
            if (media == null) continue;
            List<String> refs = references(media);
            if (refs.isEmpty() || !sourceIds.containsAll(refs)) continue;
            CatalogEntry entry = new CatalogEntry(string(row, "id"), string(row, "name"), string(row, "category"),
                string(row, "project"), string(row, "description"), string(media, "gallery"), string(row, "asset"),
                true, refs, string(row, "region"), string(media, "license"), string(media, "reference"),
                string(media, "sampleType"), string(row, "sourceType"), intValue(media, "pixelWidth"), intValue(media, "pixelHeight"));
            if (row.has("dna") && row.get("dna").isJsonObject()) entry.setDna(row.getAsJsonObject("dna").deepCopy());
            imageList.add(entry);
        }
        List<CatalogEntry> assets = List.copyOf(imageList);
        Map<String, Integer> assetFigures = new HashMap<>();
        for (CatalogEntry entry : assets) {
            JsonObject media = eligible.get(entry.getAsset());
            entry.setAttribution(string(media, "attribution"));
            JsonObject proof = media.has("originEvidence") && media.get("originEvidence").isJsonObject()
                ? media.getAsJsonObject("originEvidence") : null;
            if (proof != null) {
                entry.setOriginFigure(string(proof, "figure"));
                entry.setOriginPage(string(proof, "page"));
                if (proof.has("figure") && proof.get("figure").isJsonPrimitive()) {
                    assetFigures.put(entry.getAsset(), proof.get("figure").getAsInt());
                }
            }
            if (media.has("displayVariant")) {
                JsonObject variant = media.getAsJsonObject("displayVariant");
                if (string(variant, "reviewStatus").equals("APPROVED_FOR_DISPLAY")
                    && string(variant, "sourceType").equals("AI_GENERATED")
                    && string(variant, "masterMotifId").equals(entry.getId())
                    && localImage(string(variant, "image"))) {
                    entry.setDisplayImage(string(variant, "image"));
                    entry.setRedrawNote(string(variant, "reviewNote"));
                }
            }
        }

        List<CatalogEntry> workbench = new ArrayList<>(assets.stream().filter(CatalogEntry::isHasRedraw).toList());
        Set<String> workbenchIds = new HashSet<>();
        workbench.forEach(entry -> workbenchIds.add(entry.getId()));
        for (JsonElement value : manifestRoot.getAsJsonArray("assets")) {
            JsonObject row = value.getAsJsonObject();
            if (!flag(row, "workbenchEligible")) continue;
            String id = string(row, "id");
            if (id.isBlank() || workbenchIds.contains(id)) continue;
            JsonObject variant = row.has("displayVariant") && row.get("displayVariant").isJsonObject()
                ? row.getAsJsonObject("displayVariant") : null;
            if (variant == null || !string(variant, "reviewStatus").equals("APPROVED_FOR_WORKBENCH")
                || !string(variant, "sourceType").equals("AI_GENERATED")
                || !string(variant, "masterMotifId").equals(id)
                || !localImage(string(variant, "image"))) continue;
            List<String> refs = references(row);
            if (refs.isEmpty() || !sourceIds.containsAll(refs)) continue;
            CatalogEntry entry = new CatalogEntry(id, string(row, "label"), string(row, "category"), string(row, "project"),
                string(row, "description"), string(variant, "image"), id, false, refs, string(row, "region"),
                string(row, "license"), string(row, "reference"), "AI_EXTRACTION_REDRAW", string(row, "sourceType"), 0, 0);
            entry.setDisplayImage(string(variant, "image"));
            entry.setRedrawNote(string(variant, "reviewNote"));
            workbench.add(entry);
            workbenchIds.add(id);
        }
        List<CatalogEntry> workbenchAssets = List.copyOf(workbench);

        List<CatalogPlate> plateList = new ArrayList<>();
        Set<String> plateIds = new HashSet<>();
        Set<Integer> figureIds = new HashSet<>();
        for (JsonElement value : object(plateInput).getAsJsonArray("records")) {
            JsonObject row = value.getAsJsonObject();
            int figure = row.get("figure").getAsInt();
            if (!sourceIds.contains(string(row, "sourceId")) || !localImage(string(row, "image"))
                || !localImage(string(row, "thumbnail")) || !string(row, "referenceUrl").startsWith("https://")
                || !plateIds.add(string(row, "id")) || !figureIds.add(figure)) throw new IOException("Invalid source plate");
            plateList.add(new CatalogPlate(row));
        }
        List<CatalogPlate> plates = List.copyOf(plateList);

        CatalogSnapshot snapshot = new CatalogSnapshot(sources, records, assets, workbenchAssets, plates, Map.copyOf(assetFigures),
            versionOf(sources, records, assets, workbenchAssets, plates, assetFigures));
        return snapshot;
    }

    private static String versionOf(List<CatalogSource> sources, List<CatalogEntry> records,
                                    List<CatalogEntry> assets, List<CatalogEntry> workbench,
                                    List<CatalogPlate> plates, Map<String, Integer> assetFigures) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            StringBuilder text = new StringBuilder();
            for (CatalogSource source : sources) {
                text.append("S|").append(source.getId()).append('|').append(source.getTitle()).append('|')
                    .append(source.getPublisher()).append('|').append(source.getUrl()).append('|')
                    .append(source.getLocator()).append('|').append(source.getVerifiedAt()).append('|')
                    .append(source.getLicense()).append('\n');
            }
            for (List<CatalogEntry> group : List.of(records, assets, workbench)) {
                for (CatalogEntry entry : group) {
                    text.append("E|").append(entry.getId()).append('|').append(entry.getAsset()).append('|')
                        .append(entry.getName()).append('|').append(entry.getCategory()).append('|')
                        .append(entry.getProject()).append('|').append(entry.getDescription()).append('|')
                        .append(entry.getRegion()).append('|').append(entry.getSourceIds()).append('|')
                        .append(entry.getImage()).append('|').append(entry.getDisplayImage()).append('|')
                        .append(entry.getReferenceImage()).append('|').append(entry.getLicense()).append('|')
                        .append(entry.getSourceType()).append('|').append(entry.getSampleType()).append('|')
                        .append(entry.isEditable()).append('|').append(entry.getAttribution()).append('|')
                        .append(entry.getOriginFigure()).append('|').append(entry.getOriginPage()).append('|')
                        .append(entry.getPixelWidth()).append('x').append(entry.getPixelHeight()).append('|')
                        .append(entry.getRedrawNote()).append('|').append(entry.getDnaJson()).append('\n');
                }
            }
            for (CatalogPlate plate : plates) {
                text.append("P|").append(plate.getId()).append('|').append(plate.getTitle()).append('|')
                    .append(plate.getContext()).append('|').append(plate.getContextLabel()).append('|')
                    .append(plate.getImage()).append('|').append(plate.getThumbnail()).append('|')
                    .append(plate.getPhotographer()).append('|').append(plate.getLicense()).append('|')
                    .append(plate.getReferenceUrl()).append('|').append(plate.getCaption()).append('|')
                    .append(plate.getCaptionScope()).append('|').append(plate.getFigure()).append('|')
                    .append(plate.getPrintedPage()).append('\n');
            }
            for (Map.Entry<String, Integer> figure : new TreeMap<>(assetFigures).entrySet()) {
                text.append("F|").append(figure.getKey()).append('|').append(figure.getValue()).append('\n');
            }
            return HexFormat.of().formatHex(digest.digest(text.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (Exception error) {
            return "size-" + (sources.size() + records.size() + assets.size() + workbench.size() + plates.size());
        }
    }

    private static boolean localImage(String path) {
        return path.matches("assets/images/[A-Za-z0-9/_-]+\\.(png|webp|jpg|jpeg)");
    }
    private static String string(JsonObject row, String key) {
        JsonElement value = row.get(key);
        return value == null || value.isJsonNull() ? "" : value.getAsString();
    }
    private static boolean flag(JsonObject row, String key) {
        return row.has(key) && row.get(key).isJsonPrimitive() && row.get(key).getAsBoolean();
    }
    private static int intValue(JsonObject row, String key) {
        JsonElement value = row.get(key);
        return value == null || !value.isJsonPrimitive() ? 0 : value.getAsInt();
    }
    private static List<String> references(JsonObject row) {
        if (!row.has("sourceIds") || !row.get("sourceIds").isJsonArray()) return List.of();
        List<String> ids = new ArrayList<>();
        row.getAsJsonArray("sourceIds").forEach(value -> ids.add(value.getAsString()));
        return List.copyOf(ids);
    }
    private static JsonObject object(InputStream input) throws IOException { return read(input).getAsJsonObject(); }
    private static JsonArray array(InputStream input) throws IOException { return read(input).getAsJsonArray(); }
    private static JsonElement read(InputStream input) throws IOException {
        if (input == null) throw new IOException("Missing curated registry");
        try (input; Reader reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader);
        } catch (RuntimeException error) {
            throw new IOException("Invalid curated registry", error);
        }
    }
}
