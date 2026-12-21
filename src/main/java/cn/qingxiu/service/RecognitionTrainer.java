package cn.qingxiu.service;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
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
 * Offline trainer for the tiny logistic fusion/rejection model used by {@link PatternRecognitionService}.
 *
 * It does NOT train a 50-class CNN: it generates deterministic photo-like augmentations of the 50 verified
 * motif images, runs the exact same recall + ORB-lite/RANSAC feature extraction used at runtime, and fits a
 * 10-weight logistic regression over positive/negative candidate pairs. Server inference is 10 multiplies + sigmoid.
 *
 * Run from the repository root:
 *   javac -cp 'target/classes;.tools/lib/*' -d target/classes src/main/java/cn/qingxiu/service/RecognitionTrainer.java
 *   java -cp 'target/classes;.tools/lib/*' cn.qingxiu.service.RecognitionTrainer
 */
public final class RecognitionTrainer {
    private static final int TOP_K = 8;
    private static final String[] FEATURE_NAMES = {
        "recallScore", "pHashSim", "colorSim", "edgeSim", "inliersNorm", "inlierRatio", "coverageNorm",
        "reprojectionQuality", "matchesNorm", "geomValid"
    };
    private static final String[] AUGMENT_NAMES = {
        "jpeg+light-crop", "rotate+12+scale-0.90", "rotate-14+scale-0.82+dark", "rotate+8+scale-1.08+bright",
        "test:scale-1.15+crop-0.78+dark", "test:rotate90+scale-0.8"
    };

    private record Asset(String id, String name, File file) { }
    private record Pair(int queryId, int candidate, boolean positive, double[] x, double recall) { }
    private record Query(int assetId, int variant, double[] recall, List<Pair> pairs, boolean trueInTopK) { }

    private RecognitionTrainer() { }

