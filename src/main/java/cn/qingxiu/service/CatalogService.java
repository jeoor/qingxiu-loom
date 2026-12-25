package cn.qingxiu.service;

import cn.qingxiu.domain.CatalogEntry;
import cn.qingxiu.domain.CatalogPlate;
import cn.qingxiu.domain.CatalogSnapshot;
import cn.qingxiu.domain.CatalogSource;
import cn.qingxiu.repository.CatalogRepository;
import cn.qingxiu.repository.CuratedCatalogRepository;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Application-facing catalog query service. Loading/validation lives in the
 * CatalogRepository adapter; JSP pages, REST endpoints, Agent tools and recognition all
 * read this same snapshot. No database query or per-entry hardcoded provenance lives here.
 */
public final class CatalogService {
    private final CatalogSnapshot snapshot;
    private final List<CatalogSource> sources;
    private final List<CatalogEntry> records;
    private final List<CatalogEntry> assets;
    private final List<CatalogEntry> workbenchAssets;
    private final List<CatalogPlate> plates;
    private final Map<String, Integer> assetFigures;

    public CatalogService(InputStream evidence, InputStream manifest, InputStream catalog, InputStream plateInput) throws IOException {
        this(new CuratedCatalogRepository(evidence, manifest, catalog, plateInput));
    }

    public CatalogService(CatalogRepository repository) throws IOException {
        this(repository.load());
    }

    public CatalogService(CatalogSnapshot snapshot) {
        this.snapshot = snapshot;
        this.sources = snapshot.sources();
        this.records = snapshot.records();
        this.assets = snapshot.assets();
        this.workbenchAssets = snapshot.workbenchAssets();
        this.plates = snapshot.plates();
        this.assetFigures = snapshot.assetFigures();
    }

    public List<CatalogSource> getSources() { return sources; }
    public List<CatalogEntry> getRecords() { return records; }
    public List<CatalogEntry> getAssets() { return assets; }
    public List<CatalogEntry> getWorkbenchAssets() { return workbenchAssets; }
    public int getWorkbenchAssetCount() { return workbenchAssets.size(); }
    public int getOriginalAssetCount() {
        return (int) assets.stream().filter(entry -> !entry.getSampleType().equals("AI_EXTRACTION_REDRAW")).count();
    }
    public int getAiExtractionCount() {
        return (int) assets.stream().filter(entry -> entry.getSampleType().equals("AI_EXTRACTION_REDRAW")).count();
    }
    public int getAssetCount() { return assets.size(); }
    public int getDocumentCount() { return records.size(); }
    public int getSourceCount() { return sources.size(); }
    public long getSourceImageCount() { return assets.stream().map(CatalogEntry::getReferenceImage).distinct().count(); }
    public String getHeroImage() { return assets.isEmpty() ? "" : assets.get(0).getReferenceImage(); }
    public String getVersion() { return snapshot.version(); }
    public List<CatalogPlate> getPlates() { return plates; }
    public int getPlateCount() { return plates.size(); }
    public long getPatternPlateCount() { return plates.stream().filter(p -> p.getContext().equals("patterns")).count(); }

    public List<CatalogPlate> searchPlates(String query, String context) {
        String term = Objects.toString(query, "").strip().toLowerCase(java.util.Locale.ROOT);
        return plates.stream().filter(p -> context.equals("all") || p.getContext().equals(context))
            .filter(p -> (p.getTitle() + " " + p.getCaption() + " " + p.getFigure() + " " + p.getPhotographer())
                .toLowerCase(java.util.Locale.ROOT).contains(term)).toList();
    }

    public Optional<CatalogPlate> findPlate(String id) {
        return plates.stream().filter(p -> p.getId().equals(id)).findFirst();
    }

    public List<CatalogEntry> assetsForPlate(CatalogPlate plate) {
        return assets.stream().filter(entry -> eligibleFigure(entry.getAsset()) == plate.getFigure()).toList();
    }

    private int eligibleFigure(String asset) { return assetFigures.getOrDefault(asset, -1); }

    public List<CatalogEntry> search(String query, boolean imagesOnly) {
        String term = Objects.toString(query, "").strip().toLowerCase(java.util.Locale.ROOT);
        return (imagesOnly ? assets : records).stream()
            .filter(entry -> (entry.getName() + entry.getCategory() + entry.getProject() + entry.getDescription())
                .toLowerCase(java.util.Locale.ROOT).contains(term))
            .toList();
    }

    public Optional<CatalogEntry> find(String id) {
        return java.util.stream.Stream.concat(assets.stream(), records.stream())
            .filter(entry -> entry.getId().equals(id)).findFirst();
    }

    public Optional<CatalogEntry> findByAsset(String asset) {
        return java.util.stream.Stream.concat(assets.stream(), workbenchAssets.stream())
            .filter(entry -> entry.getAsset().equals(asset)).findFirst();
    }

