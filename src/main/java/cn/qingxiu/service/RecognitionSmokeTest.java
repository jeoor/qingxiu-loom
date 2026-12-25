package cn.qingxiu.service;

import cn.qingxiu.domain.CatalogEntry;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Fast offline regression checks for the recognizer core (no JUnit/DB required).
 * Run: java -cp "target/classes;.tools/lib/*" cn.qingxiu.service.RecognitionSmokeTest
 *
 * Uses current gallery assets and one unused paper plate. Same-source data; this is
 * an invariant smoke test, not a substitute for RecognitionPartialEval's metrics.
 */
public final class RecognitionSmokeTest {
    private static final List<String> failures = new ArrayList<>();
    private static final String TARGET = "minhe-layered-flower";
    private static int checks;

    public static void main(String[] args) throws Exception {
        Path web = Path.of("").toAbsolutePath().resolve("src/main/webapp");
        CatalogService catalog = new CatalogService(
            Files.newInputStream(web.resolve("assets/data/pattern-evidence.json")),
            Files.newInputStream(web.resolve("assets/data/media-manifest.json")),
            Files.newInputStream(web.resolve("assets/data/patterns.json")),
            Files.newInputStream(web.resolve("assets/data/source-plates.json")));
        List<CatalogEntry> entries = catalog.getAssets();
        Map<String, File> gallery = loadGallery(web);
        var loader = (java.util.function.Function<String, InputStream>) path -> {
            try { return Files.newInputStream(web.resolve(path)); }
            catch (IOException error) { throw new RuntimeException(error); }
        };
        PatternRecognitionService.warm(entries, loader);
        BufferedImage source = ImageIO.read(gallery.get(TARGET));
        PatternRecognitionService.Prepared targetRef = PatternRecognitionService.prepare(source);

        List<PatternRecognitionService.Result> full = recognize(entries, source, loader);
        check("full-frame recognizes " + TARGET, top(full).equals(TARGET) && "EXACT".equals(relation(full)),
            detail(full));

        PatternRecognitionService.Result fast = PatternRecognitionService.fastRecognize(entries, source, loader);
        check("fixed-angle fast path recognizes " + TARGET,
            fast != null && TARGET.equals(fast.entry().getId()) && "EXACT".equals(fast.relation())
                && Boolean.TRUE.equals(fast.evidence().get("fastPath")),
            fast == null ? "null" : fast.entry().getId() + "/" + fast.relation());

        BufferedImage crop52 = query(source, 0.52, true, 0);
        List<PatternRecognitionService.Result> local = recognize(entries, crop52, loader);
        check("center52 partial crop returns EXACT", top(local).equals(TARGET) && "EXACT".equals(relation(local)),
            detail(local));
        check("fixed-angle fast path declines partial crop",
            PatternRecognitionService.fastRecognize(entries, crop52, loader) == null, "partial crop must fall back");
        if (!local.isEmpty()) {
            Map<String, Object> evidence = local.get(0).evidence();
            check("partial EXACT is marked local", "local".equals(evidence.get("matchMode")), String.valueOf(evidence.get("matchMode")));
            check("matchedQueryRegion is present and normalized", validRegion(evidence.get("matchedQueryRegion")),
                String.valueOf(evidence.get("matchedQueryRegion")));
        }

        BufferedImage crop38 = query(source, 0.38, true, 0);
        List<PatternRecognitionService.Result> tiny = recognize(entries, crop38, loader);
        check("center38 partial crop still puts the target first", top(tiny).equals(TARGET), detail(tiny));

        BufferedImage tilted = query(source, 0.55, true, 12);
        List<PatternRecognitionService.Result> rotated = recognize(entries, tilted, loader);
        check("tilted55 crop recognizes target", top(rotated).equals(TARGET), detail(rotated));

        BufferedImage small = query(source, 0, false, 0);
        List<PatternRecognitionService.Result> smallResult = recognize(entries, small, loader);
        check("small-in-frame target recognizes", top(smallResult).equals(TARGET) && "EXACT".equals(relation(smallResult)),
            detail(smallResult));

        PatternRecognitionService.Prepared queryPrepared = PatternRecognitionService.prepare(crop52);
        int trueSupport = PatternRecognitionService.localSupport(queryPrepared.keypoints(), targetRef.keypoints());
        check("local descriptor support reaches the candidate threshold", trueSupport >= 8, "support=" + trueSupport);

        BufferedImage blank = paper(384, 384);
        List<PatternRecognitionService.Result> empty = recognize(entries, blank, loader);
        check("blank paper never reports EXACT", empty.stream().noneMatch(r -> "EXACT".equals(r.relation())), detail(empty));

        BufferedImage negativePlate = ImageIO.read(web.resolve("assets/images/plates/ahp36-fig01.jpg").toFile());
        List<PatternRecognitionService.Result> negative = recognize(entries, query(negativePlate, 0.52, true, 0), loader);
        check("unused paper plate crop never reports EXACT", negative.stream().noneMatch(r -> "EXACT".equals(r.relation())), detail(negative));

        System.out.println("checks=" + checks + " failures=" + failures.size());
        for (String failure : failures) System.out.println("FAIL " + failure);
        if (!failures.isEmpty()) System.exit(1);
        System.out.println("recognition smoke test passed.");
    }

