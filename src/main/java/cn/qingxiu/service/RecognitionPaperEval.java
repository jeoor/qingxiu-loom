package cn.qingxiu.service;

import cn.qingxiu.domain.CatalogEntry;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Offline evaluation on real photographs from the published H05 research plates (AHP 36, Aila Pullinen 2015).
 * Unlike RecognitionP0's synthetic augmentations, these queries are original paper photographs:
 *  - region crops from the 16 real-sample assets (originEvidence.region on the reference plate);
 *  - 29 full reference plates covering all 50 catalog assets (plate-level retrieval);
 *  - 30 paper plates not used by any catalog asset as real-photo negatives.
 *
 * Caveat: these are real published photographs, but they are the same source plates from which the gallery
 * samples were extracted/redrawn, so this is not an independent capture/devices/days field dataset.
 */
public final class RecognitionPaperEval {
    private record Row(String name, String expected, String top1, String top3, boolean top1Hit, boolean top3Hit, boolean exactHit, boolean wrongExact, String details) { }
    private record AssetInfo(String id, String reference, int[] region) { }

    private static double r(double value) { return Math.round(value * 10000.0) / 10000.0; }

    public static void main(String[] args) throws Exception {
        Path root = Path.of("").toAbsolutePath();
        Path web = root.resolve("src/main/webapp");
        CatalogService catalog = new CatalogService(
            Files.newInputStream(web.resolve("assets/data/pattern-evidence.json")),
            Files.newInputStream(web.resolve("assets/data/media-manifest.json")),
            Files.newInputStream(web.resolve("assets/data/patterns.json")),
            Files.newInputStream(web.resolve("assets/data/source-plates.json")));
        List<CatalogEntry> assets = catalog.getAssets();
        Map<String, AssetInfo> info = new LinkedHashMap<>();
        JsonObject manifest = JsonParser.parseString(Files.readString(web.resolve("assets/data/media-manifest.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        for (var element : manifest.getAsJsonArray("assets")) {
            JsonObject a = element.getAsJsonObject();
            String id = a.get("id").getAsString();
            String reference = a.has("reference") && !a.get("reference").isJsonNull() ? a.get("reference").getAsString() : "";
            int[] region = null;
            JsonObject oe = a.has("originEvidence") && a.get("originEvidence").isJsonObject() ? a.getAsJsonObject("originEvidence") : null;
            if (oe != null && oe.has("region") && oe.get("region").isJsonArray()) {
                JsonArray arr = oe.getAsJsonArray("region");
                if (arr.size() == 4) region = new int[]{arr.get(0).getAsInt(), arr.get(1).getAsInt(), arr.get(2).getAsInt(), arr.get(3).getAsInt()};
            }
            info.put(id, new AssetInfo(id, reference, region));
        }
        Map<String, Set<String>> byPlate = new LinkedHashMap<>();
        for (AssetInfo a : info.values()) {
            if (a.reference().isBlank()) continue;
            byPlate.computeIfAbsent(Path.of(a.reference()).getFileName().toString(), k -> new LinkedHashSet<>()).add(a.id());
        }
        java.util.function.Function<String, InputStream> loader = path -> {
            try { return Files.newInputStream(web.resolve(path)); }
            catch (IOException error) { throw new RuntimeException(error); }
        };

        List<Row> crops = new ArrayList<>();
        for (CatalogEntry entry : assets) {
            AssetInfo a = info.get(entry.getId());
            if (a == null || a.region() == null || a.reference().isBlank()) continue;
            BufferedImage plate = ImageIO.read(web.resolve(a.reference()).toFile());
            if (plate == null) continue;
            int x = Math.max(0, a.region()[0]), y = Math.max(0, a.region()[1]);
            int w = Math.min(plate.getWidth() - x, a.region()[2]), h = Math.min(plate.getHeight() - y, a.region()[3]);
            if (w < 8 || h < 8) continue;
            BufferedImage crop = copy(plate.getSubimage(x, y, w, h));
            List<PatternRecognitionService.Result> res = PatternRecognitionService.recognize(assets, crop, loader);
            crops.add(row(a.reference() + "#region", Set.of(entry.getId()), res));
        }

        List<Row> plates = new ArrayList<>();
        for (Map.Entry<String, Set<String>> e : byPlate.entrySet()) {
            Path p = resolvePlate(web, e.getKey(), e.getValue());
            if (p == null) continue;
            BufferedImage image = ImageIO.read(p.toFile());
            if (image == null) continue;
            List<PatternRecognitionService.Result> res = PatternRecognitionService.recognize(assets, image, loader);
            plates.add(row(e.getKey(), e.getValue(), res));
        }

        List<Row> negatives = new ArrayList<>();
        Set<String> used = new LinkedHashSet<>(byPlate.keySet());
        for (String name : used) {
            if (info.values().stream().anyMatch(a -> !a.reference().isBlank() && a.reference().endsWith("/references/" + name))) {
                // reference under assets/images/references is not in plates; handle separately below
            }
        }
        File plateDir = web.resolve("assets/images/plates").toFile();
        File[] files = plateDir.listFiles();
        if (files != null) {
            java.util.Arrays.sort(files, java.util.Comparator.comparing(File::getName));
            for (File file : files) {
                if (!file.isFile() || used.contains(file.getName())) continue;
                BufferedImage image = ImageIO.read(file);
                if (image == null) continue;
                List<PatternRecognitionService.Result> res = PatternRecognitionService.recognize(assets, image, loader);
                negatives.add(row(file.getName(), Set.of(), res));
            }
        }
        String ref = "ahp36-figure32.jpg";
        if (!used.contains(ref)) {
            File f = web.resolve("assets/images/references/" + ref).toFile();
            if (f.isFile()) {
                BufferedImage image = ImageIO.read(f);
                if (image != null) {
                    List<PatternRecognitionService.Result> res = PatternRecognitionService.recognize(assets, image, loader);
                    plates.add(row(ref, byPlate.get(ref), res));
                }
            }
        }

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("note", "Real H05/AHP36 paper photographs; same source plates as gallery extraction (not an independent capture/devices field set).");
        report.put("crops", summary(crops, true));
        report.put("plates", summary(plates, true));
        report.put("negatives", negativeSummary(negatives));
        report.put("cropRows", crops);
        report.put("plateRows", plates);
        report.put("negativeRows", negatives);
        Path out = root.resolve(".runtime/recognition-paper-eval.json");
        Files.createDirectories(out.getParent());
        Files.writeString(out, new GsonBuilder().setPrettyPrinting().create().toJson(report) + "\n", StandardCharsets.UTF_8);
        System.out.println("crops " + summary(crops, true));
        System.out.println("plates " + summary(plates, true));
        System.out.println("negatives " + negativeSummary(negatives));
        System.out.println("wrote " + out);
    }

    private static Path resolvePlate(Path web, String name, Set<String> group) {
        for (String id : group) {
            Path p = web.resolve("assets/images/plates/" + name);
            if (Files.isRegularFile(p)) return p;
        }
        Path p = web.resolve("assets/images/plates/" + name);
        if (Files.isRegularFile(p)) return p;
        p = web.resolve("assets/images/references/" + name);
        return Files.isRegularFile(p) ? p : null;
    }

    private static BufferedImage copy(BufferedImage source) {
        BufferedImage out = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setColor(new java.awt.Color(0xF7F5EF));
            g.fillRect(0, 0, out.getWidth(), out.getHeight());
            g.drawImage(source, 0, 0, null);
        } finally { g.dispose(); }
        return out;
    }

    private static Row row(String name, Set<String> expected, List<PatternRecognitionService.Result> res) {
        String top1 = res.isEmpty() ? "" : res.get(0).entry().getId();
        List<String> ids = res.stream().limit(3).map(x -> x.entry().getId()).toList();
        boolean top1Hit = expected.contains(top1);
        boolean top3Hit = ids.stream().anyMatch(expected::contains);
        boolean exactHit = res.stream().limit(3).anyMatch(x -> expected.contains(x.entry().getId()) && "EXACT".equals(x.relation()));
        boolean wrongExact = res.stream().limit(3).anyMatch(x -> !expected.contains(x.entry().getId()) && "EXACT".equals(x.relation()));
        StringBuilder details = new StringBuilder();
        for (PatternRecognitionService.Result x : res.stream().limit(3).toList()) {
            if (details.length() > 0) details.append("; ");
            Object score = x.evidence().get("modelScore");
            details.append(x.entry().getId()).append(':').append(x.relation()).append(':').append(score);
        }
        return new Row(name, String.join("|", expected), top1, String.join("|", ids), top1Hit, top3Hit, exactHit, wrongExact, details.toString());
    }

    private static Map<String, Object> summary(List<Row> rows, boolean expected) {
        int n = rows.size(), top1 = 0, top3 = 0, exact = 0, wrongExact = 0;
        List<String> misses = new ArrayList<>();
        for (Row row : rows) {
            if (row.top1Hit()) top1++;
            if (row.top3Hit()) top3++;
            if (row.exactHit()) exact++;
            if (row.wrongExact()) { wrongExact++; misses.add(row.name() + " -> " + row.details()); }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("n", n);
        out.put("top1", n == 0 ? 0 : r(top1 / (double) n));
        out.put("top3", n == 0 ? 0 : r(top3 / (double) n));
        out.put("exactHit", n == 0 ? 0 : r(exact / (double) n));
        out.put("wrongExactQueries", wrongExact);
        out.put("wrongExamples", misses.stream().limit(8).toList());
        return out;
    }

    private static Map<String, Object> negativeSummary(List<Row> rows) {
        int n = rows.size(), exact = 0, similar = 0, unknown = 0;
        List<String> exactExamples = new ArrayList<>();
        for (Row row : rows) {
            String[] parts = row.details().split("; ");
            boolean exactRow = false, similarRow = false;
            for (String part : parts) {
                if (part.endsWith(":EXACT") || part.contains(":EXACT:")) { exactRow = true; }
                if (part.contains(":SIMILAR:")) similarRow = true;
            }
            if (exactRow) { exact++; exactExamples.add(row.name() + " -> " + row.details()); }
            else if (similarRow) similar++;
            else unknown++;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("n", n);
        out.put("anyExactQueries", exact);
        out.put("anySimilarQueries", similar);
        out.put("allUnknownQueries", unknown);
        out.put("exactExamples", exactExamples.stream().limit(8).toList());
        return out;
    }
}
