package ru.ofd.marking.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ReceiptColumnFilterTest {

    private static Map<String, Object> row() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("docDateTime", Instant.parse("2026-12-01T12:10:00Z"));
        m.put("tradePoint", "Samara, Mira 1 shop");
        m.put("docNumber", 31782L);
        m.put("inn", "631227730400");
        m.put("beerLiters", new BigDecimal("1.5"));
        m.put("petCapacityLiters", new BigDecimal("3.0"));
        m.put("saldoLiters", new BigDecimal("1.5"));
        m.put("taraClass", "pet_over");
        m.put("hasMarkedGoods", false);
        return m;
    }

    @Test
    void noneMatchesEverything() {
        assertTrue(ReceiptColumnFilter.NONE.isNone());
        assertTrue(ReceiptColumnFilter.NONE.matches(row()));
    }

    @Test
    void textIsCaseInsensitiveAndAllWordsMustMatch() {
        assertTrue(f("MIRA shop", null, null).matches(row()));
        assertFalse(f("mira kiosk", null, null).matches(row()));
        assertTrue(f("  ", null, null).matches(row()));
    }

    @Test
    void numberRangesAreInclusiveAndOpenEnded() {
        var f = new ReceiptColumnFilter(null, null, null, null, null, new BigDecimal("1.5"), new BigDecimal("1.5"),
                null, new BigDecimal("2"), null, null, null, null);
        assertFalse(f.matches(row()), "pet capacity 3.0 is above max 2");
        var g = new ReceiptColumnFilter(null, null, null, null, null, new BigDecimal("1.5"), null,
                new BigDecimal("3"), null, null, new BigDecimal("1.5"), null, null);
        assertTrue(g.matches(row()), "boundaries are inclusive");
    }

    @Test
    void timeRangeEnumAndMarkedAreAnded() {
        var inRange = new ReceiptColumnFilter(Instant.parse("2026-12-01T12:00:00Z"), Instant.parse("2026-12-01T12:10:00Z"),
                null, null, null, null, null, null, null, null, null, Set.of("pet_over", "ok"), Set.of(false));
        assertTrue(inRange.matches(row()));
        var wrongClass = new ReceiptColumnFilter(null, null, null, null, null, null, null, null, null, null, null,
                Set.of("ok"), null);
        assertFalse(wrongClass.matches(row()));
        var marked = new ReceiptColumnFilter(null, null, null, null, null, null, null, null, null, null, null,
                null, Set.of(true));
        assertFalse(marked.matches(row()));
        var late = new ReceiptColumnFilter(Instant.parse("2026-12-01T12:11:00Z"), null, null, null, null, null, null,
                null, null, null, null, null, null);
        assertFalse(late.matches(row()));
    }

    @Test
    void csvHelpersIgnoreBlanksAndGarbage() {
        assertEquals(Set.of("a", "b"), ReceiptColumnFilter.csv("a, b,,"));
        assertEquals(null, ReceiptColumnFilter.csv(" "));
        assertEquals(Set.of(true), ReceiptColumnFilter.markedSet("true,zzz"));
        assertEquals(null, ReceiptColumnFilter.markedSet("zzz"));
    }

    private static ReceiptColumnFilter f(String tp, String inn, String doc) {
        return new ReceiptColumnFilter(null, null, tp, inn, doc, null, null, null, null, null, null, null, null);
    }
}