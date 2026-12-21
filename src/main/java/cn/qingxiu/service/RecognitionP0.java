package cn.qingxiu.service;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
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
 * Offline P0 selection experiment (2026-12-21). Compares geometry models, RANSAC scoring, and
 * ablations on the same held-out augmentations as RecognitionTrainer. This class is not used at runtime.
 */
public final class RecognitionP0 {
    private static final int TOP_K = 8;
    private static final double[] DEFAULT_RECALL = {0.30, 0.40, 0.30};
    private static final double INLIER_THRESHOLD = 5.5;
    private static final int ITERATIONS = 360;

    private record Asset(String id, File file) { }
    private record Config(String name, double[] recallWeights, String geometry, boolean msac, boolean mutualFallback, boolean multiScale, boolean logistic) { }
    private record Fusion(double[] weights, double bias, double exactThreshold, double similarThreshold, int minInliers, double minInlierRatio, double minCoverage) { }
    private record Query(int asset, int variant, BufferedImage image, PatternRecognitionService.Prepared prepared) { }
    private record Metrics(int queries, double top1, double top3, double exactPrecision, double exactRecall, double falseAccept, double negUnknown, double negSimilar, int exactTrue, int exactFalse, int exactMisses, int negativePairs, int trueInTop8) {
        @Override public String toString() {
            return "queries=" + queries + " top1=" + r(top1) + " top3=" + r(top3) + " exactPrecision=" + r(exactPrecision) + " exactRecall=" + r(exactRecall)
                + " falseAccept=" + r(falseAccept) + " negUnknown=" + r(negUnknown) + " negSimilar=" + r(negSimilar)
                + " exactTrue=" + exactTrue + " exactFalse=" + exactFalse + " exactMisses=" + exactMisses + " negPairs=" + negativePairs + " trueInTop8=" + trueInTop8;
        }
    }

    private static double r(double value) { return Math.round(value * 10000.0) / 10000.0; }

    public static void main(String[] args) throws Exception {
        Path root = Path.of("").toAbsolutePath();
        Path webapp = root.resolve("src/main/webapp");
        List<Asset> assets = loadAssets(webapp.resolve("assets/data/media-manifest.json"), webapp);
        Fusion fusion = loadFusion(webapp.resolve("assets/data/recognition-model.json"));
        List<PatternRecognitionService.Prepared> refs = new ArrayList<>();
        for (Asset asset : assets) refs.add(PatternRecognitionService.prepare(ImageIO.read(asset.file())));
        List<Query> queries = new ArrayList<>();
        for (int ai = 0; ai < assets.size(); ai++) {
            BufferedImage base = ImageIO.read(assets.get(ai).file());
            for (int v = 4; v <= 5; v++) {
                BufferedImage image = augment(base, v);
                queries.add(new Query(ai, v, image, PatternRecognitionService.prepare(image)));
            }
        }
        System.out.println("assets=" + assets.size() + " queries=" + queries.size() + " fusionModel=" + (fusion.weights().length > 0));

        Map<String, List<OrbLite.Correspondence>> matchCache = new LinkedHashMap<>();
        Map<String, List<OrbLite.Keypoint>> keyCache = new LinkedHashMap<>();
        List<Config> configs = List.of(
            new Config("baseline-similarity", DEFAULT_RECALL, "similarity", false, true, true, true),
            new Config("affine-3pt", DEFAULT_RECALL, "affine", false, true, true, true),
            new Config("homography-4pt", DEFAULT_RECALL, "homography", false, true, true, true),
            new Config("similarity-msac", DEFAULT_RECALL, "similarity", true, true, true, true),
            new Config("affine-msac", DEFAULT_RECALL, "affine", true, true, true, true),
            new Config("homography-msac", DEFAULT_RECALL, "homography", true, true, true, true),
            new Config("no-phash", new double[]{0, 0.40, 0.30}, "similarity", false, true, true, true),
            new Config("no-color", new double[]{0.30, 0, 0.30}, "similarity", false, true, true, true),
            new Config("no-edge", new double[]{0.30, 0.40, 0}, "similarity", false, true, true, true),
            new Config("single-scale", DEFAULT_RECALL, "similarity", false, true, false, true),
            new Config("no-mutual-fallback", DEFAULT_RECALL, "similarity", false, false, true, true),
            new Config("deterministic-fusion", DEFAULT_RECALL, "similarity", false, true, true, false)
        );
        Map<String, Object> report = new LinkedHashMap<>();
        List<Config> run = configs;
        if (args.length > 0) {
            List<String> selected = Arrays.asList(args);
            run = configs.stream().filter(c -> selected.contains(c.name())).toList();
        }
        for (Config config : run) {
            long t0 = System.currentTimeMillis();
            Metrics metrics = evaluate(config, assets, refs, queries, fusion, matchCache, keyCache);
            long ms = System.currentTimeMillis() - t0;
            System.out.println(config.name() + " | " + metrics + " | " + ms + "ms");
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("metrics", metrics);
            row.put("elapsedMs", ms);
            report.put(config.name(), row);
        }
        Path out = root.resolve(".runtime/recognition-p0.json");
        Files.createDirectories(out.getParent());
        Files.writeString(out, new GsonBuilder().setPrettyPrinting().create().toJson(report) + "\n", StandardCharsets.UTF_8);
        System.out.println("wrote " + out);
    }

