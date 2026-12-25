package cn.qingxiu.service;

import cn.qingxiu.domain.CatalogEntry;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Function;

/** F13/F19: degradation is visible, engine names follow the loaded model, index cache is versioned. */
public final class RecognitionDiagnosticsTest {
    public static void main(String[] args) throws Exception {
        Path web = Path.of("").toAbsolutePath().resolve("src/main/webapp");
        CatalogService catalog = new CatalogService(
            Files.newInputStream(web.resolve("assets/data/pattern-evidence.json")),
            Files.newInputStream(web.resolve("assets/data/media-manifest.json")),
            Files.newInputStream(web.resolve("assets/data/patterns.json")),
            Files.newInputStream(web.resolve("assets/data/source-plates.json")));
        List<CatalogEntry> assets = catalog.getAssets();
        Function<String, InputStream> real = path -> {
            try { return Files.newInputStream(web.resolve(path)); }
            catch (IOException error) { throw new RuntimeException(error); }
        };

        PatternRecognitionService.resetCachesForTests();
        PatternRecognitionService.warm(assets, real);
        PatternRecognitionService.Diagnostics healthy = PatternRecognitionService.diagnostics();
        check("healthy warm indexes every asset", healthy.warmed() && healthy.indexedAssets() == assets.size()
            && healthy.totalAssets() == assets.size());
        check("healthy model state is loaded", "loaded".equals(healthy.modelState()) && !healthy.degraded());
        check("engine label follows the loaded model", healthy.engine().equals("local+global+orb-lite+fusion-v1"));
        check("cache version is a content hash", healthy.cacheVersion() != null && healthy.cacheVersion().matches("[0-9a-f]{64}"));

        String firstId = assets.get(0).getId();
        String firstImage = assets.get(0).getImage();
        PatternRecognitionService.invalidateIndex();
        Function<String, InputStream> missingOne = path -> path.equals(firstImage) ? null : real.apply(path);
        PatternRecognitionService.warm(assets, missingOne);
        PatternRecognitionService.Diagnostics partial = PatternRecognitionService.diagnostics();
        check("missing asset image marks the index degraded", partial.degraded() && partial.indexedAssets() == assets.size() - 1);
        check("degradation names the failed asset", partial.failures().stream().anyMatch(value -> value.startsWith(firstId + ":missing-image")));
        check("engine still names the loaded model", partial.engine().endsWith("fusion-v1"));

        PatternRecognitionService.resetCachesForTests();
        Function<String, InputStream> missingModel = path -> path.endsWith("recognition-model.json") ? null : real.apply(path);
        PatternRecognitionService.warm(assets, missingModel);
        PatternRecognitionService.Diagnostics fallback = PatternRecognitionService.diagnostics();
        check("missing model is an explicit fallback", "missing-fallback".equals(fallback.modelState()) && fallback.degraded());
        check("fallback engine is not mislabeled as fusion-v1", fallback.engine().equals("local+global+orb-lite+deterministic-fusion-v1"));
        check("fallback warning is visible", fallback.warnings().stream().anyMatch(value -> value.contains("recognition-model-missing")));

        String modelJson = Files.readString(web.resolve("assets/data/recognition-model.json"), StandardCharsets.UTF_8);
        JsonObject nineWeights = JsonParser.parseString(modelJson).getAsJsonObject();
        nineWeights.getAsJsonArray("weights").remove(9);
        PatternRecognitionService.resetCachesForTests();
        PatternRecognitionService.warm(assets, path -> path.endsWith("recognition-model.json")
            ? new ByteArrayInputStream(nineWeights.toString().getBytes(StandardCharsets.UTF_8))
            : real.apply(path));
        PatternRecognitionService.Diagnostics badShape = PatternRecognitionService.diagnostics();
        check("nine-weight model is rejected as invalid fallback",
            "invalid-fallback".equals(badShape.modelState()) && badShape.degraded()
                && badShape.engine().endsWith("deterministic-fusion-v1"));

        JsonObject zeroThreshold = JsonParser.parseString(modelJson).getAsJsonObject();
        zeroThreshold.addProperty("exactThreshold", 0);
        PatternRecognitionService.resetCachesForTests();
        PatternRecognitionService.warm(assets, path -> path.endsWith("recognition-model.json")
            ? new ByteArrayInputStream(zeroThreshold.toString().getBytes(StandardCharsets.UTF_8))
            : real.apply(path));
        check("zero exactThreshold is rejected instead of loosening EXACT",
            "invalid-fallback".equals(PatternRecognitionService.diagnostics().modelState()));

        JsonObject renamedModel = JsonParser.parseString(modelJson).getAsJsonObject();
        renamedModel.addProperty("version", "logistic-fusion-v2");
        PatternRecognitionService.resetCachesForTests();
        PatternRecognitionService.warm(assets, path -> path.endsWith("recognition-model.json")
            ? new ByteArrayInputStream(renamedModel.toString().getBytes(StandardCharsets.UTF_8))
            : real.apply(path));
        PatternRecognitionService.Diagnostics renamed = PatternRecognitionService.diagnostics();
        check("model version is reported from the loaded JSON",
            "loaded".equals(renamed.modelState()) && "logistic-fusion-v2".equals(renamed.model())
                && renamed.engine().equals("local+global+orb-lite+logistic-fusion-v2"));

        PatternRecognitionService.resetCachesForTests();
        PatternRecognitionService.warm(assets, real);
        String versionBefore = PatternRecognitionService.diagnostics().cacheVersion();
        PatternRecognitionService.warm(assets.subList(1, assets.size()), real);
        PatternRecognitionService.Diagnostics changed = PatternRecognitionService.diagnostics();
        check("catalog change invalidates the index cache", !versionBefore.equals(changed.cacheVersion())
            && changed.indexedAssets() == assets.size() - 1 && changed.totalAssets() == assets.size() - 1);

        CatalogEntry base = assets.get(0);
        CatalogEntry renamedEntry = new CatalogEntry(base.getId(), base.getName() + "·改名", base.getCategory(),
            base.getProject(), base.getDescription() + "·改", base.getImage(), base.getAsset(), base.isEditable(),
            base.getSourceIds(), base.getRegion(), base.getLicense(), base.getReferenceImage(), base.getSampleType(),
            base.getSourceType(), base.getPixelWidth(), base.getPixelHeight());
        renamedEntry.setAttribution(base.getAttribution());
        renamedEntry.setOriginFigure(base.getOriginFigure());
        renamedEntry.setOriginPage(base.getOriginPage());
        renamedEntry.setDisplayImage(base.getDisplayImage());
        renamedEntry.setRedrawNote(base.getRedrawNote());
        renamedEntry.setDna(base.getDna());
        java.util.List<CatalogEntry> metadataChanged = new java.util.ArrayList<>(assets);
        metadataChanged.set(0, renamedEntry);
        PatternRecognitionService.resetCachesForTests();
        PatternRecognitionService.warm(assets, real);
        String metadataBefore = PatternRecognitionService.diagnostics().cacheVersion();
        PatternRecognitionService.warm(metadataChanged, real);
        check("metadata-only catalog change invalidates the recognition cache",
            !metadataBefore.equals(PatternRecognitionService.diagnostics().cacheVersion())
                && PatternRecognitionService.diagnostics().indexedAssets() == assets.size());

        PatternRecognitionService.resetCachesForTests();
        PatternRecognitionService.warm(assets, real);
        System.out.println("recognition diagnostics test passed.");
    }

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        System.out.println("PASS " + name);
    }
}