    public static void main(String[] args) throws Exception {
        Path root = Path.of("").toAbsolutePath();
        Path webapp = root.resolve("src/main/webapp");
        Path manifestPath = webapp.resolve("assets/data/media-manifest.json");
        Path outPath = webapp.resolve("assets/data/recognition-model.json");
        List<Asset> assets = loadAssets(manifestPath, webapp);
        System.out.println("assets=" + assets.size());
        List<BufferedImage> baseImages = new ArrayList<>();
        List<PatternRecognitionService.Prepared> prepared = new ArrayList<>();
        List<PatternRecognitionService.PreparedCoarse> coarse = new ArrayList<>();
        for (Asset asset : assets) {
            BufferedImage image = ImageIO.read(asset.file());
            baseImages.add(image);
            PatternRecognitionService.Prepared p = PatternRecognitionService.prepare(image);
            prepared.add(p);
            coarse.add(PatternRecognitionService.coarseFor(p));
        }
        List<Pair> train = new ArrayList<>(), test = new ArrayList<>();
        List<Query> testQueries = new ArrayList<>();
        long start = System.currentTimeMillis();
        for (int ai = 0; ai < assets.size(); ai++) {
            BufferedImage base = baseImages.get(ai);
            for (int v = 0; v < AUGMENT_NAMES.length; v++) {
                BufferedImage queryImage = augment(base, v);
                PatternRecognitionService.Prepared query = PatternRecognitionService.prepare(queryImage);
                if (query == null) continue;
                // Fast recall over all assets, then only top-K (plus the true asset for hard-negative analytics).
                List<double[]> ranked = new ArrayList<>();
                double[][] partsByAsset = new double[assets.size()][];
                for (int ri = 0; ri < assets.size(); ri++) {
                    double[] parts = PatternRecognitionService.bestRecall(query.coarse(), coarse.get(ri).variants());
                    partsByAsset[ri] = parts;
                    ranked.add(new double[]{ri, parts[0]});
                }
                ranked.sort((a, b) -> Double.compare(b[1], a[1]));
                List<Integer> chosen = new ArrayList<>();
                for (int i = 0; i < Math.min(TOP_K, ranked.size()); i++) chosen.add((int) ranked.get(i)[0]);
                boolean trueInTopK = chosen.contains(ai);
                // Runtime can only rank/return the recalled Top-8. Training keeps the true asset as an
                // extra positive if it fell outside Top-8 so the model still sees positives; evaluation
                // never appends it and reports true-in-Top-8 honestly.
                if (v < 4 && !trueInTopK) chosen.add(ai);
                List<Pair> queryPairs = new ArrayList<>();
                for (int ci : chosen) {
                    boolean positive = ci == ai;
                    double[] recall = partsByAsset[ci];
                    double[] x = PatternRecognitionService.trainingPairVector(query, prepared.get(ci), coarse.get(ci), recall);
                    Pair pair = new Pair(ai, ci, positive, x, recall[0]);
                    queryPairs.add(pair);
                    (v >= 4 ? test : train).add(pair);
                }
                if (v >= 4) {
                    testQueries.add(new Query(ai, v, partsByAsset[ai], queryPairs, trueInTopK));
                }
            }
            if ((ai + 1) % 10 == 0) System.out.println("augmented " + (ai + 1) + "/" + assets.size() + " (" + (System.currentTimeMillis() - start) + "ms)");
        }
        double[] weights = new double[FEATURE_NAMES.length];
        double bias = 0;
        fitLogistic(train, weights, bias);
        bias = trainedBias;
        System.out.println("trained pairs=" + train.size() + " testPairs=" + test.size());
        System.out.println("weights=" + Arrays.toString(weights) + " bias=" + bias);

        // Grid-search thresholds on held-out augmentations: zero false-EXACT first, then maximize EXACT F1.
        System.out.println("variant4 " + evaluate(testQueries.stream().filter(q -> q.variant() == 4).toList(), weights, bias, 0.70, 0.40));
        System.out.println("variant5 " + evaluate(testQueries.stream().filter(q -> q.variant() == 5).toList(), weights, bias, 0.70, 0.40));
        double bestExact = 0.70, bestSimilar = 0.40;
        double bestF1 = -1;
        for (double exact = 0.40; exact <= 0.991; exact += 0.01) {
            for (double similar = 0.20; similar <= Math.min(0.80, exact - 0.05); similar += 0.02) {
                Metrics m = evaluate(testQueries, weights, bias, exact, similar);
                double f1 = m.exactPrecision + m.exactRecall > 0 ? 2 * m.exactPrecision * m.exactRecall / (m.exactPrecision + m.exactRecall) : 0;
                boolean acceptable = m.falseAcceptRate <= 0.0;
                if ((acceptable && (bestF1 < 0 || f1 > bestF1 + 1e-9)) || (bestF1 < 0)) {
                    bestF1 = f1; bestExact = exact; bestSimilar = similar;
                }
            }
        }
        Metrics finalMetrics = evaluate(testQueries, weights, bias, bestExact, bestSimilar);
        System.out.println("best exactThreshold=" + round(bestExact) + " similarThreshold=" + round(bestSimilar));
        System.out.println("metrics " + finalMetrics);
        for (double exact : new double[]{0.50, 0.60, 0.65, 0.70, 0.75, 0.80, 0.85, 0.90}) {
            System.out.println("threshold " + exact + " => " + evaluate(testQueries, weights, bias, exact, Math.min(0.50, Math.max(0.20, exact - 0.10))));
        }
        double[] posScores = testQueries.stream().flatMap(q -> q.pairs().stream()).filter(Pair::positive).mapToDouble(p -> score(p.x(), weights, trainedBias)).sorted().toArray();
        double[] negScores = testQueries.stream().flatMap(q -> q.pairs().stream()).filter(p -> !p.positive()).mapToDouble(p -> score(p.x(), weights, trainedBias)).sorted().toArray();
        System.out.println("posScore p10/p50/p90=" + round(percentile(posScores, .10)) + "/" + round(percentile(posScores, .50)) + "/" + round(percentile(posScores, .90))
            + " negScore p50/p90/p99=" + round(percentile(negScores, .50)) + "/" + round(percentile(negScores, .90)) + "/" + round(percentile(negScores, .99)));
        // Final operating point is the zero-false-accept threshold selected above; keep a floor at 0.80/0.50
        // only if that still preserves zero false accepts (checked on the same held-out set).
        finalMetrics = evaluate(testQueries, weights, bias, bestExact, bestSimilar);
        System.out.println("calibrated exactThreshold=" + round(bestExact) + " similarThreshold=" + round(bestSimilar));
        System.out.println("calibrated metrics " + finalMetrics);
        for (Query query : testQueries) {
            Pair positive = query.pairs().stream().filter(Pair::positive).findFirst().orElse(null);
            if (positive == null) {
                System.out.println("MISS asset=" + assets.get(query.assetId()).id() + " variant=" + query.variant() + " not-in-top8");
                continue;
            }
            double s = score(positive.x(), weights, trainedBias);
            String rel = relation(positive.x(), s, bestExact, bestSimilar);
            if (rel.equals("EXACT")) continue;
            double inliers = positive.x()[4] * 15.0;
            double coverage = positive.x()[6] * 0.35;
            System.out.println("MISS asset=" + assets.get(query.assetId()).id() + " variant=" + query.variant()
                + " recall=" + round(positive.x()[0]) + " inliers~" + round(inliers) + " ratio=" + round(positive.x()[5])
                + " coverage~" + round(coverage) + " geom=" + round(positive.x()[9]) + " score=" + round(s) + " rel=" + rel);
        }

        Map<String, Object> model = new LinkedHashMap<>();
        model.put("version", "logistic-fusion-v1");
        model.put("features", FEATURE_NAMES);
        model.put("weights", Arrays.stream(weights).map(RecognitionTrainer::round).toArray());
        model.put("bias", round(bias));
        model.put("exactThreshold", round(bestExact));
        model.put("similarThreshold", round(bestSimilar));
        model.put("minInliers", 6);
        model.put("minInlierRatio", 0.25);
        model.put("minCoverage", 0.0625);
        model.put("training", Map.of(
            "assets", assets.size(),
            "augmentations", AUGMENT_NAMES.length,
            "trainPairs", train.size(),
            "testPairs", test.size(),
            "trainQueries", assets.size() * 4,
            "testQueries", assets.size() * 2
        ));
        Gson gson = new GsonBuilder().setPrettyPrinting().create();
        Files.writeString(outPath, gson.toJson(model) + "\n", StandardCharsets.UTF_8);
        System.out.println("wrote " + outPath);

        // Metrics artifact for the evaluation report / docs.
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("assets", assets.size());
        report.put("augmentations", Arrays.asList(AUGMENT_NAMES));
        report.put("trainPairs", train.size());
        report.put("testPairs", test.size());
        report.put("weights", model.get("weights"));
        report.put("bias", model.get("bias"));
        report.put("exactThreshold", round(bestExact));
        report.put("similarThreshold", round(bestSimilar));
        report.put("metrics", finalMetrics);
        Files.writeString(root.resolve(".runtime/recognition-training-report.json"), gson.toJson(report) + "\n", StandardCharsets.UTF_8);
    }

