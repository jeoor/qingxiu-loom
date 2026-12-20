package cn.qingxiu.service;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Lightweight perceptual-hash lookup against the curated local catalog. No model, no image upload. */
public final class PatternRecognitionService {
    public record Match(CatalogService.Entry entry, int distance) { }

    private static volatile List<Feature> features;

    private record Feature(CatalogService.Entry entry, long hash) { }

    private PatternRecognitionService() { }

    public static List<Match> match(List<CatalogService.Entry> assets, long hash, Function<String, InputStream> loader) {
        List<Feature> rows = features(assets, loader);
        return rows.stream()
            .map(row -> new Match(row.entry(), Long.bitCount(hash ^ row.hash())))
            .filter(row -> row.distance() <= 14)
            .sorted(Comparator.comparingInt(Match::distance))
            .limit(3)
            .toList();
    }

    public static Map<String, Object> payload(CatalogService.Entry entry, int distance) {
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
        row.put("distance", distance);
        row.put("confidence", Math.max(0, 100 - distance * 100 / 64));
        return row;
    }

    private static List<Feature> features(List<CatalogService.Entry> assets, Function<String, InputStream> loader) {
        List<Feature> cached = features;
        if (cached != null) return cached;
        synchronized (PatternRecognitionService.class) {
            if (features != null) return features;
            List<Feature> rows = new ArrayList<>();
            for (CatalogService.Entry entry : assets) {
                try (InputStream stream = loader.apply(entry.getImage())) {
                    if (stream == null) continue;
                    BufferedImage image = ImageIO.read(stream);
                    if (image == null) continue;
                    rows.add(new Feature(entry, hash(image)));
                } catch (Exception ignored) {
                    // A missing thumbnail must not break recognition of the remaining catalog.
                }
            }
            features = List.copyOf(rows);
            return features;
        }
    }

    /** 9x8 grayscale difference hash. */
    private static long hash(BufferedImage source) {
        BufferedImage gray = new BufferedImage(9, 8, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D graphics = gray.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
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
}