    private static Map<String, File> loadGallery(Path web) throws IOException {
        Map<String, File> out = new LinkedHashMap<>();
        JsonObject manifest = JsonParser.parseString(Files.readString(web.resolve("assets/data/media-manifest.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        for (var element : manifest.getAsJsonArray("assets")) {
            JsonObject row = element.getAsJsonObject();
            if (row.has("gallery") && !row.get("gallery").isJsonNull()) {
                File file = web.resolve(row.get("gallery").getAsString()).toFile();
                if (file.isFile()) out.put(row.get("id").getAsString(), file);
            }
        }
        return out;
    }

    private static List<PatternRecognitionService.Result> recognize(
        List<CatalogEntry> entries, BufferedImage image,
        java.util.function.Function<String, InputStream> loader) {
        return PatternRecognitionService.recognize(entries, image, loader);
    }

    private static BufferedImage query(BufferedImage source, double crop, boolean fill, double angle) {
        int w = source.getWidth(), h = source.getHeight();
        int cw = Math.max(8, (int) Math.round(w * (fill ? crop : 1)));
        int ch = Math.max(8, (int) Math.round(h * (fill ? crop : 1)));
        int sx = (w - cw) / 2, sy = (h - ch) / 2;
        int canvas = 384;
        BufferedImage out = paper(canvas, canvas);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            if (!fill) {
                double k = Math.min(canvas * 0.55 / w, canvas * 0.55 / h);
                int dw = Math.max(1, (int) Math.round(w * k)), dh = Math.max(1, (int) Math.round(h * k));
                g.drawImage(source, (canvas - dw) / 2, (canvas - dh) / 2, dw, dh, null);
            } else {
                double k = Math.max(canvas / (double) cw, canvas / (double) ch);
                int dw = Math.max(1, (int) Math.round(cw * k)), dh = Math.max(1, (int) Math.round(ch * k));
                AffineTransform saved = g.getTransform();
                g.translate(canvas / 2.0, canvas / 2.0);
                g.rotate(Math.toRadians(angle));
                g.drawImage(source, -dw / 2, -dh / 2, dw / 2, dh / 2, sx, sy, sx + cw, sy + ch, null);
                g.setTransform(saved);
            }
        } finally {
            g.dispose();
        }
        return out;
    }

    private static BufferedImage paper(int width, int height) {
        BufferedImage out = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setColor(new Color(0xF7F5EF));
            g.fillRect(0, 0, width, height);
        } finally {
            g.dispose();
        }
        return out;
    }

    private static boolean validRegion(Object value) {
        if (!(value instanceof Map<?, ?> region)) return false;
        for (String key : new String[]{"x", "y", "width", "height", "area"}) {
            if (!(region.get(key) instanceof Number)) return false;
        }
        double x = ((Number) region.get("x")).doubleValue();
        double y = ((Number) region.get("y")).doubleValue();
        double w = ((Number) region.get("width")).doubleValue();
        double h = ((Number) region.get("height")).doubleValue();
        return x >= 0 && y >= 0 && w > 0 && h > 0 && x + w <= 1.001 && y + h <= 1.001;
    }

    private static String top(List<PatternRecognitionService.Result> results) {
        return results.isEmpty() ? "" : results.get(0).entry().getId();
    }

    private static String relation(List<PatternRecognitionService.Result> results) {
        return results.isEmpty() ? "" : results.get(0).relation();
    }

    private static String detail(List<PatternRecognitionService.Result> results) {
        StringBuilder out = new StringBuilder();
        for (var result : results.stream().limit(3).toList()) {
            if (out.length() > 0) out.append("; ");
            out.append(result.entry().getId()).append(':').append(result.relation()).append(':')
                .append(result.evidence().get("inliers")).append('/')
                .append(result.evidence().get("localSupport"));
        }
        return out.toString();
    }

    private static void check(String name, boolean ok, String detail) {
        checks++;
        if (!ok) failures.add(name + " (" + detail + ")");
        System.out.println((ok ? "PASS " : "FAIL ") + name + (ok ? "" : " — " + detail));
    }
}