    private static Metrics evaluate(Config config, List<Asset> assets, List<PatternRecognitionService.Prepared> refs, List<Query> queries,
                                    Fusion fusion, Map<String, List<OrbLite.Correspondence>> matchCache, Map<String, List<OrbLite.Keypoint>> keyCache) {
        int top1 = 0, top3 = 0, exactTrue = 0, exactFalse = 0, exactMisses = 0, negativePairs = 0, negativeUnknown = 0, negativeSimilar = 0, trueInTop8 = 0;
        for (int qi = 0; qi < queries.size(); qi++) {
            Query query = queries.get(qi);
            // Best recall components over the 8 coarse variants under this config's weights.
            double[] scores = new double[assets.size()];
            double[][] parts = new double[assets.size()][];
            for (int ri = 0; ri < refs.size(); ri++) {
                PatternRecognitionService.Coarse[] variants = PatternRecognitionService.coarseFor(refs.get(ri)).variants();
                double best = -1; double[] bestParts = null;
                for (PatternRecognitionService.Coarse variant : variants) {
                    double[] p = PatternRecognitionService.recallParts(query.prepared().coarse(), variant);
                    double s = config.recallWeights()[0] * p[1] + config.recallWeights()[1] * p[2] + config.recallWeights()[2] * p[3];
                    if (s > best) { best = s; bestParts = p; }
                }
                scores[ri] = best; parts[ri] = bestParts;
            }
            Integer[] order = new Integer[assets.size()];
            for (int i = 0; i < order.length; i++) order[i] = i;
            Arrays.sort(order, (a, b) -> Double.compare(scores[b], scores[a]));
            List<Integer> chosen = new ArrayList<>();
            for (int i = 0; i < Math.min(TOP_K, order.length); i++) chosen.add(order[i]);
            boolean trueIn = chosen.contains(query.asset());
            if (trueIn) trueInTop8++;
            List<CandidateEval> pairs = new ArrayList<>();
            for (int ci : chosen) {
                boolean positive = ci == query.asset();
                double[] kpParts = parts[ci];
                double recall = config.recallWeights()[0] * kpParts[1] + config.recallWeights()[1] * kpParts[2] + config.recallWeights()[2] * kpParts[3];
                OrbLite.Verification verification = verifyCached(query, qi, ci, refs.get(ci), config, matchCache, keyCache);
                double[] x = PatternRecognitionService.pairVector(recall, kpParts[1], kpParts[2], kpParts[3], verification);
                double score;
                String relation;
                if (config.logistic()) {
                    score = logistic(x, fusion);
                    relation = relation(x, verification, score, fusion.exactThreshold(), fusion.similarThreshold(), fusion.minInliers(), fusion.minInlierRatio(), fusion.minCoverage());
                } else {
                    score = PatternRecognitionService.deterministicProbability(x);
                    relation = PatternRecognitionService.deterministicRelation(x, verification);
                }
                pairs.add(new CandidateEval(ci, positive, score, relation, verification));
            }
            pairs.sort((a, b) -> Double.compare(b.score(), a.score()));
            int positiveRank = -1;
            for (int i = 0; i < pairs.size(); i++) if (pairs.get(i).positive()) { positiveRank = i; break; }
            boolean inTopK = positiveRank >= 0;
            if (inTopK && positiveRank == 0) top1++;
            if (inTopK && positiveRank < 3) top3++;
            boolean exact = false;
            for (CandidateEval pair : pairs) {
                if (pair.positive()) {
                    if (pair.relation().equals("EXACT") && inTopK) { exact = true; exactTrue++; }
                } else {
                    negativePairs++;
                    if (pair.relation().equals("EXACT")) exactFalse++;
                    else if (pair.relation().equals("UNKNOWN")) negativeUnknown++;
                    else negativeSimilar++;
                }
            }
            if (!exact) exactMisses++;
        }
        int n = Math.max(1, queries.size());
        double precision = exactTrue + exactFalse > 0 ? exactTrue / (double) (exactTrue + exactFalse) : 0;
        double recall = exactTrue / (double) n;
        return new Metrics(queries.size(), top1 / (double) n, top3 / (double) n, precision, recall,
            negativePairs > 0 ? exactFalse / (double) negativePairs : 0,
            negativePairs > 0 ? negativeUnknown / (double) negativePairs : 0,
            negativePairs > 0 ? negativeSimilar / (double) negativePairs : 0,
            exactTrue, exactFalse, exactMisses, negativePairs, trueInTop8);
    }

