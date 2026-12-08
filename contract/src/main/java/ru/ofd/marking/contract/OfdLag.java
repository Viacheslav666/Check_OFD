package ru.ofd.marking.contract;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Лаг появления чека в ОФД: {@code CDateUtc − DocDateTime} в секундах.
 * Наивный {@code DocDateTime} читается как Europe/Samara, наивный {@code CDateUtc} — как Europe/Moscow.
 * Момент со смещением или суффиксом {@code Z} разбирается как есть. См. {@link OfdTime}.
 */
public final class OfdLag {

    public static final ZoneId DOCUMENT_ZONE = OfdTime.KKT_ZONE;
    public static final ZoneId CDATE_ZONE = OfdTime.CDATE_ZONE;

    private OfdLag() {
    }

    public static Long seconds(String cDateUtc, String docDateTime) {
        return seconds(cDateUtc, docDateTime, CDATE_ZONE, DOCUMENT_ZONE, null, null);
    }

    public static Long seconds(String cDateUtc, String docDateTime, ZoneId cdateZone, ZoneId docZone,
                               String agentVersion, String timeModel) {
        Instant c = OfdTime.parseReported(cDateUtc, cdateZone, agentVersion, timeModel);
        Instant d = OfdTime.parseReported(docDateTime, docZone, agentVersion, timeModel);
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

}
