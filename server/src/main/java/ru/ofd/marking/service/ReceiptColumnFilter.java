package ru.ofd.marking.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Column filters of the mismatch receipts table (monitor "cf_mis_*"). All set conditions are joined with AND;
 * a null condition means "not set". Text matches are case-insensitive substrings, every word must be present.
 */
public record ReceiptColumnFilter(Instant timeFrom, Instant timeTo, String tradePoint, String inn, String doc,
                                  BigDecimal beerMin, BigDecimal beerMax, BigDecimal petMin, BigDecimal petMax,
                                  BigDecimal saldoMin, BigDecimal saldoMax, Set<String> classes, Set<Boolean> marked) {

    public static final ReceiptColumnFilter NONE = new ReceiptColumnFilter(null, null, null, null, null,
            null, null, null, null, null, null, null, null);

    /** Parses a comma separated list of tara classes; blank means "not set". */
    public static Set<String> csv(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        Set<String> out = new HashSet<>();
        for (String part : value.split(",")) {
            if (!part.isBlank()) {
                out.add(part.trim());
            }
        }
        return out.isEmpty() ? null : out;
    }

    public static Set<Boolean> markedSet(String value) {
        Set<String> raw = csv(value);
        if (raw == null) {
            return null;
        }
        Set<Boolean> out = new HashSet<>();
        for (String v : raw) {
            if ("true".equalsIgnoreCase(v)) {
                out.add(Boolean.TRUE);
            } else if ("false".equalsIgnoreCase(v)) {
                out.add(Boolean.FALSE);
            }
        }
        return out.isEmpty() ? null : out;
    }

    public boolean isNone() {
        return this.equals(NONE);
    }

    /** Checks a receipt row as produced by TaraReportService (keys docDateTime, tradePoint, docNumber, inn, ...). */
    public boolean matches(Map<String, Object> row) {
        if (timeFrom != null || timeTo != null) {
            Object when = row.get("docDateTime");
            if (!(when instanceof Instant t)) {
                return false;
            }
            if (timeFrom != null && t.isBefore(timeFrom)) {
                return false;
            }
            if (timeTo != null && t.isAfter(timeTo)) {
                return false;
            }
        }
        return text(row.get("tradePoint"), tradePoint)
                && text(row.get("inn"), inn)
                && text(row.get("docNumber"), doc)
                && range(row.get("beerLiters"), beerMin, beerMax)
                && range(row.get("petCapacityLiters"), petMin, petMax)
                && range(row.get("saldoLiters"), saldoMin, saldoMax)
                && (classes == null || classes.contains(String.valueOf(row.get("taraClass"))))
                && (marked == null || marked.contains(Boolean.TRUE.equals(row.get("hasMarkedGoods"))));
    }

    static boolean text(Object value, String needle) {
        if (needle == null || needle.isBlank()) {
            return true;
        }
        String hay = value == null ? "" : value.toString().toLowerCase(Locale.ROOT);
        for (String word : needle.trim().toLowerCase(Locale.ROOT).split("\\s+")) {
            if (!word.isEmpty() && !hay.contains(word)) {
                return false;
            }
        }
        return true;
    }

    static boolean range(Object value, BigDecimal min, BigDecimal max) {
        if (min == null && max == null) {
            return true;
        }
        if (!(value instanceof Number n)) {
            return false;
        }
        BigDecimal v = n instanceof BigDecimal b ? b : new BigDecimal(n.toString());
        return (min == null || v.compareTo(min) >= 0) && (max == null || v.compareTo(max) <= 0);
    }
}