    private record CandidateEval(int candidate, boolean positive, double score, String relation, OrbLite.Verification verification) { }

    private static OrbLite.Verification verifyCached(Query query, int qi, int ci, PatternRecognitionService.Prepared ref,
                                                     Config config, Map<String, List<OrbLite.Correspondence>> matchCache, Map<String, List<OrbLite.Keypoint>> keyCache) {
        String kpKey = "kp:" + qi + ":" + ci + ":" + config.multiScale();
        String matchKey = "m:" + qi + ":" + ci + ":" + config.multiScale() + ":" + config.mutualFallback();
        List<OrbLite.Keypoint> qkp = query.prepared().keypoints();
        List<OrbLite.Keypoint> rkp = ref.keypoints();
        if (!config.multiScale()) {
            qkp = keyCache.computeIfAbsent("q:" + qi, k -> OrbLite.extract(query.prepared().gray(), query.prepared().width(), query.prepared().height(), new double[]{1.0}));
            rkp = keyCache.computeIfAbsent("r:" + ci, k -> OrbLite.extract(ref.gray(), ref.width(), ref.height(), new double[]{1.0}));
        }
        List<OrbLite.Correspondence> pairs = matchCache.get(matchKey);
        if (pairs == null) {
            pairs = OrbLite.match(qkp, rkp, config.mutualFallback());
            matchCache.put(matchKey, pairs);
        }
        return verifyWithPairs(qkp, rkp, pairs, config.geometry(), config.msac());
    }

