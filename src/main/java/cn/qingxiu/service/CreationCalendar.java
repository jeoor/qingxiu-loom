package cn.qingxiu.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Server-side contribution calendar for the signed-in creator. */
public final class CreationCalendar {
    private CreationCalendar() { }

    public static Map<String, Object> build(List<Map<String, Object>> works, LocalDate today) {
        LocalDate end = today;
        LocalDate start = today.minusDays(364);
        LocalDate gridStart = start.minusDays(start.getDayOfWeek().getValue() % 7);
        LocalDate gridEnd = end.plusDays(6 - (end.getDayOfWeek().getValue() % 7));
        Map<LocalDate, Integer> counts = new LinkedHashMap<>();
        for (LocalDate day = gridStart; !day.isAfter(gridEnd); day = day.plusDays(1)) counts.put(day, 0);
        int total = 0;
        for (Map<String, Object> work : works) {
            List<LocalDate> dates = new ArrayList<>();
            Object versions = work.get("versions");
            if (versions instanceof List<?> list) {
                for (Object value : list) {
                    if (value instanceof Map<?, ?> version && version.get("date") instanceof String raw) {
                        LocalDate date = parseDate(raw);
                        if (date != null) dates.add(date);
                    }
                }
            }
            if (dates.isEmpty() && work.get("updatedAt") instanceof String raw) {
                LocalDate date = parseDate(raw);
                if (date != null) dates.add(date);
            }
            for (LocalDate date : dates) {
                if (date.isBefore(start) || date.isAfter(end)) continue;
                Integer current = counts.get(date);
                if (current != null) {
                    counts.put(date, current + 1);
                    total++;
                }
            }
        }
        List<Map<String, Object>> days = new ArrayList<>();
        for (Map.Entry<LocalDate, Integer> entry : counts.entrySet()) {
            Map<String, Object> day = new LinkedHashMap<>();
            day.put("date", entry.getKey().toString());
            day.put("count", entry.getValue());
            days.add(day);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", total);
        result.put("start", gridStart.toString());
        result.put("end", gridEnd.toString());
        result.put("days", days);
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
