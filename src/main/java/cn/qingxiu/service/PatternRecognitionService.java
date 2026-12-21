package cn.qingxiu.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Two-stage lightweight pattern recognition:
 * 1) compact multi-descriptor recall (pHash + Lab color histogram + gradient-orientation histogram) produces Top-K candidates;
 * 2) only those candidates run ORB-lite local features + RANSAC similarity verification;
 * 3) a small learned linear fusion model (or a deterministic fallback) rejects weak evidence and labels EXACT/SIMILAR/UNKNOWN.
 *
 * Legacy 9x8 dHash matching stays available for clients that only send the 16-hex hash.
 * No image is written to disk; no external vision service or GPU is used.
 */
public final class PatternRecognitionService {
    public record Match(CatalogService.Entry entry, int distance) { }
    public record Result(CatalogService.Entry entry, String relation, double score, Map<String, Object> evidence) { }

    private static final int NORM_EDGE = 256;
    private static final int COARSE_EDGE = 32;
    private static final int TOP_K = 8;
    private static final double[] COARSE_WEIGHTS = {0.30, 0.40, 0.30};
    private static final double[] DEFAULT_MODEL_WEIGHTS = {
        0.85, 0.35, 0.35, 0.20, 2.15, 1.35, 0.95, 0.55, 0.25, 0.55
    };
    private static final double DEFAULT_MODEL_BIAS = -3.55;
    private static volatile List<Feature> features;
    private static volatile FusionModel model;
    private static volatile boolean modelLoaded;

    record Coarse(long phash, float[] colorHist, float[] orientHist) { }
    private record Feature(CatalogService.Entry entry, long dhash, Coarse[] variants, List<OrbLite.Keypoint> keypoints, int width, int height) { }
    private record Candidate(Feature feature, double recall, double phash, double color, double edge, double variantScore) { }
    record Prepared(BufferedImage rgb, float[] gray, int width, int height, Coarse coarse, List<OrbLite.Keypoint> keypoints) { }
    private record FusionModel(double[] weights, double bias, double exactThreshold, double similarThreshold, int minInliers, double minInlierRatio, double minCoverage) { }

    private PatternRecognitionService() { }

    /* ------------------------------------------------------------------ */
    /* Legacy API: 16-hex dHash only                                       */
    /* ------------------------------------------------------------------ */

    public static List<Match> match(List<CatalogService.Entry> assets, long hash, Function<String, InputStream> loader) {
        List<Feature> rows = features(assets, loader);
        return rows.stream()
            .map(row -> new Match(row.entry(), hashDistance(hash, row.dhash())))
            .filter(row -> row.distance() <= 14)
            .sorted(Comparator.comparingInt(Match::distance))
            .limit(3)
            .toList();
    }

    public static Map<String, Object> payload(CatalogService.Entry entry, int distance) {
        Map<String, Object> row = basePayload(entry);
        row.put("distance", distance);
        row.put("confidence", Math.max(0, 100 - distance * 100 / 64));
        row.put("relation", "LEGACY_HASH");
        return row;
    }

    /* ------------------------------------------------------------------ */
    /* New two-stage recognition                                           */
    /* ------------------------------------------------------------------ */

    /** Warm the coarse+ORB index and fusion model in the background at app startup. */
    public static void warm(List<CatalogService.Entry> assets, Function<String, InputStream> loader) {
        features(assets, loader);
        fusionModel(loader);
    }