    /** Resolve an Agent tool key that may be either a catalog id or an asset key. */
    public Optional<CatalogEntry> findIdOrAsset(String key) {
        Optional<CatalogEntry> byId = find(key);
        return byId.isPresent() ? byId : findByAsset(key);
    }

    public List<CatalogSource> sourcesFor(CatalogEntry entry) {
        return sources.stream().filter(source -> entry.getSourceIds().contains(source.getId())).toList();
    }

    /** Unified REST/JSON DTO for one catalog item (same fields for every entry point). */
    public Map<String, Object> itemPayload(CatalogEntry entry) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", entry.getId());
        row.put("name", entry.getName());
        row.put("category", entry.getCategory());
        row.put("project", entry.getProject());
        row.put("asset", entry.getAsset());
        row.put("description", entry.getDescription());
        row.put("region", entry.getRegion());
        row.put("sourceIds", entry.getSourceIds());
        row.put("sourceCount", entry.getSourceIds().size());
        row.put("sourceType", entry.getSourceType());
        row.put("sampleType", entry.getSampleType());
        row.put("sampleLabel", entry.getSampleLabel());
        row.put("license", entry.getLicense());
        row.put("editable", entry.isEditable());
        row.put("image", entry.getImage());
        row.put("displayImage", entry.getDisplayImage());
        row.put("referenceImage", entry.getReferenceImage());
        row.put("attribution", entry.getAttribution());
        row.put("originFigure", entry.getOriginFigure());
        row.put("originPage", entry.getOriginPage());
        row.put("dna", entry.getDna());
        row.put("pixelWidth", entry.getPixelWidth());
        row.put("pixelHeight", entry.getPixelHeight());
        return row;
    }

    public Map<String, Object> catalogPayload() {
        List<Map<String, Object>> items = assets.stream().map(this::itemPayload).toList();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("source", "CURATED_LOCAL");
        result.put("catalogVersion", snapshot.version());
        result.put("items", items);
        result.put("assetCount", assets.size());
        result.put("documentCount", records.size());
        result.put("sourceCount", sources.size());
        result.put("sourceImageCount", getSourceImageCount());
        return result;
    }

    public Map<String, Object> analytics() {
        Map<String, Integer> categories = new TreeMap<>(), regions = new TreeMap<>();
        Map<String, Integer> dimensions = new LinkedHashMap<>(), colors = new TreeMap<>(), sampleTypes = new TreeMap<>(), sourceAssets = new TreeMap<>();
        Map<String, Map<String, Integer>> categoryDimensions = new TreeMap<>();
        List<String> dimensionKeys = List.of("category", "elements", "colors", "composition", "meaning", "region");
        for (String key : dimensionKeys) dimensions.put(key, 0);
        assets.forEach(entry -> {
            categories.merge(entry.getCategory(), 1, Integer::sum);
            if (!entry.getRegion().isBlank()) regions.merge(entry.getRegion(), 1, Integer::sum);
            Map<String, Integer> byCategory = categoryDimensions.computeIfAbsent(entry.getCategory(), ignored -> {
                Map<String, Integer> row = new LinkedHashMap<>();
                for (String key : dimensionKeys) row.put(key, 0);
                return row;
            });
            for (String key : dimensionKeys) {
                if (hasDimension(entry, key)) {
                    dimensions.merge(key, 1, Integer::sum);
                    byCategory.merge(key, 1, Integer::sum);
                }
            }
            entry.getDnaColors().forEach(color -> colors.merge(color, 1, Integer::sum));
            sampleTypes.merge(entry.getSampleType(), 1, Integer::sum);
            entry.getSourceIds().forEach(source -> sourceAssets.merge(source, 1, Integer::sum));
        });
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("source", "CURATED_LOCAL");
        result.put("catalogVersion", snapshot.version());
        result.put("assetCount", assets.size());
        result.put("documentCount", records.size());
        result.put("sourceCount", sources.size());
        result.put("sourceImageCount", getSourceImageCount());
        result.put("categories", categories);
        result.put("regions", regions);
        result.put("dimensions", dimensions);
        result.put("colors", colors);
        result.put("sampleTypes", sampleTypes);
        result.put("sourceAssets", sourceAssets);
        result.put("categoryDimensions", categoryDimensions);
        result.put("scope", "仅统计本站已核验图像与登记文献，不代表青海非遗总量；DNA 空字段保持未知，不补造");
        return result;
    }

    private static boolean hasDimension(CatalogEntry entry, String key) {
        return switch (key) {
            case "category" -> !entry.getDnaCategory().isBlank();
            case "elements" -> !entry.getDnaElements().isEmpty();
            case "colors" -> !entry.getDnaColors().isEmpty();
            case "composition" -> !entry.getDnaComposition().isEmpty();
            case "meaning" -> !entry.getDnaMeaning().isEmpty();
            case "region" -> !entry.getDnaRegion().isBlank();
            default -> false;
        };
    }
}