    /** Geometry verifier for P0 (similarity/affine/homography, count vs MSAC scoring). */
    private static OrbLite.Verification verifyWithPairs(List<OrbLite.Keypoint> query, List<OrbLite.Keypoint> reference,
                                                        List<OrbLite.Correspondence> pairs, String geometry, boolean msac) {
        if (pairs.size() < 2) return OrbLite.Verification.empty();
        int sample = "homography".equals(geometry) ? 4 : "affine".equals(geometry) ? 3 : 2;
        if (pairs.size() < sample) return OrbLite.Verification.empty();
        double[] best = null;
        double bestScore = -1;
        long seed = 0x243F6A8885A308D3L;
        for (int it = 0; it < ITERATIONS; it++) {
            seed = next(seed);
            int[] idx = new int[sample];
            boolean distinct = true;
            for (int k = 0; k < sample; k++) {
                idx[k] = (int) ((seed >>> (1 + k * 11)) % pairs.size());
                for (int j = 0; j < k; j++) if (idx[k] == idx[j]) distinct = false;
            }
            if (!distinct) continue;
            double[] model = estimate(geometry, query, reference, pairs, idx);
            if (model == null) continue;
            double score = score(model, geometry, query, reference, pairs, msac);
            if (score > bestScore) { bestScore = score; best = model; }
        }
        if (best == null) return OrbLite.Verification.empty();
        best = refine(best, geometry, query, reference, pairs);
        int inliers = 0;
        double errorSum = 0;
        boolean[] covered = new boolean[16];
        int refWidth = 1, refHeight = 1;
        for (OrbLite.Keypoint k : reference) { refWidth = Math.max(refWidth, (int) k.x() + 1); refHeight = Math.max(refHeight, (int) k.y() + 1); }
        for (OrbLite.Correspondence pair : pairs) {
            OrbLite.Keypoint q = query.get(pair.q()), ref = reference.get(pair.r());
            double[] p = project(best, geometry, q.x(), q.y());
            if (p == null) continue;
            double error = Math.hypot(p[0] - ref.x(), p[1] - ref.y());
            if (error <= INLIER_THRESHOLD) {
                inliers++; errorSum += error;
                int cx = Math.min(3, Math.max(0, (int) (ref.x() * 4 / refWidth)));
                int cy = Math.min(3, Math.max(0, (int) (ref.y() * 4 / refHeight)));
                covered[cy * 4 + cx] = true;
            }
        }
        if (inliers < 2) return OrbLite.Verification.empty();
        int cells = 0; for (boolean value : covered) if (value) cells++;
        return new OrbLite.Verification(pairs.size(), inliers, inliers / (double) pairs.size(), cells / 16.0, errorSum / inliers, true);
    }

    private static double score(double[] model, String geometry, List<OrbLite.Keypoint> query, List<OrbLite.Keypoint> reference,
                                List<OrbLite.Correspondence> pairs, boolean msac) {
        double score = 0;
        for (OrbLite.Correspondence pair : pairs) {
            OrbLite.Keypoint q = query.get(pair.q()), ref = reference.get(pair.r());
            double[] p = project(model, geometry, q.x(), q.y());
            if (p == null) continue;
            double error = Math.hypot(p[0] - ref.x(), p[1] - ref.y());
            if (error <= INLIER_THRESHOLD) score += msac ? 1.0 - (error / INLIER_THRESHOLD) * (error / INLIER_THRESHOLD) : 1.0;
        }
        return score;
    }