    public static List<Result> recognize(List<CatalogService.Entry> assets, BufferedImage source, Function<String, InputStream> loader) {
        List<Feature> refs = features(assets, loader);
        if (refs.isEmpty()) return List.of();
        Prepared query = prepare(source);
        if (query == null) return List.of();
        List<Candidate> candidates = recall(refs, query.coarse());
        if (candidates.isEmpty()) return List.of();
        FusionModel fusion = fusionModel(loader);
        List<Result> results = new ArrayList<>();
        for (Candidate candidate : candidates) {
            OrbLite.Verification verification = OrbLite.verify(query.keypoints(), candidate.feature().keypoints());
            double[] vector = featureVector(candidate, verification);
            double score = probability(vector, fusion);
            String relation = relation(vector, verification, score, fusion);
            if ("UNKNOWN".equals(relation)) continue;
            Map<String, Object> evidence = new LinkedHashMap<>();
            evidence.put("recall", round(candidate.recall()));
            evidence.put("pHashSim", round(candidate.phash()));
            evidence.put("colorSim", round(candidate.color()));
            evidence.put("edgeSim", round(candidate.edge()));
            evidence.put("matches", verification.matches());
            evidence.put("inliers", verification.inliers());
            evidence.put("inlierRatio", round(verification.inlierRatio()));
            evidence.put("coverage", round(verification.coverage()));
            evidence.put("meanError", round(verification.meanError()));
            evidence.put("geomValid", verification.valid());
            evidence.put("modelScore", round(score));
            evidence.put("model", fusion == null ? "deterministic-fusion-v1" : "logistic-fusion-v1");
            results.add(new Result(candidate.feature().entry(), relation, score, evidence));
        }
        results.sort(Comparator
            .comparingInt((Result r) -> "EXACT".equals(r.relation()) ? 0 : 1)
            .thenComparing(Comparator.comparingDouble(Result::score).reversed()));
        return results.stream().limit(3).toList();
    }

    public static Map<String, Object> payload(Result result) {
        Map<String, Object> row = basePayload(result.entry());
        row.put("relation", result.relation());
        row.put("confidence", Math.max(0, Math.min(100, Math.round(result.score() * 100))));
        row.put("evidence", result.evidence());
        return row;
    }

