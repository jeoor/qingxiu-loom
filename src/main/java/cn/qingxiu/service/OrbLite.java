package cn.qingxiu.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Small pure-Java ORB-style local feature extractor + RANSAC similarity verifier.
 * No OpenCV/native dependency: FAST-9 keypoints, intensity-centroid orientation,
 * rotated 256-bit BRIEF descriptors, Hamming matching with ratio test, and a
 * two-point RANSAC similarity transform with least-squares refinement.
 */
public final class OrbLite {
    private OrbLite() { }

    public record Keypoint(float x, float y, float angle, long[] descriptor) { }

    public record Verification(int matches, int inliers, double inlierRatio, double coverage, double meanError, boolean valid) {
        public static Verification empty() { return new Verification(0, 0, 0, 0, 99, false); }
    }

    private static final int MARGIN = 14;
    private static final int MAX_KEYPOINTS = 210;
    private static final int KEYPOINTS_PER_LEVEL = 75;
    private static final double[] PYRAMID_SCALES = {1.0, 0.65, 0.42};
    private static final int FAST_THRESHOLD = 20;
    private static final int MAX_MATCHES = 160;
    private static final int[] CIRCLE_X = {0, 1, 2, 3, 3, 3, 2, 1, 0, -1, -2, -3, -3, -3, -2, -1};
    private static final int[] CIRCLE_Y = {-3, -3, -2, -1, 0, 1, 2, 3, 3, 3, 2, 1, 0, -1, -2, -3};
    private static final int[] PAIR_X1 = new int[256];
    private static final int[] PAIR_Y1 = new int[256];
    private static final int[] PAIR_X2 = new int[256];
    private static final int[] PAIR_Y2 = new int[256];

    static {
        // Deterministic BRIEF sampling pattern (radius 10) so indexes are reproducible across runs.
        long seed = 0x9E3779B97F4A7C15L;
        for (int i = 0; i < 256; i++) {
            int[] a = pairPoint(seed); seed = next(seed);
            int[] b = pairPoint(seed); seed = next(seed);
            PAIR_X1[i] = a[0]; PAIR_Y1[i] = a[1];
            PAIR_X2[i] = b[0]; PAIR_Y2[i] = b[1];
        }
    }

    private static long next(long state) { return state * 6364136223846793005L + 1442695040888963407L; }

    private static int[] pairPoint(long seed) {
        long s = next(seed);
        double angle = ((s >>> 11) & 0xFFFF) * (Math.PI * 2 / 65536.0);
        double radius = 2.5 + (((s >>> 33) & 0xFFFF) / 65536.0) * 7.5;
        return new int[]{(int) Math.round(Math.cos(angle) * radius), (int) Math.round(Math.sin(angle) * radius)};
    }

    /**
     * Extract multi-scale oriented FAST keypoints and rotated BRIEF descriptors from a normalized grayscale image.
     * A 3-level pyramid (1.0 / 0.65 / 0.42) makes the verifier tolerant to the crop/zoom differences common in photos.
     */
    public static List<Keypoint> extract(float[] gray, int width, int height) {
        return extract(gray, width, height, PYRAMID_SCALES);
    }

    /** Extraction with an explicit scale pyramid; used by offline ablation experiments. */
    public static List<Keypoint> extract(float[] gray, int width, int height, double[] scales) {
        List<Keypoint> result = new ArrayList<>();
        if (gray == null || width < MARGIN * 2 || height < MARGIN * 2) return result;
        for (double scale : scales) {
            int sw = (int) Math.round(width * scale), sh = (int) Math.round(height * scale);
            if (sw < MARGIN * 2 + 8 || sh < MARGIN * 2 + 8) continue;
            float[] level = scale == 1.0 ? gray : resizeGray(gray, width, height, sw, sh);
            for (Keypoint point : extractLevel(level, sw, sh)) {
                result.add(new Keypoint((float) (point.x() / scale), (float) (point.y() / scale), point.angle(), point.descriptor()));
                if (result.size() >= MAX_KEYPOINTS) return result;
            }
        }
        return result;
    }