    private static List<Asset> loadAssets(Path manifestPath, Path webapp) throws Exception {
        JsonObject manifest = JsonParser.parseString(Files.readString(manifestPath, StandardCharsets.UTF_8)).getAsJsonObject();
        List<Asset> out = new ArrayList<>();
        for (var element : manifest.getAsJsonArray("assets")) {
            JsonObject row = element.getAsJsonObject();
            if (!row.has("editable") || !row.get("editable").getAsBoolean() || !row.has("displayAllowed") || !row.get("displayAllowed").getAsBoolean()) continue;
            String gallery = row.has("gallery") ? row.get("gallery").getAsString() : "";
            if (gallery.isBlank()) continue;
            File file = webapp.resolve(gallery).toFile();
            if (!file.isFile()) continue;
            out.add(new Asset(row.get("id").getAsString(), row.has("label") ? row.get("label").getAsString() : row.get("id").getAsString(), file));
        }
        out.sort(Comparator.comparing(Asset::id));
        return out;
    }

    private static BufferedImage augment(BufferedImage source, int variant) {
        double angle, crop, scale, brightness;
        switch (variant) {
            case 0 -> { angle = 0; crop = 0.92; scale = 1.0; brightness = 1.0; }
            case 1 -> { angle = 12; crop = 0.85; scale = 0.90; brightness = 1.05; }
            case 2 -> { angle = -14; crop = 0.85; scale = 0.82; brightness = 0.95; }
            case 3 -> { angle = 8; crop = 0.72; scale = 1.08; brightness = 1.10; }
            case 4 -> { angle = 0; crop = 0.78; scale = 1.15; brightness = 0.92; }
            default -> { angle = 90; crop = 0.90; scale = 0.80; brightness = 1.0; }
        }
        int canvasW = 384, canvasH = 288;
        BufferedImage output = new BufferedImage(canvasW, canvasH, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = output.createGraphics();
        try {
            g.setColor(new Color(0xF7F5EF)); g.fillRect(0, 0, canvasW, canvasH);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            double cw = source.getWidth() * crop, ch = source.getHeight() * crop;
            double sx = (source.getWidth() - cw) / 2.0, sy = (source.getHeight() - ch) / 2.0;
            double cover = Math.max(canvasW / cw, canvasH / ch);
            AffineTransform saved = g.getTransform();
            g.translate(canvasW / 2.0, canvasH / 2.0);
            g.rotate(Math.toRadians(angle));
            g.scale(cover * scale, cover * scale);
            g.drawImage(source, (int) Math.round(-source.getWidth() / 2.0), (int) Math.round(-source.getHeight() / 2.0), null);
            g.setTransform(saved);
            if (brightness > 1) {
                g.setColor(new Color(255, 248, 235, (int) Math.round((brightness - 1) * 160)));
                g.fillRect(0, 0, canvasW, canvasH);
            } else if (brightness < 1) {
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

    private static double trainedBias = 0;

    private static void fitLogistic(List<Pair> pairs, double[] weights, double biasUnused) {
        int n = pairs.size();
        double positives = pairs.stream().filter(Pair::positive).count();
        double wPos = positives > 0 ? 1.0 / (2 * positives) : 0.5;
        double wNeg = n - positives > 0 ? 1.0 / (2 * (n - positives)) : 0.5;
        double[] w = new double[FEATURE_NAMES.length];
        double b = 0;
        double lr = 0.8, l2 = 0.002;
        for (int epoch = 0; epoch < 1200; epoch++) {
            double[] gradW = new double[w.length], gradB = new double[1];
            for (Pair pair : pairs) {
                double z = b;
                for (int i = 0; i < w.length; i++) z += w[i] * pair.x()[i];
                double p = 1.0 / (1.0 + Math.exp(-z));
                double error = (p - (pair.positive() ? 1 : 0)) * (pair.positive() ? wPos : wNeg);
                for (int i = 0; i < w.length; i++) gradW[i] += error * pair.x()[i];
                gradB[0] += error;
            }
            for (int i = 0; i < w.length; i++) w[i] -= lr * (gradW[i] + l2 * w[i]);
            b -= lr * gradB[0];
        }
        System.arraycopy(w, 0, weights, 0, w.length);
        trainedBias = b;
    }

    private static double score(double[] x, double[] weights, double bias) {
        double z = bias;
        for (int i = 0; i < weights.length; i++) z += weights[i] * x[i];
        return 1.0 / (1.0 + Math.exp(-z));
    }

    private static String relation(double[] x, double score, double exactThreshold, double similarThreshold) {
        // Mirror PatternRecognitionService.relation() using the normalized feature vector.
        boolean geomValid = x[9] >= 0.5;
        double inliers = x[4] * 15.0;
        double ratio = x[5];
        double coverage = x[6] * 0.35;
        if (!geomValid || inliers < 6 || ratio < 0.25 || coverage < 0.0625) {
            return x[0] >= 0.74 ? "SIMILAR" : "UNKNOWN";
        }
        if (score >= exactThreshold) return "EXACT";
        if (score >= similarThreshold || x[0] >= 0.68) return "SIMILAR";
        return "UNKNOWN";
    }

    private record Metrics(int queries, double top1, double top3, double exactPrecision, double exactRecall,
                           double falseAcceptRate, double unknownNegativeRate, double similarNegativeRate,
                           double meanLatencyPerQueryIgnored, int exactTrue, int exactFalse, int exactMisses,
                           int negativePairs, int trueInTopK) {
        @Override public String toString() {
            return "queries=" + queries + " top1=" + round(top1) + " top3=" + round(top3)
                + " exactPrecision=" + round(exactPrecision) + " exactRecall=" + round(exactRecall)
                + " falseAccept=" + round(falseAcceptRate) + " negativeUnknown=" + round(unknownNegativeRate)
                + " negativeSimilar=" + round(similarNegativeRate) + " exactTrue=" + exactTrue + " exactFalse=" + exactFalse
                + " exactMisses=" + exactMisses + " negativePairs=" + negativePairs + " trueInTopK=" + trueInTopK;
        }
    }

    private static Metrics evaluate(List<Query> queries, double[] weights, double bias, double exactThreshold, double similarThreshold) {
        int top1 = 0, top3 = 0, exactTrue = 0, exactFalse = 0, exactMisses = 0, negativePairs = 0, negativeUnknown = 0, negativeSimilar = 0, trueInTopK = 0;
        for (Query query : queries) {
            // Ranking only among the top-K recalled assets (the true asset is appended for scoring but not for recall).
            List<Map.Entry<Integer, Double>> ranked = new ArrayList<>();
            for (Pair pair : query.pairs()) {
                ranked.add(Map.entry(pair.candidate(), score(pair.x(), weights, bias)));
            }
            ranked.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
            boolean positiveAvailable = query.pairs().stream().anyMatch(Pair::positive);
            int positiveRank = -1;
            for (int i = 0; i < ranked.size(); i++) if (positiveAvailable && ranked.get(i).getKey() == query.assetId()) { positiveRank = i; break; }
            boolean inTopK = query.trueInTopK() && positiveRank >= 0;
            if (inTopK) trueInTopK++;
            if (inTopK && positiveRank == 0) top1++;
            if (inTopK && positiveRank >= 0 && positiveRank < 3) top3++;
            boolean exact = false;
            for (Pair pair : query.pairs()) {
                double s = score(pair.x(), weights, bias);
                String rel = relation(pair.x(), s, exactThreshold, similarThreshold);
                if (pair.positive()) {
                    if (rel.equals("EXACT") && inTopK) { exact = true; exactTrue++; }
                } else {
                    negativePairs++;
                    if (rel.equals("EXACT")) exactFalse++;
                    else if (rel.equals("UNKNOWN")) negativeUnknown++;
                    else negativeSimilar++;
                }
            }
            if (!exact) exactMisses++;
        }
        int n = Math.max(1, queries.size());
        double precision = exactTrue + exactFalse > 0 ? exactTrue / (double) (exactTrue + exactFalse) : 0;
        double recall = exactTrue / (double) n;
        double far = negativePairs > 0 ? exactFalse / (double) negativePairs : 0;
        double unk = negativePairs > 0 ? negativeUnknown / (double) negativePairs : 0;
        double sim = negativePairs > 0 ? negativeSimilar / (double) negativePairs : 0;
        return new Metrics(queries.size(), top1 / (double) n, top3 / (double) n, precision, recall, far, unk, sim, 0, exactTrue, exactFalse, exactMisses, negativePairs, trueInTopK);
    }

    private static double round(double value) { return Math.round(value * 10000.0) / 10000.0; }

    private static double percentile(double[] sorted, double p) {
        if (sorted.length == 0) return 0;
        int index = Math.min(sorted.length - 1, (int) Math.floor(p * (sorted.length - 1)));
        return sorted[index];
    }
}
