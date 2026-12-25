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
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * End-to-end evaluation of the exact runtime recognition path on the 100 held-out
 * augmentations used by the P0 experiment. Unlike RecognitionP0, this calls recognize()
 * so the local-index union, EXACT gating and single-EXACT rule are all exercised.
 * Same-source data (gallery images); not an independent phone-capture set.
 */
public final class RecognitionRuntimeEval {
    private record Asset(String id, File file) { }
    private record Row(String variant, String expected, boolean top1, boolean top3, boolean exact, boolean wrongExact, String detail) { }
    private static final String[] VARIANTS = {"scale-1.15+crop-0.78+dark", "rotate90+scale-0.8"};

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
        PatternRecognitionService.warm(entries, loader);
        List<Asset> assets = loadGallery(web);
        List<Row> rows = new ArrayList<>();
        List<Double> timings = new ArrayList<>();
        for (Asset asset : assets) {
            BufferedImage base = ImageIO.read(asset.file());
            if (base == null) continue;
            for (int v = 0; v < VARIANTS.length; v++) {
                BufferedImage query = augment(base, v);
                long t0 = System.nanoTime();
                List<PatternRecognitionService.Result> results = PatternRecognitionService.recognize(entries, query, loader);
                timings.add((System.nanoTime() - t0) / 1_000_000.0);
                boolean top1 = !results.isEmpty() && results.get(0).entry().getId().equals(asset.id());
                boolean top3 = results.stream().limit(3).anyMatch(r -> r.entry().getId().equals(asset.id()));
                boolean exact = results.stream().limit(3).anyMatch(r -> r.entry().getId().equals(asset.id()) && "EXACT".equals(r.relation()));
                boolean wrongExact = results.stream().limit(3).anyMatch(r -> !r.entry().getId().equals(asset.id()) && "EXACT".equals(r.relation()));
                rows.add(new Row(VARIANTS[v], asset.id(), top1, top3, exact, wrongExact, detail(results)));
            }
        }
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("note", "End-to-end runtime path on same held-out augmentations as RecognitionP0; same-source, not independent captures.");
        report.put("augmentations", List.of(VARIANTS));
        report.put("summary", summary(rows));
        report.put("byVariant", byVariant(rows));
        report.put("latencyMs", latency(timings));
        report.put("rows", rows);
        Path out = root.resolve(".runtime/recognition-runtime-full.json");
        Files.createDirectories(out.getParent());
        Files.writeString(out, new GsonBuilder().setPrettyPrinting().create().toJson(report) + "\n", StandardCharsets.UTF_8);
        System.out.println("summary " + summary(rows));
        System.out.println("byVariant " + byVariant(rows));
        System.out.println("latency " + latency(timings));
        System.out.println("wrote " + out);
        if (java.util.Arrays.asList(args).contains("--assert")) {
            Map<String, Object> totals = summary(rows);
            double top1 = ((Number) totals.get("top1")).doubleValue();
            double exact = ((Number) totals.get("exactHit")).doubleValue();
            int wrong = ((Number) totals.get("wrongExact")).intValue();
            boolean ok = rows.size() >= 100 && top1 >= 0.96 && exact >= 0.96 && wrong == 0;
            System.out.println("assert " + (ok ? "PASS" : "FAIL") + " top1=" + top1 + " exact=" + exact + " wrongExact=" + wrong);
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

    private static Map<String, Object> summary(List<Row> rows) {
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
        return out;
    }

    private static Map<String, Object> byVariant(List<Row> rows) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String variant : VARIANTS) {
            out.put(variant, summary(rows.stream().filter(r -> r.variant().equals(variant)).toList()));
        }
        return out;
    }

    private static Map<String, Object> latency(List<Double> values) {
        double[] sorted = values.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        Map<String, Object> out = new LinkedHashMap<>();
        if (sorted.length == 0) return out;
        out.put("n", sorted.length);
        out.put("mean", Math.round(Arrays.stream(sorted).average().orElse(0) * 10.0) / 10.0);
        out.put("p50", Math.round(sorted[sorted.length / 2] * 10.0) / 10.0);
        out.put("p95", Math.round(sorted[Math.min(sorted.length - 1, (int) Math.floor(sorted.length * 0.95))] * 10.0) / 10.0);
        return out;
    }

    private static String detail(List<PatternRecognitionService.Result> results) {
        StringBuilder out = new StringBuilder();
        for (var result : results.stream().limit(3).toList()) {
            if (out.length() > 0) out.append("; ");
            out.append(result.entry().getId()).append(':').append(result.relation()).append(':')
                .append(Math.round(result.score() * 1000.0) / 1000.0).append(':')
                .append("in=").append(result.evidence().get("inliers")).append(',')
                .append("local=").append(result.evidence().get("localSupport"));
        }
        return out.toString();
    }

    private static double ratio(int value, int total) {
        return total == 0 ? 0 : Math.round(value * 10000.0 / total) / 10000.0;
    }

    private static BufferedImage augment(BufferedImage source, int variant) {
        double angle = variant == 0 ? 0 : 90, crop = variant == 0 ? 0.78 : 0.90, scale = variant == 0 ? 1.15 : 0.80;
        double brightness = variant == 0 ? 0.92 : 1.0;
        int canvasW = 384, canvasH = 288;
        BufferedImage output = new BufferedImage(canvasW, canvasH, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = output.createGraphics();
        try {
            g.setColor(new Color(0xF7F5EF));
            g.fillRect(0, 0, canvasW, canvasH);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            double cw = source.getWidth() * crop, ch = source.getHeight() * crop;
            double cover = Math.max(canvasW / cw, canvasH / ch);
            AffineTransform saved = g.getTransform();
            g.translate(canvasW / 2.0, canvasH / 2.0);
            g.rotate(Math.toRadians(angle));
            g.scale(cover * scale, cover * scale);
            g.drawImage(source, (int) Math.round(-source.getWidth() / 2.0), (int) Math.round(-source.getHeight() / 2.0), null);
            g.setTransform(saved);
            if (brightness < 1) {
                g.setColor(new Color(20, 28, 36, (int) Math.round((1 - brightness) * 120)));
                g.fillRect(0, 0, canvasW, canvasH);
            }
        } finally {
            g.dispose();
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ImageIO.write(output, "jpg", bytes);
            BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(bytes.toByteArray()));
            return decoded == null ? output : decoded;
        } catch (Exception ignored) {
            return output;
        }
    }
}