    private static List<Keypoint> extractLevel(float[] gray, int width, int height) {
        List<Keypoint> result = new ArrayList<>();
        int cell = Math.max(10, Math.min(width, height) / 9);
        int cols = (width + cell - 1) / cell, rows = (height + cell - 1) / cell;
        float[] best = new float[cols * rows];
        int[] bestX = new int[cols * rows], bestY = new int[cols * rows];
        java.util.Arrays.fill(best, -1f);
        int[] state = new int[16];
        for (int y = MARGIN; y < height - MARGIN; y++) {
            for (int x = MARGIN; x < width - MARGIN; x++) {
                int center = (int) gray[y * width + x];
                int run = 0, bestRun = 0;
                float score = 0f;
                for (int i = 0; i < 16; i++) {
                    int value = (int) gray[(y + CIRCLE_Y[i]) * width + (x + CIRCLE_X[i])];
                    int delta = value - center;
                    state[i] = delta > FAST_THRESHOLD ? 1 : delta < -FAST_THRESHOLD ? -1 : 0;
                    if (state[i] != 0) score += Math.abs(delta);
                }
                // quick reject: at least 9 of 16 contiguous pixels must be all bright or all dark.
                for (int sign = 1; sign >= -1; sign -= 2) {
                    run = 0;
                    for (int i = 0; i < 32; i++) {
                        if (state[i & 15] == sign) { run++; bestRun = Math.max(bestRun, Math.min(run, 16)); }
                        else run = 0;
                    }
                }
                if (bestRun < 9) continue;
                int c = x / cell, r = y / cell, index = r * cols + c;
                if (score > best[index]) { best[index] = score; bestX[index] = x; bestY[index] = y; }
            }
        }
        List<int[]> points = new ArrayList<>();
        for (int i = 0; i < best.length; i++) if (best[i] >= 0) points.add(new int[]{bestX[i], bestY[i], (int) best[i]});
        points.sort((a, b) -> Integer.compare(b[2], a[2]));
        for (int[] p : points) {
            if (result.size() >= KEYPOINTS_PER_LEVEL) break;
            float angle = orientation(gray, width, height, p[0], p[1]);
            long[] descriptor = descriptor(gray, width, height, p[0], p[1], angle);
            result.add(new Keypoint(p[0], p[1], angle, descriptor));
        }
        return result;
    }

    private static float[] resizeGray(float[] source, int width, int height, int newWidth, int newHeight) {
        float[] out = new float[newWidth * newHeight];
        for (int y = 0; y < newHeight; y++) {
            float sy = (y + 0.5f) * height / newHeight - 0.5f;
            int y0 = Math.max(0, Math.min(height - 1, (int) Math.floor(sy)));
            int y1 = Math.min(height - 1, y0 + 1);
            float fy = Math.max(0, sy - y0);
            for (int x = 0; x < newWidth; x++) {
                float sx = (x + 0.5f) * width / newWidth - 0.5f;
                int x0 = Math.max(0, Math.min(width - 1, (int) Math.floor(sx)));
                int x1 = Math.min(width - 1, x0 + 1);
                float fx = Math.max(0, sx - x0);
                float a = source[y0 * width + x0] * (1 - fx) + source[y0 * width + x1] * fx;
                float b = source[y1 * width + x0] * (1 - fx) + source[y1 * width + x1] * fx;
                out[y * newWidth + x] = a * (1 - fy) + b * fy;
            }
        }
        return out;
    }

    private static float orientation(float[] gray, int width, int height, int x, int y) {
        double m10 = 0, m01 = 0;
        for (int dy = -7; dy <= 7; dy++) {
            int yy = y + dy;
            if (yy < 0 || yy >= height) continue;
            for (int dx = -7; dx <= 7; dx++) {
                int xx = x + dx;
                if (xx < 0 || xx >= width || dx * dx + dy * dy > 49) continue;
                float value = gray[yy * width + xx] - 128f;
                m10 += dx * value;
                m01 += dy * value;
            }
        }
        return (float) Math.atan2(m01, m10);
    }

    private static long[] descriptor(float[] gray, int width, int height, int x, int y, float angle) {
        long[] bits = new long[4];
        float cos = (float) Math.cos(angle), sin = (float) Math.sin(angle);
        for (int i = 0; i < 256; i++) {
            float ax = PAIR_X1[i] * cos - PAIR_Y1[i] * sin;
            float ay = PAIR_X1[i] * sin + PAIR_Y1[i] * cos;
            float bx = PAIR_X2[i] * cos - PAIR_Y2[i] * sin;
            float by = PAIR_X2[i] * sin + PAIR_Y2[i] * cos;
            float a = sample(gray, width, height, x + ax, y + ay);
            float b = sample(gray, width, height, x + bx, y + by);
            if (a < b) bits[i >> 6] |= 1L << (i & 63);
        }
        return bits;
    }

