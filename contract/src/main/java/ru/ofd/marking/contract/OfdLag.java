package ru.ofd.marking.contract;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Лаг появления чека в ОФД: {@code CDateUtc − DocDateTime} в секундах.
 * Наивный {@code DocDateTime} (без зоны) читается как Europe/Samara — сеть заказчика в Самарской области.
 * Наивный {@code CDateUtc} читается как UTC. Момент с зоной или суффиксом {@code Z} разбирается как есть.
 */
public final class OfdLag {

    public static final ZoneId DOCUMENT_ZONE = ZoneId.of("Europe/Samara");

    private OfdLag() {
    }

    public static Long seconds(String cDateUtc, String docDateTime) {
        Instant c = parse(cDateUtc, true);
        Instant d = parse(docDateTime, false);
        if (c == null || d == null) {
            return null;
        }
        return c.getEpochSecond() - d.getEpochSecond();
    }

    public static Long median(List<Long> values) {
        List<Long> sorted = sorted(values);
        if (sorted.isEmpty()) {
            return null;
        }
        int n = sorted.size();
        if (n % 2 == 1) {
            return sorted.get(n / 2);
        }
        return Math.round((sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2.0);
    }

    /** Перцентиль 95, метод ближайшего ранга: индекс {@code ceil(0.95 * n) - 1}. */
    public static Long p95(List<Long> values) {
        List<Long> sorted = sorted(values);
        if (sorted.isEmpty()) {
            return null;
        }
        int idx = (int) Math.ceil(0.95 * sorted.size()) - 1;
        if (idx < 0) {
            idx = 0;
        }
        if (idx >= sorted.size()) {
            idx = sorted.size() - 1;
        }
        return sorted.get(idx);
    }

    private static List<Long> sorted(List<Long> values) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        List<Long> copy = new ArrayList<>();
        for (Long v : values) {
            if (v != null) {
                copy.add(v);
            }
        }
        Collections.sort(copy);
        return copy;
    }

    static Instant parse(String value, boolean utcIfNaive) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String v = value.trim();
        try {
            if (v.endsWith("Z")) {
                return Instant.parse(v);
            }
            if (hasOffset(v)) {
                return OffsetDateTime.parse(v).toInstant();
            }
            LocalDateTime ldt = LocalDateTime.parse(v);
            ZoneId zone = utcIfNaive ? ZoneId.of("UTC") : DOCUMENT_ZONE;
            return ldt.atZone(zone).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static boolean hasOffset(String v) {
        int t = v.indexOf('T');
        if (t < 0) {
            return false;
        }
        return v.indexOf('+', t) > 0 || v.lastIndexOf('-') > t;
    }
}