    private static double[] estimate(String geometry, List<OrbLite.Keypoint> query, List<OrbLite.Keypoint> reference,
                                     List<OrbLite.Correspondence> pairs, int[] idx) {
        if ("similarity".equals(geometry)) {
            OrbLite.Correspondence a = pairs.get(idx[0]), b = pairs.get(idx[1]);
            OrbLite.Keypoint qa = query.get(a.q()), qb = query.get(b.q());
            OrbLite.Keypoint ra = reference.get(a.r()), rb = reference.get(b.r());
            double dqx = qb.x() - qa.x(), dqy = qb.y() - qa.y();
            double dq = Math.hypot(dqx, dqy);
            if (dq < 12) return null;
            double drx = rb.x() - ra.x(), dry = rb.y() - ra.y();
            double scale = Math.hypot(drx, dry) / dq;
            if (scale < 0.35 || scale > 3.0) return null;
            double c = (dqx * drx + dqy * dry) / (dq * dq);
            double sn = (dqx * dry - dqy * drx) / (dq * dq);
            double s = Math.hypot(c, sn);
            if (s < 0.35 || s > 3.0 || !Double.isFinite(s) || !Double.isFinite(c) || !Double.isFinite(sn)) return null;
            c /= s; sn /= s;
            double tx = ra.x() - (s * (c * qa.x() - sn * qa.y()));
            double ty = ra.y() - (s * (sn * qa.x() + c * qa.y()));
            return new double[]{s * c, -s * sn, tx, s * sn, s * c, ty};
        }
        if ("affine".equals(geometry)) {
            double[][] a = new double[6][6]; double[] b = new double[6];
            for (int k = 0; k < 3; k++) {
                OrbLite.Keypoint q = query.get(pairs.get(idx[k]).q()), ref = reference.get(pairs.get(idx[k]).r());
                double[] rowX = {q.x(), q.y(), 1, 0, 0, 0}, rowY = {0, 0, 0, q.x(), q.y(), 1};
                System.arraycopy(rowX, 0, a[2 * k], 0, 6); System.arraycopy(rowY, 0, a[2 * k + 1], 0, 6);
                b[2 * k] = ref.x(); b[2 * k + 1] = ref.y();
            }
            double[] m = solve(a, b);
            if (m == null) return null;
            double det = m[0] * m[4] - m[1] * m[3];
            if (!Double.isFinite(det) || Math.abs(det) < 0.03 || Math.abs(det) > 30) return null;
            return m;
        }
        // homography DLT, h33 = 1
        double[][] a = new double[8][8]; double[] b = new double[8];
        for (int k = 0; k < 4; k++) {
            OrbLite.Keypoint q = query.get(pairs.get(idx[k]).q()), ref = reference.get(pairs.get(idx[k]).r());
            a[2 * k] = new double[]{q.x(), q.y(), 1, 0, 0, 0, -ref.x() * q.x(), -ref.x() * q.y()};
            a[2 * k + 1] = new double[]{0, 0, 0, q.x(), q.y(), 1, -ref.y() * q.x(), -ref.y() * q.y()};
            b[2 * k] = ref.x(); b[2 * k + 1] = ref.y();
        }
        double[] h = solve(a, b);
        if (h == null) return null;
        double[] m = {h[0], h[1], h[2], h[3], h[4], h[5], h[6], h[7], 1};
        for (double v : m) if (!Double.isFinite(v)) return null;
        return m;
    }

    private static double[] refine(double[] initial, String geometry, List<OrbLite.Keypoint> query, List<OrbLite.Keypoint> reference, List<OrbLite.Correspondence> pairs) {
        if ("similarity".equals(geometry)) {
            double a = initial[0], b = initial[1], tx = initial[2], d = initial[3], e = initial[4], ty = initial[5];
            double s = Math.hypot(a, b);
            if (s < 1e-9) return initial;
            double c = a / s, sn = d / s;
            double[] refined = refineSimilarity(pairs, query, reference, new double[]{s, c, sn, tx, ty});
            return new double[]{refined[0] * refined[1], -refined[0] * refined[2], refined[3], refined[0] * refined[2], refined[0] * refined[1], refined[4]};
        }
        int n = "affine".equals(geometry) ? 6 : 8;
        double[] model = initial.clone();
        for (int round = 0; round < 2; round++) {
            double[][] ata = new double[n][n]; double[] atb = new double[n];
            int count = 0;
            for (OrbLite.Correspondence pair : pairs) {
                OrbLite.Keypoint q = query.get(pair.q()), ref = reference.get(pair.r());
                double[] p = project(model, geometry, q.x(), q.y());
                if (p == null || Math.hypot(p[0] - ref.x(), p[1] - ref.y()) > INLIER_THRESHOLD) continue;
                count++;
                if (n == 6) {
                    double[] rx = {q.x(), q.y(), 1, 0, 0, 0}, ry = {0, 0, 0, q.x(), q.y(), 1};
                    accumulate(ata, atb, rx, ref.x()); accumulate(ata, atb, ry, ref.y());
                } else {
                    double[] rx = {q.x(), q.y(), 1, 0, 0, 0, -ref.x() * q.x(), -ref.x() * q.y()};
                    double[] ry = {0, 0, 0, q.x(), q.y(), 1, -ref.y() * q.x(), -ref.y() * q.y()};
                    accumulate(ata, atb, rx, ref.x()); accumulate(ata, atb, ry, ref.y());
                }
            }
            if (count < (n == 6 ? 3 : 4)) break;
            double[] next = solve(ata, atb);
            if (next == null) break;
            if (n == 6) {
                double det = next[0] * next[4] - next[1] * next[3];
                if (!Double.isFinite(det) || Math.abs(det) < 0.03 || Math.abs(det) > 30) break;
                model = next;
            } else {
                double[] h = {next[0], next[1], next[2], next[3], next[4], next[5], next[6], next[7], 1};
                boolean finite = true; for (double v : h) if (!Double.isFinite(v)) finite = false;
                if (!finite) break;
                model = h;
            }
        }
        return model;
    }