    private static Map<String, Object> basePayload(CatalogService.Entry entry) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", entry.getId());
        row.put("name", entry.getName());
        row.put("category", entry.getCategory());
        row.put("project", entry.getProject());
        row.put("description", entry.getDescription());
        row.put("image", entry.getImage());
        row.put("region", entry.getRegion());
        row.put("sourceIds", entry.getSourceIds());
        row.put("sourceCount", entry.getSourceIds().size());
        row.put("dnaCategory", entry.getDnaCategory());
        row.put("elements", entry.getDnaElements());
        row.put("colors", entry.getDnaColors());
        row.put("composition", entry.getDnaComposition());
        row.put("meaning", entry.getDnaMeaning());
        row.put("dnaRegion", entry.getDnaRegion());
        return row;
    }

    /* ------------------------------------------------------------------ */
    /* Stage 1: fast multi-descriptor recall                               */
    /* ------------------------------------------------------------------ */

    private static List<Candidate> recall(List<Feature> refs, Coarse query) {
        List<Candidate> candidates = new ArrayList<>();
        for (Feature ref : refs) {
            double bestScore = -1, bestPhash = 0, bestColor = 0, bestEdge = 0;
            for (Coarse variant : ref.variants()) {
                double[] parts = recallParts(query, variant);
                double phash = parts[1], color = parts[2], edge = parts[3], score = parts[0];
                if (score > bestScore) { bestScore = score; bestPhash = phash; bestColor = color; bestEdge = edge; }
            }
            candidates.add(new Candidate(ref, bestScore, bestPhash, bestColor, bestEdge, bestScore));
        }
        candidates.sort(Comparator.comparingDouble(Candidate::recall).reversed());
        return candidates.size() > TOP_K ? new ArrayList<>(candidates.subList(0, TOP_K)) : candidates;
    }

    static Coarse[] coarseVariants(BufferedImage small) {
        // Original + 3 rotations + mirror; enough to cover upright, 90-degree and mirrored photos cheaply.
        Coarse[] variants = new Coarse[8];
        variants[0] = coarse(small);
        for (int i = 1; i < 8; i++) variants[i] = coarse(transformSmall(small, i));
        return variants;
    }

    private static BufferedImage transformSmall(BufferedImage image, int variant) {
        int w = image.getWidth(), h = image.getHeight();
        int rotation = variant % 4;
        boolean flip = variant >= 4;
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int sx = x, sy = y;
                if (flip) sx = w - 1 - sx;
                for (int r = 0; r < rotation; r++) { int tx = sy; sy = w - 1 - sx; sx = tx; }
                if (rotation % 2 == 1) { // 90/270 swap dimensions; map into a square only when w == h
                    // coarse thumbnails are square 32x32, so indices remain in range.
                }
                out.setRGB(x, y, image.getRGB(Math.min(w - 1, sx), Math.min(h - 1, sy)));
            }
        }
        return out;
    }

    private static Coarse coarse(BufferedImage small) {
        int w = small.getWidth(), h = small.getHeight();
        int[] gray = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int rgb = small.getRGB(x, y);
                gray[y * w + x] = Math.round(0.299f * ((rgb >> 16) & 255) + 0.587f * ((rgb >> 8) & 255) + 0.114f * (rgb & 255));
            }
        }
        long phash = phash(gray, w, h);
        float[] colorHist = colorHistogram(small);
        float[] orientHist = orientationHistogram(gray, w, h);
        return new Coarse(phash, colorHist, orientHist);
    }

    /** 8x8 low-frequency DCT hash on a 32x32 grayscale thumbnail (63 informative bits). */
    private static long phash(int[] gray, int w, int h) {
        int n = 32;
        double[] rowDct = new double[n * 8];
        for (int y = 0; y < n; y++) {
            for (int v = 0; v < 8; v++) {
                double sum = 0;
                for (int x = 0; x < n; x++) sum += (gray[Math.min(h - 1, y * h / n) * w + Math.min(w - 1, x * w / n)] - 128) * Math.cos(Math.PI * v * (2 * x + 1) / (2 * n));
                rowDct[y * 8 + v] = sum;
            }
        }
        double[] dct = new double[64];
        for (int v = 0; v < 8; v++) {
            for (int u = 0; u < 8; u++) {
                double sum = 0;
                for (int y = 0; y < n; y++) sum += rowDct[y * 8 + v] * Math.cos(Math.PI * u * (2 * y + 1) / (2 * n));
                dct[v * 8 + u] = sum;
            }
        }
        double[] sorted = dct.clone();
        Arrays.sort(sorted);
        double median = sorted[sorted.length / 2];
        long hash = 0;
        int bit = 0;
        for (int i = 1; i < 64; i++) {
            if (dct[i] > median) hash |= 1L << bit;
            bit++;
        }
        return hash;
    }

    /** 4x4x4 quantized CIELAB histogram; robust to small crops and lighting. */
    private static float[] colorHistogram(BufferedImage image) {
        int w = image.getWidth(), h = image.getHeight();
        float[] hist = new float[64];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int rgb = image.getRGB(x, y);
                double r = ((rgb >> 16) & 255) / 255.0, g = ((rgb >> 8) & 255) / 255.0, b = (rgb & 255) / 255.0;
                r = r <= 0.04045 ? r / 12.92 : Math.pow((r + 0.055) / 1.055, 2.4);
                g = g <= 0.04045 ? g / 12.92 : Math.pow((g + 0.055) / 1.055, 2.4);
                b = b <= 0.04045 ? b / 12.92 : Math.pow((b + 0.055) / 1.055, 2.4);
                double X = (r * 0.4124 + g * 0.3576 + b * 0.1805) / 0.95047;
                double Y = r * 0.2126 + g * 0.7152 + b * 0.0722;
                double Z = (r * 0.0193 + g * 0.1192 + b * 0.9505) / 1.08883;
                double fx = labF(X), fy = labF(Y), fz = labF(Z);
                double L = 116 * fy - 16, A = 500 * (fx - fy), B = 200 * (fy - fz);
                int li = Math.max(0, Math.min(3, (int) ((L / 100.0) * 4)));
                int ai = Math.max(0, Math.min(3, (int) (((A + 100) / 200.0) * 4)));
                int bi = Math.max(0, Math.min(3, (int) (((B + 100) / 200.0) * 4)));
                hist[(li * 4 + ai) * 4 + bi] += 1;
            }
        }
        float sum = w * h;
        if (sum > 0) for (int i = 0; i < 64; i++) hist[i] /= sum;
        return hist;
    }

    private static double labF(double t) { return t > 0.008856 ? Math.cbrt(t) : (7.787 * t + 16.0 / 116.0); }

    /** 12-bin gradient-orientation histogram modulo 180 degrees; scale/rotation tolerant by cyclic matching. */
    private static float[] orientationHistogram(int[] gray, int w, int h) {
        float[] hist = new float[12];
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                float gx = gray[y * w + x + 1] - gray[y * w + x - 1];
                float gy = gray[(y + 1) * w + x] - gray[(y - 1) * w + x];
                double mag = Math.hypot(gx, gy);
                if (mag < 12) continue;
                double angle = Math.atan2(gy, gx);
                if (angle < 0) angle += Math.PI;
                int bin = Math.min(11, (int) (angle / Math.PI * 12));
                hist[bin] += (float) mag;
            }
        }
        float sum = 0;
        for (float v : hist) sum += v;
        if (sum > 0) for (int i = 0; i < 12; i++) hist[i] /= sum;
        return hist;
    }

    private static double histogramIntersection(float[] a, float[] b) {
        double sum = 0;
        for (int i = 0; i < a.length; i++) sum += Math.min(a[i], b[i]);
        return Math.max(0, Math.min(1, sum));
    }

    private static double cyclicOrientationSimilarity(float[] a, float[] b) {
        if (a.length != b.length) return 0;
        double normA = 0, normB = 0;
        for (float value : a) normA += value * value;
        for (float value : b) normB += value * value;
        if (normA <= 0 || normB <= 0) return 0;
        double denominator = Math.sqrt(normA * normB);
        double best = 0;
        for (int shift = 0; shift < a.length; shift++) {
            double sum = 0;
            for (int i = 0; i < a.length; i++) sum += a[i] * b[(i + shift) % b.length];
            best = Math.max(best, sum / denominator);
        }
        return Math.max(0, Math.min(1, best));
    }

    /* ------------------------------------------------------------------ */
    /* Stage 2: ORB-lite verification & fused relation                     */
    /* ------------------------------------------------------------------ */

    private static double[] featureVector(Candidate candidate, OrbLite.Verification v) {
        return pairVector(candidate.recall(), candidate.phash(), candidate.color(), candidate.edge(), v);
    }

    static double[] pairVector(double recall, double phash, double color, double edge, OrbLite.Verification v) {
        return new double[]{
            recall,
            phash,
            color,
            edge,
            Math.min(1, v.inliers() / 15.0),
            v.inlierRatio(),
            Math.min(1, v.coverage() / 0.35),
            v.valid() ? Math.exp(-v.meanError() / 5.0) : 0,
            Math.min(1, v.matches() / 40.0),
            v.valid() && v.inliers() >= 6 && v.inlierRatio() >= 0.25 && v.coverage() >= 0.0625 ? 1 : 0
        };
    }

    /** Recall score and its pHash/color/edge components for one query/reference-variant pair; used by the offline trainer. */
    static double[] recallParts(Coarse query, Coarse variant) {
        double phash = 1.0 - Long.bitCount(query.phash() ^ variant.phash()) / 63.0;
        double color = histogramIntersection(query.colorHist(), variant.colorHist());
        double edge = cyclicOrientationSimilarity(query.orientHist(), variant.orientHist());
        double score = COARSE_WEIGHTS[0] * phash + COARSE_WEIGHTS[1] * color + COARSE_WEIGHTS[2] * edge;
        return new double[]{score, phash, color, edge};
    }

    /** Best coarse match of a query against a reference's 8 rotation/mirror variants: [recall, pHash, color, edge]. */
    static double[] bestRecall(Coarse query, Coarse[] variants) {
        double[] best = {0, 0, 0, 0};
        for (Coarse variant : variants) {
            double[] parts = recallParts(query, variant);
            if (parts[0] > best[0]) best = parts;
        }
        return best;
    }

    /** Pair feature vector for offline training/evaluation; shares the exact runtime ORB/RANSAC path. */
    static double[] trainingPairVector(Prepared query, Prepared reference, PreparedCoarse referenceCoarse, double[] recall) {
        return pairVector(recall[0], recall[1], recall[2], recall[3], OrbLite.verify(query.keypoints(), reference.keypoints()));
    }

    record PreparedCoarse(Coarse[] variants) { }

    static PreparedCoarse coarseFor(Prepared prepared) {
        return new PreparedCoarse(coarseVariants(resize(prepared.rgb(), COARSE_EDGE, COARSE_EDGE)));
    }

    private static double probability(double[] x, FusionModel model) {
        double[] w = model == null ? DEFAULT_MODEL_WEIGHTS : model.weights();
        double bias = model == null ? DEFAULT_MODEL_BIAS : model.bias();
        double z = bias;
        for (int i = 0; i < Math.min(x.length, w.length); i++) z += x[i] * w[i];
        return 1.0 / (1.0 + Math.exp(-z));
    }

    /** Deterministic fallback scoring used only by offline ablation experiments. */
    static double deterministicProbability(double[] x) {
        double z = DEFAULT_MODEL_BIAS;
        for (int i = 0; i < Math.min(x.length, DEFAULT_MODEL_WEIGHTS.length); i++) z += x[i] * DEFAULT_MODEL_WEIGHTS[i];
        return 1.0 / (1.0 + Math.exp(-z));
    }

    static String deterministicRelation(double[] x, OrbLite.Verification v) {
        if (!v.valid() || v.inliers() < 6 || v.inlierRatio() < 0.25 || v.coverage() < 0.0625) {
            return x[0] >= 0.74 ? "SIMILAR" : "UNKNOWN";
        }
        double score = deterministicProbability(x);
        if (score >= 0.86) return "EXACT";
        if (score >= 0.58 || x[0] >= 0.68) return "SIMILAR";
        return "UNKNOWN";
    }

    private static String relation(double[] x, OrbLite.Verification v, double score, FusionModel model) {
        double exactThreshold = model == null ? 0.86 : model.exactThreshold();
        double similarThreshold = model == null ? 0.58 : model.similarThreshold();
        int minInliers = model == null ? 6 : model.minInliers();
        double minRatio = model == null ? 0.25 : model.minInlierRatio();
        double minCoverage = model == null ? 0.0625 : model.minCoverage();
        if (!v.valid() || v.inliers() < minInliers || v.inlierRatio() < minRatio || v.coverage() < minCoverage) {
            return x[0] >= 0.74 ? "SIMILAR" : "UNKNOWN";
        }
        if (score >= exactThreshold) return "EXACT";
        if (score >= similarThreshold || x[0] >= 0.68) return "SIMILAR";
        return "UNKNOWN";
    }

    /* ------------------------------------------------------------------ */
    /* Index construction and image preparation                            */
    /* ------------------------------------------------------------------ */

    private static List<Feature> features(List<CatalogService.Entry> assets, Function<String, InputStream> loader) {
        List<Feature> cached = features;
        if (cached != null) return cached;
        synchronized (PatternRecognitionService.class) {
            if (features != null) return features;
            List<Feature> rows = new ArrayList<>();
            for (CatalogService.Entry entry : assets) {
                try (InputStream stream = loader.apply(entry.getImage())) {
                    if (stream == null) continue;
                    BufferedImage source = ImageIO.read(stream);
                    if (source == null) continue;
                    Prepared prep = prepare(source);
                    if (prep == null) continue;
                    BufferedImage small = resize(prep.rgb(), COARSE_EDGE, COARSE_EDGE);
                    rows.add(new Feature(entry, dHash(source), coarseVariants(small), prep.keypoints(), prep.width(), prep.height()));
                } catch (Exception ignored) {
                    // A missing thumbnail must not break recognition of the remaining catalog.
                }
            }
            features = List.copyOf(rows);
            return features;
        }
    }

    static Prepared prepare(BufferedImage source) {
        if (source == null || source.getWidth() < 8 || source.getHeight() < 8) return null;
        int w = source.getWidth(), h = source.getHeight();
        double scale = Math.min(1.0, NORM_EDGE / (double) Math.max(w, h));
        int nw = Math.max(8, (int) Math.round(w * scale)), nh = Math.max(8, (int) Math.round(h * scale));
        BufferedImage rgb = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = rgb.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            graphics.setColor(new Color(0xF7F5EF));
            graphics.fillRect(0, 0, nw, nh);
            graphics.drawImage(source, 0, 0, nw, nh, null);
        } finally {
            graphics.dispose();
        }
        float[] gray = new float[nw * nh];
        for (int y = 0; y < nh; y++) {
            for (int x = 0; x < nw; x++) {
                int pixel = rgb.getRGB(x, y);
                gray[y * nw + x] = 0.299f * ((pixel >> 16) & 255) + 0.587f * ((pixel >> 8) & 255) + 0.114f * (pixel & 255);
            }
        }
        BufferedImage small = resize(rgb, COARSE_EDGE, COARSE_EDGE);
        Coarse coarse = coarse(small);
        List<OrbLite.Keypoint> keypoints = OrbLite.extract(gray, nw, nh);
        return new Prepared(rgb, gray, nw, nh, coarse, keypoints);
    }

    private static BufferedImage resize(BufferedImage source, int width, int height) {
        BufferedImage out = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = out.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return out;
    }

    private static FusionModel fusionModel(Function<String, InputStream> loader) {
        if (modelLoaded) return model;
        synchronized (PatternRecognitionService.class) {
            if (modelLoaded) return model;
            try (InputStream stream = loader.apply("assets/data/recognition-model.json")) {
                if (stream != null) {
                    JsonObject root = JsonParser.parseString(new String(stream.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
                    JsonArray array = root.getAsJsonArray("weights");
                    double[] weights = new double[array.size()];
                    for (int i = 0; i < weights.length; i++) weights[i] = array.get(i).getAsDouble();
                    model = new FusionModel(
                        weights,
                        root.get("bias").getAsDouble(),
                        root.get("exactThreshold").getAsDouble(),
                        root.get("similarThreshold").getAsDouble(),
                        root.get("minInliers").getAsInt(),
                        root.get("minInlierRatio").getAsDouble(),
                        root.get("minCoverage").getAsDouble()
                    );
                }
            } catch (Exception ignored) {
                // Missing/invalid learned weights fall back to the deterministic fusion.
                model = null;
            }
            modelLoaded = true;
            return model;
        }
    }

    private static int hashDistance(long a, long b) { return Long.bitCount(a ^ b); }

    /** Legacy 9x8 grayscale difference hash used by older hash-only clients. */
    private static long dHash(BufferedImage source) {
        BufferedImage gray = new BufferedImage(9, 8, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D graphics = gray.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.setColor(new Color(0xF7F5EF));
            graphics.fillRect(0, 0, 9, 8);
            graphics.drawImage(source, 0, 0, 9, 8, null);
        } finally {
            graphics.dispose();
        }
        long value = 0;
        int bit = 0;
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                int current = gray.getRaster().getSample(x, y, 0);
                int next = gray.getRaster().getSample(x + 1, y, 0);
                if (current > next) value |= 1L << bit;
                bit++;
            }
        }
        return value;
    }

    private static double round(double value) { return Math.round(value * 1000.0) / 1000.0; }
}
