package cn.qingxiu.service;

import cn.qingxiu.domain.CatalogEntry;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Offline partial-view evaluation for pattern recognition.
 *
 * Queries are crops of the 50 gallery images and of the 30 unused H05 paper plates:
 * only part of the motif remains in frame. This is still a same-source experiment
 * (gallery redraws and paper plates), not an independent mobile-camera field set.
 * It exists to measure the local-feature retrieval/verification path, which full-frame
 * augmentations cannot exercise.
 *
 * Usage: java -cp "target/classes;.tools/lib/*" cn.qingxiu.service.RecognitionPartialEval before
 */
public final class RecognitionPartialEval {
    private record Asset(String id, File file) { }
    private record Row(String kind, String expected, String ids, boolean top1, boolean top3, boolean exact, boolean wrongExact, String detail) { }

    private static final String[] KINDS = {"center52", "center38", "tilted55", "small55"};

    public static void main(String[] args) throws Exception {
        Path root = Path.of("").toAbsolutePath();
        Path web = root.resolve("src/main/webapp");
        CatalogService catalog = new CatalogService(
            Files.newInputStream(web.resolve("assets/data/pattern-evidence.json")),
            Files.newInputStream(web.resolve("assets/data/media-manifest.json")),
            Files.newInputStream(web.resolve("assets/data/patterns.json")),
            Files.newInputStream(web.resolve("assets/data/source-plates.json")));
        List<CatalogEntry> entries = catalog.getAssets();
        var loader = (java.util.function.Function<String, InputStream>) path -> {
            try { return Files.newInputStream(web.resolve(path)); }
            catch (IOException error) { throw new RuntimeException(error); }
        };
        List<Asset> gallery = loadGallery(web);
        JsonObject manifest = JsonParser.parseString(Files.readString(web.resolve("assets/data/media-manifest.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        Set<String> usedPlates = new LinkedHashSet<>();
        for (var element : manifest.getAsJsonArray("assets")) {
            JsonObject row = element.getAsJsonObject();
            if (row.has("reference") && !row.get("reference").isJsonNull()) {
                usedPlates.add(Path.of(row.get("reference").getAsString()).getFileName().toString());
            }
        }

        List<Row> positives = new ArrayList<>();
        long totalMs = 0;
        int measured = 0;
        for (Asset asset : gallery) {
            BufferedImage base = ImageIO.read(asset.file());
            if (base == null) continue;
            for (int k = 0; k < KINDS.length; k++) {
                BufferedImage query = makeQuery(base, k);
                long t0 = System.nanoTime();
                List<PatternRecognitionService.Result> results = PatternRecognitionService.recognize(entries, query, loader);
                totalMs += System.nanoTime() - t0;
                measured++;
                positives.add(row(KINDS[k], Set.of(asset.id()), results, true));
            }
        }

        List<Row> negatives = new ArrayList<>();
        File[] files = web.resolve("assets/images/plates").toFile().listFiles();
        if (files != null) {
            java.util.Arrays.sort(files, Comparator.comparing(File::getName));
            for (File file : files) {
                if (!file.isFile() || usedPlates.contains(file.getName())) continue;
                BufferedImage base = ImageIO.read(file);
                if (base == null) continue;
                for (int k : new int[]{0, 2}) {
                    BufferedImage query = makeQuery(base, k);
                    List<PatternRecognitionService.Result> results = PatternRecognitionService.recognize(entries, query, loader);
                    negatives.add(row(KINDS[k], Set.of(), results, false));
                }
            }
        }

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("note", "Crops of gallery images and unused H05 paper plates; same-source evaluation, not independent phone captures.");
        report.put("kinds", List.of(KINDS));
        report.put("positives", summary(positives, measured == 0 ? 0 : totalMs / 1_000_000.0 / measured));
        report.put("positiveByKind", byKind(positives));
        report.put("negatives", negativeSummary(negatives));
        report.put("positiveRows", positives);
        report.put("negativeRows", negatives);
        String label = "current";
        for (String arg : args) {
            if (!arg.startsWith("--")) { label = arg.replaceAll("[^a-zA-Z0-9_-]", ""); break; }
        }
        Path out = root.resolve(".runtime/recognition-partial-" + label + ".json");
        Files.createDirectories(out.getParent());
        Files.writeString(out, new GsonBuilder().setPrettyPrinting().create().toJson(report) + "\n", StandardCharsets.UTF_8);
        System.out.println("positives " + summary(positives, measured == 0 ? 0 : totalMs / 1_000_000.0 / measured));
        System.out.println("byKind " + byKind(positives));
        System.out.println("negatives " + negativeSummary(negatives));
        System.out.println("wrote " + out);
        if (java.util.Arrays.asList(args).contains("--assert")) {
            Map<String, Object> positivesSummary = summary(positives, measured == 0 ? 0 : totalMs / 1_000_000.0 / measured);
            Map<String, Object> negativeTotals = negativeSummary(negatives);
            double top1 = ((Number) positivesSummary.get("top1")).doubleValue();
            double exact = ((Number) positivesSummary.get("exactHit")).doubleValue();
            int wrong = ((Number) positivesSummary.get("wrongExact")).intValue();
            int negativeExact = ((Number) negativeTotals.get("anyExact")).intValue();
            boolean ok = positives.size() >= 200 && top1 >= 0.93 && exact >= 0.87 && wrong == 0
                && negatives.size() >= 60 && negativeExact == 0;
            System.out.println("assert " + (ok ? "PASS" : "FAIL") + " top1=" + top1 + " exact=" + exact
                + " wrongExact=" + wrong + " negativeExact=" + negativeExact);
            if (!ok) System.exit(1);
        }
    }

    private static List<Asset> loadGallery(Path web) throws IOException {
        List<Asset> out = new ArrayList<>();
        JsonObject manifest = JsonParser.parseString(Files.readString(web.resolve("assets/data/media-manifest.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        for (var element : manifest.getAsJsonArray("assets")) {
            JsonObject row = element.getAsJsonObject();
            if (!row.has("editable") || !row.get("editable").getAsBoolean() || !row.has("displayAllowed") || !row.get("displayAllowed").getAsBoolean()) continue;
            if (!row.has("gallery") || row.get("gallery").getAsString().isBlank()) continue;
            File file = web.resolve(row.get("gallery").getAsString()).toFile();
            if (file.isFile()) out.add(new Asset(row.get("id").getAsString(), file));
        }
        out.sort(Comparator.comparing(Asset::id));
        return out;
    }

    private static BufferedImage makeQuery(BufferedImage source, int kind) {
        int w = source.getWidth(), h = source.getHeight();
        double fraction = kind == 1 ? 0.38 : kind == 0 ? 0.52 : kind == 2 ? 0.55 : 0.0;
        int cw = Math.max(8, (int) Math.round(w * fraction));
        int ch = Math.max(8, (int) Math.round(h * fraction));
        int x = (w - cw) / 2, y = (h - ch) / 2;
        // Users zoom so the visible motif part fills the frame; small55 instead tests a
        // complete motif occupying only part of the frame.
        int canvasW = 384, canvasH = 384;
        BufferedImage out = new BufferedImage(canvasW, canvasH, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setColor(new Color(0xF7F5EF));
            g.fillRect(0, 0, canvasW, canvasH);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            if (kind == 3) {
                double scale = Math.min((canvasW * 0.55) / w, (canvasH * 0.55) / h);
                int dw = Math.max(1, (int) Math.round(w * scale)), dh = Math.max(1, (int) Math.round(h * scale));
                g.drawImage(source, (canvasW - dw) / 2, (canvasH - dh) / 2, dw, dh, null);
            } else {
                BufferedImage crop = source.getSubimage(x, y, cw, ch);
                double scale = Math.max(canvasW / (double) cw, canvasH / (double) ch);
                int dw = Math.max(1, (int) Math.round(cw * scale)), dh = Math.max(1, (int) Math.round(ch * scale));
                AffineTransform saved = g.getTransform();
                g.translate(canvasW / 2.0, canvasH / 2.0);
                if (kind == 2) g.rotate(Math.toRadians(12));
                g.drawImage(crop, -dw / 2, -dh / 2, dw, dh, null);
                g.setTransform(saved);
            }
        } finally {
            g.dispose();
        }
        return out;
    }

    private static Row row(String kind, Set<String> expected, List<PatternRecognitionService.Result> results, boolean positive) {
        String top1 = results.isEmpty() ? "" : results.get(0).entry().getId();
        List<String> ids = results.stream().limit(3).map(r -> r.entry().getId()).toList();
        boolean top1Hit = expected.contains(top1);
        boolean top3Hit = ids.stream().anyMatch(expected::contains);
        boolean exact = results.stream().limit(3).anyMatch(r -> expected.contains(r.entry().getId()) && "EXACT".equals(r.relation()));
        boolean wrongExact = results.stream().limit(3).anyMatch(r -> !expected.contains(r.entry().getId()) && "EXACT".equals(r.relation()));
        StringBuilder detail = new StringBuilder();
        for (var result : results.stream().limit(3).toList()) {
            if (detail.length() > 0) detail.append("; ");
            detail.append(result.entry().getId()).append(':').append(result.relation()).append(':')
                .append(result.evidence().get("modelScore")).append(':')
                .append("local=").append(result.evidence().getOrDefault("localSupport", "-")).append(',')
                .append("in=").append(result.evidence().get("inliers")).append(',')
                .append("cov=").append(result.evidence().get("coverage")).append(',')
                .append("qc=").append(result.evidence().get("queryCoverage")).append(',')
                .append("dist=").append(result.evidence().get("meanDistance")).append(',')
                .append("err=").append(result.evidence().get("meanError")).append(',')
                .append("ratio=").append(result.evidence().get("inlierRatio"));
        }
        return new Row(kind, String.join("|", expected), String.join("|", ids), top1Hit, top3Hit, exact, wrongExact, detail.toString());
    }

    private static Map<String, Object> summary(List<Row> rows, double meanMs) {
        int n = rows.size(), top1 = 0, top3 = 0, exact = 0, wrongExact = 0;
        for (Row row : rows) {
            if (row.top1()) top1++;
            if (row.top3()) top3++;
            if (row.exact()) exact++;
            if (row.wrongExact()) wrongExact++;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("n", n);
        out.put("top1", ratio(top1, n));
        out.put("top3", ratio(top3, n));
        out.put("exactHit", ratio(exact, n));
        out.put("wrongExact", wrongExact);
        out.put("meanMs", Math.round(meanMs * 10.0) / 10.0);
        return out;
    }

    private static Map<String, Object> byKind(List<Row> rows) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String kind : KINDS) {
            List<Row> group = rows.stream().filter(r -> r.kind().equals(kind)).toList();
            out.put(kind, summary(group, 0));
        }
        return out;
    }

    private static Map<String, Object> negativeSummary(List<Row> rows) {
        int n = rows.size(), anyExact = 0, anySimilar = 0, allUnknown = 0;
        List<String> examples = new ArrayList<>();
        for (Row row : rows) {
            if (row.wrongExact()) { anyExact++; examples.add(row.kind() + " -> " + row.detail()); }
            boolean similar = row.detail().contains(":SIMILAR:");
            if (similar) anySimilar++;
            if (!similar && !row.wrongExact()) allUnknown++;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("n", n);
        out.put("anyExact", anyExact);
        out.put("anySimilar", anySimilar);
        out.put("allUnknown", allUnknown);
        out.put("exactExamples", examples.stream().limit(8).toList());
        return out;
    }

    private static double ratio(int value, int total) {
        return total == 0 ? 0 : Math.round(value * 10000.0 / total) / 10000.0;
    }
}
