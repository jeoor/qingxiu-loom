package cn.qingxiu.service;

import cn.qingxiu.domain.CatalogEntry;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.logging.Logger;

/**
 * Lightweight pattern recognition for whole and partial views:
 * 1) compact global descriptors (color + orientation primary, pHash kept as a feature) and
 *    a local ORB-lite descriptor scan over every catalog keypoint produce candidate unions,
 *    so the query does not need the whole motif in frame;
 * 2) only the union of their Top-K candidates runs ORB-lite matching + RANSAC similarity verification;
 * 3) a learned linear fusion model plus geometry/local-support gates rejects weak evidence,
 *    labels EXACT/SIMILAR/UNKNOWN, and allows at most one EXACT candidate per query.
 *
 * Legacy 9x8 dHash matching stays available for clients that only send the 16-hex hash.
 * No image is written to disk; no external vision service or GPU is used.
 */
public final class PatternRecognitionService {
    public record Match(CatalogEntry entry, int distance) { }
    public record Result(CatalogEntry entry, String relation, double score, Map<String, Object> evidence) { }
    public record CnnDecision(Result result, boolean rejected) { }
    public record Diagnostics(String engine, String model, String modelState, String cacheVersion,
                              int indexedAssets, int totalAssets, boolean warmed, boolean degraded,
                              List<String> failures, List<String> warnings) { }

    private static final Logger LOG = Logger.getLogger(PatternRecognitionService.class.getName());
    private static final int NORM_EDGE = 384;
    private static final int COARSE_EDGE = 32;
    private static final int TOP_K = 8;
    private static final int LOCAL_TOP_K = 8;
    private static final int LOCAL_MATCH_MAX = 70;
    private static final double LOCAL_RATIO = 0.86;
    private static final int LOCAL_MIN_SUPPORT = 3;
    private static final double[] COARSE_WEIGHTS = {0.30, 0.40, 0.30};
    private static final double FAST_SCORE_MIN = 0.88;
    private static final double FAST_MARGIN_MIN = 0.08;
    private static final double FAST_PHASH_MIN = 0.82;
    private static final double FAST_DHASH_MIN = 0.65;
    private static final double FAST_COLOR_MIN = 0.85;
    private static final double[] DEFAULT_MODEL_WEIGHTS = {
        0.85, 0.35, 0.35, 0.20, 2.15, 1.35, 0.95, 0.55, 0.25, 0.55
    };
    private static final double DEFAULT_MODEL_BIAS = -3.55;
    private record IndexState(List<Feature> features, String version, int total, List<String> failures) {
        static final IndexState EMPTY = new IndexState(null, "", 0, List.of());
    }

    private static volatile IndexState indexState = IndexState.EMPTY;
    private static volatile FusionModel model;
    private static volatile boolean modelLoaded;
    private static volatile String modelState = "not-loaded";
    private static volatile String modelIssue = "";

    record Coarse(long phash, float[] colorHist, float[] orientHist) { }
    private record Feature(CatalogEntry entry, long dhash, Coarse[] variants, List<OrbLite.Keypoint> keypoints, int width, int height) { }
    private record Candidate(Feature feature, double recall, double phash, double color, double edge, double retrieval,
                             int localSupport, double localDensity) { }
    record Prepared(BufferedImage rgb, float[] gray, int width, int height, Coarse coarse, List<OrbLite.Keypoint> keypoints) { }
    private record FusionModel(String version, double[] weights, double bias, double exactThreshold,
                               double similarThreshold, int minInliers, double minInlierRatio, double minCoverage) {
        String engineSuffix() {
            return "logistic-fusion-v1".equals(version) ? "fusion-v1" : version;
        }
    }

    private PatternRecognitionService() { }

    /* ------------------------------------------------------------------ */
    /* Legacy API: 16-hex dHash only                                       */
    /* ------------------------------------------------------------------ */

