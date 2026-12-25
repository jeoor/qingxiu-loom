package cn.qingxiu.service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * F20 contract: EXACT and the local match mode share one predicate, and the partial-view
 * note is driven only by coverage/area — including the extreme low-coverage EXACT case
 * (score >= threshold, inliers 6-7, localSupport 8-11) that the old predicate missed.
 */
public final class RecognitionHintContractTest {
    public static void main(String[] args) {
        OrbLite.Verification validLow = new OrbLite.Verification(
            12, 6, 0.5, 0.25, 2.0, true, 0.25, 22.0, null, null);
        check("low-inlier EXACT still matches the local predicate", PatternRecognitionService.localExact(validLow, 8));
        check("support below 8 is not a local EXACT", !PatternRecognitionService.localExact(validLow, 7));
        check("invalid geometry is never local EXACT", !PatternRecognitionService.localExact(
            new OrbLite.Verification(12, 8, 0.5, 0.25, 2.0, false, 0.25, 22.0, null, null), 8));

        Map<String, Object> low = evidence("local", 0.2, 0.2, 0.1);
        String note = RecognitionCardRenderer.localNote("EXACT", low);
        check("extreme low-coverage EXACT receives the partial hint", note.contains("局部特征匹配"));

        check("full-frame EXACT stays quiet", RecognitionCardRenderer.localNote("EXACT",
            evidence("local", 0.8, 0.8, 0.9)).isEmpty());
        check("SIMILAR never prints the EXACT-only hint", RecognitionCardRenderer.localNote("SIMILAR",
            evidence("local", 0.2, 0.2, 0.1)).isEmpty());
        check("global EXACT with low coverage still prints the hint", RecognitionCardRenderer.localNote("EXACT",
            evidence("global", 0.2, 0.2, 0.1)).contains("局部特征匹配"));
    }

    private static Map<String, Object> evidence(String mode, double coverage, double queryCoverage, double area) {
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("matchMode", mode);
        evidence.put("coverage", coverage);
        evidence.put("queryCoverage", queryCoverage);
        Map<String, Object> region = new LinkedHashMap<>();
        region.put("area", area);
        evidence.put("matchedQueryRegion", region);
        return evidence;
    }

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        System.out.println("PASS " + name);
    }
}
