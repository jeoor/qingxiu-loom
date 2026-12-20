package cn.qingxiu.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Server-side work counts and category/month aggregates for the creator profile. */
public final class AccountStats {
    private AccountStats() { }

    public static Map<String, Object> build(List<Map<String, Object>> works, Map<String, String> categoryByAsset, LocalDate today) {
        int versions = 0, placements = 0;
        String lastUpdated = null;
        Map<String, Integer> used = new LinkedHashMap<>();
        Map<String, Integer> categories = new LinkedHashMap<>();
        Map<String, Integer> months = new LinkedHashMap<>();
        for (int i = 5; i >= 0; i--) {
            LocalDate date = today.minusMonths(i);
            months.put(date.getYear() + "-" + date.getMonthValue(), 0);
        }
        for (Map<String, Object> work : works) {
            Object count = work.get("versionCount");
            versions += count instanceof Number number ? number.intValue() : 1;
            Object designValue = work.get("design");
            if (designValue instanceof Map<?, ?> design) {
                Object objectsValue = design.get("objects");
                if (objectsValue instanceof List<?> objects) {
                    placements += objects.size();
                    for (Object objectValue : objects) {
                        if (!(objectValue instanceof Map<?, ?> object)) continue;
                        Object assetValue = object.get("asset");
                        if (!(assetValue instanceof String asset) || asset.isBlank()) continue;
                        used.put(asset, used.getOrDefault(asset, 0) + 1);
                        String category = categoryByAsset.getOrDefault(asset, "未分类");
                        categories.merge(category, 1, Integer::sum);
                    }
                }
            }
            Object updated = work.get("updatedAt");
            if (updated instanceof String raw) {
                if (lastUpdated == null || raw.compareTo(lastUpdated) > 0) lastUpdated = raw;
                LocalDate date = parseDate(raw);
                if (date != null) {
                    String key = date.getYear() + "-" + date.getMonthValue();
                    if (months.containsKey(key)) months.merge(key, 1, Integer::sum);
                }
            }
        }
        List<Map<String, Object>> categoryList = new ArrayList<>();
        categories.entrySet().stream()
            .sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder()))
            .limit(5)
            .forEach(entry -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("name", entry.getKey());
                row.put("count", entry.getValue());
                categoryList.add(row);
            });
        List<Map<String, Object>> monthList = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : months.entrySet()) {
            Map<String, Object> row = new LinkedHashMap<>();
            String[] parts = entry.getKey().split("-");
            row.put("label", parts[1] + "月");
            row.put("count", entry.getValue());
            monthList.add(row);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("works", works.size());
        result.put("versions", versions);
        result.put("assets", used.size());
        result.put("placements", placements);
        result.put("categories", categoryList);
        result.put("months", monthList);
        result.put("lastUpdated", lastUpdated == null ? "" : lastUpdated);
        return result;
    }

    private static LocalDate parseDate(String value) {
        try {
            return Instant.parse(value).atZone(ZoneOffset.UTC).toLocalDate();
        } catch (DateTimeParseException ignored) {
            try {
                return LocalDate.parse(value.length() >= 10 ? value.substring(0, 10) : value);
            } catch (DateTimeParseException ignoredAgain) {
                return null;
            }
        }
    }
}