    private static void accumulate(double[][] ata, double[] atb, double[] row, double target) {
        for (int i = 0; i < row.length; i++) {
            atb[i] += row[i] * target;
            for (int j = 0; j < row.length; j++) ata[i][j] += row[i] * row[j];
        }
    }

    private static double[] refineSimilarity(List<OrbLite.Correspondence> pairs, List<OrbLite.Keypoint> query, List<OrbLite.Keypoint> reference, double[] initial) {
        double s = initial[0], c = initial[1], sn = initial[2], tx = initial[3], ty = initial[4];
        for (int round = 0; round < 2; round++) {
            double qcx = 0, qcy = 0, rcx = 0, rcy = 0; int count = 0;
            for (OrbLite.Correspondence pair : pairs) {
                OrbLite.Keypoint q = query.get(pair.q()), r = reference.get(pair.r());
                double px = s * (c * q.x() - sn * q.y()) + tx, py = s * (sn * q.x() + c * q.y()) + ty;
                if (Math.hypot(px - r.x(), py - r.y()) > INLIER_THRESHOLD) continue;
                qcx += q.x(); qcy += q.y(); rcx += r.x(); rcy += r.y(); count++;
            }
            if (count < 2) break;
            qcx /= count; qcy /= count; rcx /= count; rcy /= count;
            double a = 0, b = 0, denom = 0;
            for (OrbLite.Correspondence pair : pairs) {
                OrbLite.Keypoint q = query.get(pair.q()), r = reference.get(pair.r());
                double px = s * (c * q.x() - sn * q.y()) + tx, py = s * (sn * q.x() + c * q.y()) + ty;
                if (Math.hypot(px - r.x(), py - r.y()) > INLIER_THRESHOLD) continue;
                double qx = q.x() - qcx, qy = q.y() - qcy, rx = r.x() - rcx, ry = r.y() - rcy;
                a += qx * rx + qy * ry; b += qx * ry - qy * rx; denom += qx * qx + qy * qy;
            }
            if (denom < 1e-6) break;
            double nc = a / denom, ns = b / denom;
            double scale = Math.hypot(nc, ns);
            if (scale < 0.35 || scale > 3.0) break;
            c = nc / scale; sn = ns / scale; s = scale;
            tx = rcx - s * (c * qcx - sn * qcy); ty = rcy - s * (sn * qcx + c * qcy);
        }
        return new double[]{s, c, sn, tx, ty};
    }

    private static double[] project(double[] model, String geometry, double x, double y) {
        if ("homography".equals(geometry)) {
            double w = model[6] * x + model[7] * y + model[8];
            if (Math.abs(w) < 1e-9) return null;
            double px = (model[0] * x + model[1] * y + model[2]) / w;
            double py = (model[3] * x + model[4] * y + model[5]) / w;
            if (!Double.isFinite(px) || !Double.isFinite(py)) return null;
            return new double[]{px, py};
        }
        return new double[]{model[0] * x + model[1] * y + model[2], model[3] * x + model[4] * y + model[5]};
    }

