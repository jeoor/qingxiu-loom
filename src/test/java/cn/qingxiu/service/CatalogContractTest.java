package cn.qingxiu.service;

import cn.qingxiu.domain.CatalogEntry;
import cn.qingxiu.domain.CatalogSnapshot;
import cn.qingxiu.repository.CuratedCatalogRepository;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** F3/F15/F19 contract: one catalog snapshot/dto for JSP, REST, Agent and recognition. */
public final class CatalogContractTest {
    public static void main(String[] args) throws Exception {
        Path web = Path.of("").toAbsolutePath().resolve("src/main/webapp");
        CatalogService catalog = new CatalogService(
            Files.newInputStream(web.resolve("assets/data/pattern-evidence.json")),
            Files.newInputStream(web.resolve("assets/data/media-manifest.json")),
            Files.newInputStream(web.resolve("assets/data/patterns.json")),
            Files.newInputStream(web.resolve("assets/data/source-plates.json")));
        List<CatalogEntry> assets = catalog.getAssets();
        check("catalog exposes all 50 verified assets", assets.size() == 50);
        check("every item carries provenance and license",
            assets.stream().allMatch(entry -> !entry.getLicense().isBlank() && !entry.getSourceIds().isEmpty()
                && !entry.getAttribution().isBlank() && !entry.getReferenceImage().isBlank()
                && !entry.getDisplayImage().isBlank() && entry.getDna() != null));
        check("source registry contains the H05 source used by the manifest",
            catalog.getSources().stream().anyMatch(source -> "H05".equals(source.getId()) && !source.getLicense().isBlank()));

        Map<String, Object> payload = catalog.catalogPayload();
        check("REST payload source is the curated snapshot", "CURATED_LOCAL".equals(payload.get("source"))
            && catalog.getVersion().equals(payload.get("catalogVersion")));
        List<?> items = (List<?>) payload.get("items");
        check("REST item count matches assets", items.size() == assets.size());
        for (int i = 0; i < items.size(); i++) {
            Map<?, ?> item = (Map<?, ?>) items.get(i);
            CatalogEntry entry = assets.get(i);
            check("REST item id matches assets", entry.getId().equals(item.get("id")));
            for (String key : new String[]{"name", "category", "project", "asset", "description", "region", "sourceIds",
                "license", "sourceType", "sampleType", "image", "displayImage", "referenceImage", "attribution",
                "originFigure", "originPage", "dna"}) {
                if (!item.containsKey(key)) throw new AssertionError("missing DTO key " + key);
            }
            if (!entry.getLicense().equals(item.get("license"))) throw new AssertionError("license mismatch");
        }

        Optional<CatalogEntry> entry = catalog.findIdOrAsset("minhe-layered-flower");
        check("Agent lookup resolves by id or asset key", entry.isPresent() && "minhe-layered-flower".equals(entry.get().getAsset()));
        check("Agent source lookup returns real registry rows",
            !catalog.sourcesFor(entry.get()).isEmpty() && "H05".equals(catalog.sourcesFor(entry.get()).get(0).getId()));

        CatalogSnapshot snapshot = new CuratedCatalogRepository(
            Files.newInputStream(web.resolve("assets/data/pattern-evidence.json")),
            Files.newInputStream(web.resolve("assets/data/media-manifest.json")),
            Files.newInputStream(web.resolve("assets/data/patterns.json")),
            Files.newInputStream(web.resolve("assets/data/source-plates.json"))).load();
        check("repository version is deterministic and content addressed",
            snapshot.version().equals(catalog.getVersion()) && snapshot.version().matches("[0-9a-f]{64}"));

        Map<?, ?> firstItem = (Map<?, ?>) items.get(0);
        String dnaBefore = assets.get(0).getDna().toString();
        ((JsonObject) firstItem.get("dna")).addProperty("mutatedByCaller", true);
        check("mutating a DTO DNA copy cannot change the shared catalog",
            assets.get(0).getDna().toString().equals(dnaBefore));

        String patternsText = Files.readString(web.resolve("assets/data/patterns.json"), StandardCharsets.UTF_8);
        String manifestText = Files.readString(web.resolve("assets/data/media-manifest.json"), StandardCharsets.UTF_8);
        String evidenceText = Files.readString(web.resolve("assets/data/pattern-evidence.json"), StandardCharsets.UTF_8);
        String platesText = Files.readString(web.resolve("assets/data/source-plates.json"), StandardCharsets.UTF_8);
        JsonArray modifiedPatterns = JsonParser.parseString(patternsText).getAsJsonArray();
        modifiedPatterns.get(0).getAsJsonObject().addProperty("description",
            modifiedPatterns.get(0).getAsJsonObject().get("description").getAsString() + "（版本测试）");
        CatalogService modified = new CatalogService(
            new ByteArrayInputStream(evidenceText.getBytes(StandardCharsets.UTF_8)),
            new ByteArrayInputStream(manifestText.getBytes(StandardCharsets.UTF_8)),
            new ByteArrayInputStream(modifiedPatterns.toString().getBytes(StandardCharsets.UTF_8)),
            new ByteArrayInputStream(platesText.getBytes(StandardCharsets.UTF_8)));
        check("a metadata change produces a different catalog version",
            !modified.getVersion().equals(catalog.getVersion())
                && !modified.getAssets().get(0).getDescription().equals(assets.get(0).getDescription()));
        System.out.println("catalog contract test passed.");
    }

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        System.out.println("PASS " + name);
    }
}