    public static List<Match> match(List<CatalogEntry> assets, long hash, Function<String, InputStream> loader) {
        List<Feature> rows = features(assets, loader);
        return rows.stream()
            .map(row -> new Match(row.entry(), hashDistance(hash, row.dhash())))
            .filter(row -> row.distance() <= 14)
            .sorted(Comparator.comparingInt(Match::distance))
            .limit(3)
            .toList();
    }

    public static Map<String, Object> payload(CatalogEntry entry, int distance) {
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
    public static void warm(List<CatalogEntry> assets, Function<String, InputStream> loader) {
        features(assets, loader);
        fusionModel(loader);
        Diagnostics diagnostics = diagnostics();
        if (diagnostics.degraded()) {
            LOG.warning("Recognition runtime is degraded: indexed=" + diagnostics.indexedAssets() + "/"
                + diagnostics.totalAssets() + " modelState=" + diagnostics.modelState()
                + " failures=" + diagnostics.failures() + " warnings=" + diagnostics.warnings());
        }
    }

    /** Snapshot of what the recognizer actually loaded; no image bytes or secrets are exposed. */
    public static Diagnostics diagnostics() {
        IndexState state = indexState;
        List<Feature> current = state.features();
        boolean warmed = current != null;
        int indexed = warmed ? current.size() : 0;
        FusionModel currentModel;
        String modelStateNow;
        String modelIssueNow;
        synchronized (PatternRecognitionService.class) {
            currentModel = model;
            modelStateNow = modelState;
            modelIssueNow = modelIssue;
        }
        String modelName = currentModel != null ? currentModel.version() : "deterministic-fusion-v1";
        String engine = engineFor(currentModel);
        List<String> warnings = new ArrayList<>();
        if (!modelLoaded || "not-loaded".equals(modelStateNow)) warnings.add("recognition-model-not-loaded");
        if ("missing-fallback".equals(modelStateNow)) warnings.add("recognition-model-missing: deterministic fallback");
        if ("invalid-fallback".equals(modelStateNow)) warnings.add("recognition-model-invalid(" + modelIssueNow + "): deterministic fallback");
        if (!warmed) warnings.add("index-not-warmed");
        boolean degraded = !warmed || !state.failures().isEmpty() || !modelLoaded
            || "not-loaded".equals(modelStateNow) || modelStateNow.endsWith("fallback");
        return new Diagnostics(engine, modelName, modelStateNow, state.version(), indexed, state.total(), warmed,
            degraded, List.copyOf(state.failures()), List.copyOf(warnings));
    }

    /** Engine label must describe the model that was actually loaded, not a hardcoded promise. */
    public static String engineLabel() {
        return engineFor(model);
    }

    private static String engineFor(FusionModel fusion) {
        return "local+global+orb-lite+" + (fusion == null ? "deterministic-fusion-v1" : fusion.engineSuffix());
    }

    public static Map<String, Object> diagnosticsPayload() {
        Diagnostics value = diagnostics();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("engine", value.engine());
        row.put("model", value.model());
        row.put("modelState", value.modelState());
        row.put("cacheVersion", value.cacheVersion());
        row.put("indexedAssets", value.indexedAssets());
        row.put("totalAssets", value.totalAssets());
        row.put("warmed", value.warmed());
        row.put("degraded", value.degraded());
        row.put("failures", value.failures());
        row.put("warnings", value.warnings());
        return row;
    }

    /** Drop the index so the next call rebuilds from the current catalog set. */
    public static void invalidateIndex() {
        synchronized (PatternRecognitionService.class) {
            indexState = IndexState.EMPTY;
        }
    }

    static void resetCachesForTests() {
        synchronized (PatternRecognitionService.class) {
            indexState = IndexState.EMPTY;
            model = null;
            modelLoaded = false;
            modelState = "not-loaded";
            modelIssue = "";
        }
    }

    public static List<Result> recognize(List<CatalogEntry> assets, BufferedImage source, Function<String, InputStream> loader) {
        List<Feature> refs = features(assets, loader);
        if (refs.isEmpty()) return List.of();
        Prepared query = prepare(source);
        if (query == null) return List.of();
        List<Candidate> candidates = recall(refs, query);
        if (candidates.isEmpty()) return List.of();
        FusionModel fusion = fusionModel(loader);
        List<Result> results = new ArrayList<>();
        for (Candidate candidate : candidates) {
            OrbLite.Verification verification = OrbLite.verify(query.keypoints(), candidate.feature().keypoints());
            double[] vector = featureVector(candidate, verification);
            double score = probability(vector, fusion);
            String relation = relation(vector, verification, score, fusion, candidate.localSupport());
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
            evidence.put("queryCoverage", round(verification.queryCoverage()));
            evidence.put("meanDistance", round(verification.meanDistance()));
            evidence.put("localSupport", candidate.localSupport());
            evidence.put("localDensity", round(candidate.localDensity()));
            evidence.put("geomValid", verification.valid());
            evidence.put("modelScore", round(score));
            evidence.put("matchMode", localExact(verification, candidate.localSupport()) ? "local" : "global");
            if (verification.queryRegion() != null) evidence.put("matchedQueryRegion", region(verification.queryRegion()));
            if (verification.referenceRegion() != null) evidence.put("matchedReferenceRegion", region(verification.referenceRegion()));
            evidence.put("model", fusion == null ? "deterministic-fusion-v1" : fusion.version());
            results.add(new Result(candidate.feature().entry(), relation, score, evidence));
        }
        // Only one candidate may claim EXACT. A dense periodic motif can produce a second
        // plausible six-inlier transform; demote the weaker one instead of showing two EXACTs.
        Result bestExact = results.stream().filter(r -> "EXACT".equals(r.relation()))
            .max(Comparator.comparingDouble(PatternRecognitionService::exactQuality)).orElse(null);
        if (bestExact != null) {
            for (int i = 0; i < results.size(); i++) {
                Result row = results.get(i);
                if (!"EXACT".equals(row.relation()) || row == bestExact) continue;
                Map<String, Object> evidence = new LinkedHashMap<>(row.evidence());
                evidence.put("demotedFromExact", true);
                results.set(i, new Result(row.entry(), "SIMILAR", row.score(), evidence));
            }
        }
        results.sort(Comparator
            .comparingInt((Result r) -> "EXACT".equals(r.relation()) ? 0 : 1)
            .thenComparing(Comparator.comparingDouble(Result::score).reversed()));
        return results.stream().limit(3).toList();
    }

    /**
     * Optional tiny-CNN candidate. It only returns a result when an enabled
     * model exists and its probability/margin thresholds are met. Missing or
     * invalid models deliberately return null so the ORB/RANSAC chain remains
     * the safe default. The relation is SIMILAR, not EXACT: a learned image
     * classifier has no geometric proof of the same physical motif.
     */
    public static CnnDecision cnnRecognize(List<CatalogEntry> assets, BufferedImage source,
                                           Function<String, InputStream> loader) {
        RecognitionCnn.Prediction prediction = RecognitionCnn.predict(assets, source, loader);
        if (prediction == null) return null;
        if (prediction.rejected() || prediction.entry() == null) return new CnnDecision(null, true);
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("fastPath", false);
        evidence.put("matchMode", "cnn");
        evidence.put("model", "tiny-cnn-v2");
        evidence.put("modelScore", round(prediction.probability()));
        evidence.put("cnnProb", round(prediction.probability()));
        evidence.put("cnnMargin", round(prediction.margin()));
        evidence.put("matches", 1);
        evidence.put("inliers", 0);
        evidence.put("inlierRatio", 0.0);
        evidence.put("coverage", 1.0);
        evidence.put("queryCoverage", 1.0);
        evidence.put("meanError", 0.0);
        evidence.put("meanDistance", 0.0);
        evidence.put("localSupport", 0);
        evidence.put("geomValid", false);
        return new CnnDecision(
            new Result(prediction.entry(), "SIMILAR", prediction.probability(), evidence), false);
    }

    /**
     * Fixed-angle icon fast path: 63-bit pHash + 64-bit dHash + 4x4x4 Lab color grid
     * + 12-bin edge histogram, over the original (non-rotated) reference variant only.
     * Returns null when the match is not overwhelmingly clear, so callers fall back to
     * the full photo/local ORB chain. This path never allocates ORB keypoints or runs RANSAC.
     */
    public static Result fastRecognize(List<CatalogEntry> assets, BufferedImage source,
                                       Function<String, InputStream> loader) {
        List<Feature> refs = features(assets, loader);
        if (refs.isEmpty() || source == null) return null;
        long queryDHash = dHash(source);
        Coarse query = coarse(resize(source, COARSE_EDGE, COARSE_EDGE));
        Feature best = null;
        double bestScore = -1, secondScore = -1;
        double bestPhash = 0, bestDhash = 0, bestColor = 0, bestEdge = 0;
        for (Feature ref : refs) {
            Coarse refCoarse = ref.variants()[0];
            double phash = 1.0 - Long.bitCount(query.phash() ^ refCoarse.phash()) / 63.0;
            double dhash = 1.0 - Long.bitCount(queryDHash ^ ref.dhash()) / 64.0;
            double color = histogramIntersection(query.colorHist(), refCoarse.colorHist());
            double edge = cyclicOrientationSimilarity(query.orientHist(), refCoarse.orientHist());
            double score = 0.35 * phash + 0.25 * dhash + 0.25 * color + 0.15 * edge;
            if (score > bestScore) {
                secondScore = bestScore;
                bestScore = score; best = ref;
                bestPhash = phash; bestDhash = dhash; bestColor = color; bestEdge = edge;
            } else if (score > secondScore) {
                secondScore = score;
            }
        }
        if (best == null || bestScore < FAST_SCORE_MIN || bestScore - secondScore < FAST_MARGIN_MIN
            || bestPhash < FAST_PHASH_MIN || bestDhash < FAST_DHASH_MIN || bestColor < FAST_COLOR_MIN) {
            return null;
        }
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("fastPath", true);
        evidence.put("fastScore", round(bestScore));
        evidence.put("recall", round(bestScore));
        evidence.put("pHashSim", round(bestPhash));
        evidence.put("dHashSim", round(bestDhash));
        evidence.put("colorSim", round(bestColor));
        evidence.put("edgeSim", round(bestEdge));
        evidence.put("matches", 1);
        evidence.put("inliers", 1);
        evidence.put("inlierRatio", 1.0);
        evidence.put("coverage", 1.0);
        evidence.put("queryCoverage", 1.0);
        evidence.put("meanError", 0.0);
        evidence.put("meanDistance", 0.0);
        evidence.put("localSupport", 0);
        evidence.put("geomValid", true);
        evidence.put("modelScore", round(bestScore));
        evidence.put("matchMode", "icon");
        evidence.put("model", "fast-icon-v1");
        return new Result(best.entry(), "EXACT", bestScore, evidence);
    }

    private static double exactQuality(Result result) {
        Map<String, Object> evidence = result.evidence();
        int inliers = evidence.get("inliers") instanceof Number n ? n.intValue() : 0;
        int support = evidence.get("localSupport") instanceof Number n ? n.intValue() : 0;
        return inliers + 0.15 * support + 4.0 * result.score();
    }

    public static Map<String, Object> payload(Result result) {
        Map<String, Object> row = basePayload(result.entry());
        row.put("relation", result.relation());
        row.put("confidence", Math.max(0, Math.min(100, Math.round(result.score() * 100))));
        row.put("evidence", result.evidence());
        return row;
    }

    private static Map<String, Object> basePayload(CatalogEntry entry) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", entry.getId());
        row.put("name", entry.getName());
        row.put("category", entry.getCategory());
        row.put("project", entry.getProject());
        row.put("description", entry.getDescription());
        row.put("image", entry.getImage());
        row.put("displayImage", entry.getDisplayImage());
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

    private static List<Candidate> recall(List<Feature> refs, Prepared query) {
        Coarse coarse = query.coarse();
        List<Candidate> all = new ArrayList<>();
        for (Feature ref : refs) {
            double bestScore = -1, bestPhash = 0, bestColor = 0, bestEdge = 0, bestRetrieval = -1;
            for (Coarse variant : ref.variants()) {
                double[] parts = recallParts(coarse, variant);
                if (parts[0] > bestScore) {
                    bestScore = parts[0]; bestPhash = parts[1]; bestColor = parts[2]; bestEdge = parts[3];
                }
                // pHash is brittle when the frame contains only part of a motif; rank candidates
                // by color + orientation instead, while keeping the old recall feature for the
                // trained fusion model and the global contribution.
                // Photo/screen colour cast is expected; orientation is the more stable global cue.
                bestRetrieval = Math.max(bestRetrieval, 0.30 * parts[2] + 0.40 * parts[3]);
            }
            int support = localSupport(query.keypoints(), ref.keypoints());
            double density = support / (double) Math.max(3, ref.keypoints().size());
            all.add(new Candidate(ref, bestScore, bestPhash, bestColor, bestEdge, bestRetrieval, support, density));
        }
        all.sort(Comparator.comparingDouble(Candidate::retrieval).reversed());
        LinkedHashMap<String, Candidate> selected = new LinkedHashMap<>();
        for (int i = 0; i < Math.min(TOP_K, all.size()); i++) {
            Candidate candidate = all.get(i);
            selected.put(candidate.feature().entry().getId(), candidate);
        }
        List<Candidate> local = new ArrayList<>(all);
        local.sort(Comparator.comparingDouble(Candidate::localDensity).reversed()
            .thenComparing(Comparator.comparingDouble(Candidate::retrieval).reversed()));
        int added = 0;
        for (Candidate candidate : local) {
            if (added >= LOCAL_TOP_K) break;
            if (candidate.localSupport() < LOCAL_MIN_SUPPORT) continue;
            if (selected.putIfAbsent(candidate.feature().entry().getId(), candidate) == null) added++;
        }
        return new ArrayList<>(selected.values());
    }

    /**
     * Count query descriptors that have a confident, ratio-tested match in one reference,
     * keeping at most one vote per reference keypoint. This is independent of global layout:
     * a crop or a small motif can retrieve its reference before RANSAC runs.
     */
    static int localSupport(List<OrbLite.Keypoint> query, List<OrbLite.Keypoint> reference) {
        if (query.size() < 3 || reference.size() < 3) return 0;
        boolean[] used = new boolean[reference.size()];
        int votes = 0;
        for (OrbLite.Keypoint point : query) {
            int best = Integer.MAX_VALUE, second = Integer.MAX_VALUE, bestIndex = -1;
            for (int j = 0; j < reference.size(); j++) {
                int distance = OrbLite.hamming(point.descriptor(), reference.get(j).descriptor());
                if (distance < best) {
                    second = best; best = distance; bestIndex = j;
                } else if (distance < second) {
                    second = distance;
                }
            }
            if (bestIndex < 0 || best > LOCAL_MATCH_MAX) continue;
            if (second != Integer.MAX_VALUE && best > second * LOCAL_RATIO) continue;
            if (!used[bestIndex]) {
                used[bestIndex] = true;
                votes++;
            }
        }
        return votes;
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

    private static String relation(double[] x, OrbLite.Verification v, double score, FusionModel model, int localSupport) {
        double exactThreshold = model == null ? 0.86 : model.exactThreshold();
        double similarThreshold = model == null ? 0.58 : model.similarThreshold();
        int minInliers = model == null ? 6 : model.minInliers();
        double minRatio = model == null ? 0.25 : model.minInlierRatio();
        double minCoverage = model == null ? 0.0625 : model.minCoverage();
        boolean gate = v.valid() && v.inliers() >= minInliers && v.inlierRatio() >= minRatio
            && (v.coverage() >= minCoverage || v.queryCoverage() >= minCoverage);
        if (!gate) {
            return x[0] >= 0.74 ? "SIMILAR" : "UNKNOWN";
        }
        // The old model saw whole motifs only; weak six-inlier coincidences on a crop could
        // clear the old gate. EXACT now needs a well-supported transform, enough local
        // descriptor support, and either learned-fusion confidence or a strong local match.
        boolean strong = strongGeometry(v);
        if (exactGeometry(v) && localSupport >= 8
            && (score >= exactThreshold || localSupport >= 12 || v.inliers() >= 8)) return "EXACT";
        if (score >= exactThreshold) return "SIMILAR";
        if (score >= similarThreshold || x[0] >= 0.68) return "SIMILAR";
        if (strong) return "SIMILAR";
        return "UNKNOWN";
    }

    private static boolean strongGeometry(OrbLite.Verification v) {
        return v.valid() && v.inliers() >= 6 && v.inlierRatio() >= 0.25
            && v.meanError() <= 4.5 && v.meanDistance() <= 55
            && (v.coverage() >= 0.125 || v.queryCoverage() >= 0.125);
    }

    /**
     * EXACT and "local" are the same predicate: every EXACT result has exactGeometry and
     * at least 8 local-support votes. Whether the card prints the partial-view note is a
     * separate coverage/area check in RecognitionCardRenderer, so an EXACT that slipped
     * through with only 6-7 inliers can no longer lose its partial hint.
     */
    static boolean localExact(OrbLite.Verification v, int support) {
        return support >= 8 && exactGeometry(v);
    }

    /** Two separate grid axes must be covered before EXACT, not a single tiny corner match. */
    private static boolean exactGeometry(OrbLite.Verification v) {
        return strongGeometry(v) && v.coverage() >= 0.1875 && v.queryCoverage() >= 0.1875;
    }

    /* ------------------------------------------------------------------ */
    /* Index construction and image preparation                            */
    /* ------------------------------------------------------------------ */

    private static List<Feature> features(List<CatalogEntry> assets, Function<String, InputStream> loader) {
        String version = catalogVersion(assets);
        IndexState cached = indexState;
        if (cached.features() != null && version.equals(cached.version())) return cached.features();
        synchronized (PatternRecognitionService.class) {
            IndexState current = indexState;
            if (current.features() != null && version.equals(current.version())) return current.features();
            List<Feature> rows = new ArrayList<>();
            List<String> failures = new ArrayList<>();
            for (CatalogEntry entry : assets) {
                try (InputStream stream = loader.apply(entry.getImage())) {
                    if (stream == null) {
                        failures.add(entry.getId() + ":missing-image");
                        continue;
                    }
                    BufferedImage source = ImageIO.read(stream);
                    if (source == null) {
                        failures.add(entry.getId() + ":decode-failed");
                        continue;
                    }
                    Prepared prep = prepare(source);
                    if (prep == null) {
                        failures.add(entry.getId() + ":prepare-failed");
                        continue;
                    }
                    BufferedImage small = resize(prep.rgb(), COARSE_EDGE, COARSE_EDGE);
                    rows.add(new Feature(entry, dHash(source), coarseVariants(small), prep.keypoints(), prep.width(), prep.height()));
                } catch (Exception error) {
                    // Do not swallow degradation: keep the rest of the index, but record and log
                    // exactly which asset failed and why so /api/health and recognition responses
                    // can distinguish a missing optional file from an actual decoder error.
                    failures.add(entry.getId() + ":" + error.getClass().getSimpleName());
                }
            }
            IndexState next = new IndexState(List.copyOf(rows), version, assets.size(), List.copyOf(failures));
            indexState = next;
            for (String failure : failures) LOG.warning("Recognition index skipped " + failure);
            return next.features();
        }
    }

    private static String catalogVersion(List<CatalogEntry> assets) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            StringBuilder text = new StringBuilder();
            for (CatalogEntry entry : assets) {
                text.append(entry.getId()).append('|').append(entry.getAsset()).append('|')
                    .append(entry.getName()).append('|').append(entry.getCategory()).append('|')
                    .append(entry.getProject()).append('|').append(entry.getDescription()).append('|')
                    .append(entry.getImage()).append('|').append(entry.getReferenceImage()).append('|')
                    .append(entry.getDisplayImage()).append('|').append(entry.getLicense()).append('|')
                    .append(entry.getRegion()).append('|').append(entry.getAttribution()).append('|')
                    .append(entry.getOriginFigure()).append('|').append(entry.getOriginPage()).append('|')
                    .append(entry.getRedrawNote()).append('|').append(entry.isEditable()).append('|')
                    .append(entry.getPixelWidth()).append('x').append(entry.getPixelHeight()).append('|')
                    .append(entry.getSourceIds()).append('|').append(entry.getSourceType()).append('|')
                    .append(entry.getSampleType()).append('|').append(entry.getDnaJson()).append('\n');
            }
            return HexFormat.of().formatHex(digest.digest(text.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (Exception error) {
            return "assets-" + assets.size();
        }
    }

    static Prepared prepare(BufferedImage source) {
        if (source == null || source.getWidth() < 8 || source.getHeight() < 8) return null;
        int w = source.getWidth(), h = source.getHeight();
        double scale = NORM_EDGE / (double) Math.max(w, h);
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
                if (stream == null) {
                    model = null;
                    modelState = "missing-fallback";
                    modelIssue = "file-not-found";
                } else {
                    JsonObject root = JsonParser.parseString(new String(stream.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
                    JsonElement versionElement = root.get("version");
                    if (versionElement == null || !versionElement.isJsonPrimitive()
                        || !versionElement.getAsString().matches("[A-Za-z0-9._-]{1,60}")) {
                        throw new IllegalArgumentException("model-version");
                    }
                    String version = versionElement.getAsString();
                    JsonArray featureArray = root.getAsJsonArray("features");
                    JsonArray array = root.getAsJsonArray("weights");
                    if (featureArray == null || array == null || featureArray.size() != 10
                        || array.size() != featureArray.size()) {
                        throw new IllegalArgumentException("model-feature-count");
                    }
                    double[] weights = new double[array.size()];
                    for (int i = 0; i < weights.length; i++) {
                        weights[i] = array.get(i).getAsDouble();
                        if (!Double.isFinite(weights[i])) throw new IllegalArgumentException("model-weight-nan");
                    }
                    double bias = root.get("bias").getAsDouble();
                    double exactThreshold = root.get("exactThreshold").getAsDouble();
                    double similarThreshold = root.get("similarThreshold").getAsDouble();
                    int minInliers = root.get("minInliers").getAsInt();
                    double minInlierRatio = root.get("minInlierRatio").getAsDouble();
                    double minCoverage = root.get("minCoverage").getAsDouble();
                    if (!Double.isFinite(bias) || !Double.isFinite(exactThreshold) || !Double.isFinite(similarThreshold)
                        || !(similarThreshold > 0 && similarThreshold < exactThreshold && exactThreshold <= 1)
                        || minInliers < 1 || minInliers > 64
                        || !(minInlierRatio > 0 && minInlierRatio <= 1)
                        || !(minCoverage > 0 && minCoverage <= 1)) {
                        throw new IllegalArgumentException("model-threshold");
                    }
                    model = new FusionModel(
                        version,
                        weights,
                        bias,
                        exactThreshold,
                        similarThreshold,
                        minInliers,
                        minInlierRatio,
                        minCoverage
                    );
                    modelState = "loaded";
                    modelIssue = "";
                }
            } catch (Exception error) {
                // Missing/invalid learned weights fall back to the deterministic fusion, but
                // the failure is recorded (invalid JSON/IO is different from an absent file).
                model = null;
                modelState = "invalid-fallback";
                modelIssue = error.getClass().getSimpleName();
            }
            if (!"loaded".equals(modelState)) {
                LOG.warning("Recognition fusion model fallback: state=" + modelState + " issue=" + modelIssue);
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

    private static Map<String, Object> region(OrbLite.Region region) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("x", round(region.x()));
        out.put("y", round(region.y()));
        out.put("width", round(region.width()));
        out.put("height", round(region.height()));
        out.put("area", round(region.area()));
        return out;
    }
}