    private static double[] solve(double[][] a, double[] b) {
        int n = b.length;
        double[][] m = new double[n][n + 1];
        for (int i = 0; i < n; i++) { System.arraycopy(a[i], 0, m[i], 0, n); m[i][n] = b[i]; }
        for (int col = 0; col < n; col++) {
            int pivot = col;
            for (int row = col + 1; row < n; row++) if (Math.abs(m[row][col]) > Math.abs(m[pivot][col])) pivot = row;
            if (Math.abs(m[pivot][col]) < 1e-10) return null;
            double[] tmp = m[col]; m[col] = m[pivot]; m[pivot] = tmp;
            double div = m[col][col];
            for (int j = col; j <= n; j++) m[col][j] /= div;
            for (int row = 0; row < n; row++) {
                if (row == col) continue;
                double factor = m[row][col];
                if (factor == 0) continue;
                for (int j = col; j <= n; j++) m[row][j] -= factor * m[col][j];
            }
        }
        double[] x = new double[n];
        for (int i = 0; i < n; i++) x[i] = m[i][n];
        for (double v : x) if (!Double.isFinite(v)) return null;
        return x;
    }

    private static long next(long state) { return state * 6364136223846793005L + 1442695040888963407L; }

    private static double logistic(double[] x, Fusion model) {
        double z = model.bias();
        for (int i = 0; i < Math.min(x.length, model.weights().length); i++) z += x[i] * model.weights()[i];
        return 1.0 / (1.0 + Math.exp(-z));
    }

    private static String relation(double[] x, OrbLite.Verification v, double score, double exactThreshold, double similarThreshold, int minInliers, double minRatio, double minCoverage) {
        if (!v.valid() || v.inliers() < minInliers || v.inlierRatio() < minRatio || v.coverage() < minCoverage) {
            return x[0] >= 0.74 ? "SIMILAR" : "UNKNOWN";
        }
        if (score >= exactThreshold) return "EXACT";
        if (score >= similarThreshold || x[0] >= 0.68) return "SIMILAR";
        return "UNKNOWN";
    }

    private static Fusion loadFusion(Path path) throws Exception {
        JsonObject root = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
        JsonArray array = root.getAsJsonArray("weights");
        double[] weights = new double[array.size()];
        for (int i = 0; i < weights.length; i++) weights[i] = array.get(i).getAsDouble();
        return new Fusion(weights, root.get("bias").getAsDouble(), root.get("exactThreshold").getAsDouble(), root.get("similarThreshold").getAsDouble(),
            root.get("minInliers").getAsInt(), root.get("minInlierRatio").getAsDouble(), root.get("minCoverage").getAsDouble());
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
            if (file.isFile()) out.add(new Asset(row.get("id").getAsString(), file));
        }
        out.sort(Comparator.comparing(Asset::id));
        return out;
    }

    private static BufferedImage augment(BufferedImage source, int variant) {
        double angle = variant == 4 ? 0 : 90, crop = variant == 4 ? 0.78 : 0.90, scale = variant == 4 ? 1.15 : 0.80, brightness = variant == 4 ? 0.92 : 1.0;
        int canvasW = 384, canvasH = 288;
        BufferedImage output = new BufferedImage(canvasW, canvasH, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = output.createGraphics();
        try {
            g.setColor(new Color(0xF7F5EF)); g.fillRect(0, 0, canvasW, canvasH);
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
            if (brightness < 1) { g.setColor(new Color(20, 28, 36, (int) Math.round((1 - brightness) * 120))); g.fillRect(0, 0, canvasW, canvasH); }
        } finally { g.dispose(); }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ImageIO.write(output, "jpg", bytes);
            BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(bytes.toByteArray()));
            return decoded == null ? output : decoded;
        } catch (Exception ignored) { return output; }
    }
}