    private static float sample(float[] gray, int width, int height, float x, float y) {
        int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
        int x1 = Math.min(width - 1, x0 + 1), y1 = Math.min(height - 1, y0 + 1);
        x0 = Math.max(0, Math.min(width - 1, x0)); y0 = Math.max(0, Math.min(height - 1, y0));
        float fx = x - x0, fy = y - y0;
        float a = gray[y0 * width + x0], b = gray[y0 * width + x1], c = gray[y1 * width + x0], d = gray[y1 * width + x1];
        return (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy;
    }

    public static int hamming(long[] a, long[] b) {
        return Long.bitCount(a[0] ^ b[0]) + Long.bitCount(a[1] ^ b[1]) + Long.bitCount(a[2] ^ b[2]) + Long.bitCount(a[3] ^ b[3]);
    }

    public record Correspondence(int q, int r, int distance) { }

    /** Match descriptors (Lowe ratio + optional mutual fallback), returning sorted/truncated correspondences. */
    public static List<Correspondence> match(List<Keypoint> query, List<Keypoint> reference, boolean mutualFallback) {
        List<Correspondence> pairs = new ArrayList<>();
        if (query.size() < 4 || reference.size() < 4) return pairs;
        int[] bestRefForQuery = new int[query.size()];
        int[] bestDistanceForQuery = new int[query.size()];
        java.util.Arrays.fill(bestRefForQuery, -1);
        java.util.Arrays.fill(bestDistanceForQuery, Integer.MAX_VALUE);
        for (int i = 0; i < query.size(); i++) {
            int best = Integer.MAX_VALUE, second = Integer.MAX_VALUE, bestIndex = -1;
            for (int j = 0; j < reference.size(); j++) {
                int distance = hamming(query.get(i).descriptor(), reference.get(j).descriptor());
                if (distance < best) { second = best; best = distance; bestIndex = j; }
                else if (distance < second) second = distance;
            }
            if (bestIndex >= 0 && best <= 78 && best <= second * 0.78) {
                pairs.add(new Correspondence(i, bestIndex, best));
            }
            bestRefForQuery[i] = bestIndex;
            bestDistanceForQuery[i] = best;
        }
        // Repetitive/geometric motifs often have near-identical descriptors at several places, so
        // Lowe's ratio test rejects valid correspondences. When few ratio pairs survive, add
        // mutual-nearest matches and let RANSAC decide; this preserves precision on rich motifs.
        if (mutualFallback && pairs.size() < 10 && reference.size() <= 512) {
            int[] bestQueryForRef = new int[reference.size()];
            int[] bestRefDistance = new int[reference.size()];
            java.util.Arrays.fill(bestQueryForRef, -1);
            java.util.Arrays.fill(bestRefDistance, Integer.MAX_VALUE);
            for (int j = 0; j < reference.size(); j++) {
                int best = Integer.MAX_VALUE, bestIndex = -1;
                for (int i = 0; i < query.size(); i++) {
                    int distance = hamming(query.get(i).descriptor(), reference.get(j).descriptor());
                    if (distance < best) { best = distance; bestIndex = i; }
                }
                bestQueryForRef[j] = bestIndex;
                bestRefDistance[j] = best;
            }
            java.util.Set<Long> seen = new java.util.HashSet<>();
            for (Correspondence pair : pairs) seen.add(((long) pair.q() << 32) | pair.r());
            for (int i = 0; i < query.size(); i++) {
                int j = bestRefForQuery[i];
                if (j < 0 || bestDistanceForQuery[i] > 90) continue;
                if (bestQueryForRef[j] != i || bestRefDistance[j] > 90) continue;
                if (!seen.add(((long) i << 32) | j)) continue;
                pairs.add(new Correspondence(i, j, bestDistanceForQuery[i]));
            }
        }
        if (pairs.size() < 2) return pairs;
        pairs.sort(Comparator.comparingInt(Correspondence::distance));
        if (pairs.size() > MAX_MATCHES) pairs = new ArrayList<>(pairs.subList(0, MAX_MATCHES));
        return pairs;
    }

    /** Match descriptors, then verify with a 2-point RANSAC similarity transform. */
    public static Verification verify(List<Keypoint> query, List<Keypoint> reference) {
        List<Correspondence> pairs = match(query, reference, true);
        if (pairs.size() < 2) return Verification.empty();
        double[] best = null;
        int bestInliers = 0;
        long seed = 0x243F6A8885A308D3L;
        int iterations = 360;
        for (int it = 0; it < iterations; it++) {
            seed = next(seed);
            int i1 = (int) ((seed >>> 1) % pairs.size());
            int i2 = (int) ((seed >>> 33) % pairs.size());
            if (i1 == i2) continue;
            Correspondence a = pairs.get(i1), b = pairs.get(i2);
            Keypoint qa = query.get(a.q()), qb = query.get(b.q());
            Keypoint ra = reference.get(a.r()), rb = reference.get(b.r());
            double dqx = qb.x() - qa.x(), dqy = qb.y() - qa.y();
            double dq = Math.hypot(dqx, dqy);
            if (dq < 12) continue;
            double drx = rb.x() - ra.x(), dry = rb.y() - ra.y();
            double scale = Math.hypot(drx, dry) / dq;
            if (scale < 0.35 || scale > 3.0) continue;
            double s, c, sn;
            // Recover pure rotation/scale from the two-point sample.
            c = (dqx * drx + dqy * dry) / (dq * dq);
            sn = (dqx * dry - dqy * drx) / (dq * dq);
            s = Math.hypot(c, sn);
            if (s < 0.35 || s > 3.0) continue;
            if (!Double.isFinite(c) || !Double.isFinite(sn) || !Double.isFinite(s)) continue;
            c /= s; sn /= s;
            double tx = ra.x() - (s * (c * qa.x() - sn * qa.y()));
            double ty = ra.y() - (s * (sn * qa.x() + c * qa.y()));
            int inliers = 0;
            for (Correspondence pair : pairs) {
                Keypoint q = query.get(pair.q()), r = reference.get(pair.r());
                double px = s * (c * q.x() - sn * q.y()) + tx;
                double py = s * (sn * q.x() + c * q.y()) + ty;
                if (Math.hypot(px - r.x(), py - r.y()) <= 5.5) inliers++;
            }
            if (inliers > bestInliers) {
                bestInliers = inliers;
                best = new double[]{s, c, sn, tx, ty};
            }
        }
        if (best == null || bestInliers < 2) return Verification.empty();
        double[] refined = refine(pairs, query, reference, best);
        int inliers = 0;
        double errorSum = 0;
        boolean[] covered = new boolean[16];
        int refWidth = 1, refHeight = 1;
        for (Keypoint k : reference) { refWidth = Math.max(refWidth, (int) k.x() + 1); refHeight = Math.max(refHeight, (int) k.y() + 1); }
        for (Correspondence pair : pairs) {
            Keypoint q = query.get(pair.q()), r = reference.get(pair.r());
            double px = refined[0] * (refined[1] * q.x() - refined[2] * q.y()) + refined[3];
            double py = refined[0] * (refined[2] * q.x() + refined[1] * q.y()) + refined[4];
            double error = Math.hypot(px - r.x(), py - r.y());
            if (error <= 5.5) {
                inliers++;
                errorSum += error;
                int cx = Math.min(3, Math.max(0, (int) (r.x() * 4 / refWidth)));
                int cy = Math.min(3, Math.max(0, (int) (r.y() * 4 / refHeight)));
                covered[cy * 4 + cx] = true;
            }
        }
        if (inliers < 2) return Verification.empty();
        int cells = 0;
        for (boolean value : covered) if (value) cells++;
        double ratio = inliers / (double) pairs.size();
        double coverage = cells / 16.0;
        double meanError = errorSum / inliers;
        return new Verification(pairs.size(), inliers, ratio, coverage, meanError, true);
    }

    private static double[] refine(List<Correspondence> pairs, List<Keypoint> query, List<Keypoint> reference, double[] initial) {
        double s = initial[0], c = initial[1], sn = initial[2], tx = initial[3], ty = initial[4];
        for (int round = 0; round < 2; round++) {
            double qcx = 0, qcy = 0, rcx = 0, rcy = 0;
            int count = 0;
            for (Correspondence pair : pairs) {
                Keypoint q = query.get(pair.q()), r = reference.get(pair.r());
                double px = s * (c * q.x() - sn * q.y()) + tx;
                double py = s * (sn * q.x() + c * q.y()) + ty;
                if (Math.hypot(px - r.x(), py - r.y()) > 5.5) continue;
                qcx += q.x(); qcy += q.y(); rcx += r.x(); rcy += r.y(); count++;
            }
            if (count < 2) break;
            qcx /= count; qcy /= count; rcx /= count; rcy /= count;
            double a = 0, b = 0, denom = 0;
            for (Correspondence pair : pairs) {
                Keypoint q = query.get(pair.q()), r = reference.get(pair.r());
                double px = s * (c * q.x() - sn * q.y()) + tx;
                double py = s * (sn * q.x() + c * q.y()) + ty;
                if (Math.hypot(px - r.x(), py - r.y()) > 5.5) continue;
                double qx = q.x() - qcx, qy = q.y() - qcy, rx = r.x() - rcx, ry = r.y() - rcy;
                a += qx * rx + qy * ry;
                b += qx * ry - qy * rx;
                denom += qx * qx + qy * qy;
            }
            if (denom < 1e-6) break;
            double nc = a / denom, ns = b / denom;
            double scale = Math.hypot(nc, ns);
            if (scale < 0.35 || scale > 3.0) break;
            c = nc / scale; sn = ns / scale; s = scale;
            tx = rcx - s * (c * qcx - sn * qcy);
            ty = rcy - s * (sn * qcx + c * qcy);
        }
        return new double[]{s, c, sn, tx, ty};
    }
}
