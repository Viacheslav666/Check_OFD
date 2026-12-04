package ru.ofd.marking.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.ofd.marking.client.ApiClient;

class SummaryPaneTest {

    @Test
    void formatsPercentRankAndRevenue() {
        assertEquals("—", SummaryPane.format("unmarkedPercent", null));
        assertEquals("—", SummaryPane.format("rank", null));
        assertEquals("", SummaryPane.format("kkts", null));
        assertEquals("37.5", SummaryPane.format("unmarkedPercent", 37.5));
        assertEquals("12", SummaryPane.format("receipts", 12));
        assertTrue(SummaryPane.format("revenueRub", 12345.5).startsWith("12"));
    }

    @Test
    void columnSortKeepsEmptyValuesLastAndComparesNumbers() {
        List<Object> values = new ArrayList<>(List.of(10, 2.5, 100L));
        values.add(null);
        values.sort(SummaryPane::compareValues);
        assertEquals(2.5, values.get(0));
        assertEquals(100L, values.get(2));
        assertEquals(null, values.get(3));
        assertTrue(SummaryPane.compareValues("абв", "АБГ") < 0);
    }

    @Test
    void totalsAndTop3Highlight() {
        Map<String, Object> worst = new HashMap<>(Map.of("rank", 1, "receipts", 10, "markedGroupReceipts", 4,
                "unmarkedGroupReceipts", 3, "unmarkedPercent", 75.0));
        Map<String, Object> unrated = new HashMap<>(Map.of("receipts", 5, "markedGroupReceipts", 0, "unmarkedGroupReceipts", 0));
        unrated.put("rank", null);
        assertEquals("ТТ: 2 (в рейтинге 1), чеков 15, чеков с маркируемыми группами 4, из них без марки 3 (75.0%)",
                SummaryPane.totalsText(List.of(worst, unrated), false));
        assertTrue(SummaryPane.isTop3(worst));
        assertFalse(SummaryPane.isTop3(unrated));
    }

    @Test
    void queryCarriesPeriodOrgAndOrder() {
        String q = ApiClient.summaryQuery(Instant.parse("2026-11-01T00:00:00Z"), Instant.parse("2026-12-01T00:00:00Z"),
                "635001808204", null, "asc");
        assertEquals("from=2026-11-01T00%3A00%3A00Z&to=2026-12-01T00%3A00%3A00Z&inn=635001808204&dir=asc", q);
        assertFalse(ApiClient.summaryQuery(Instant.EPOCH, Instant.EPOCH, " ", "", null).contains("inn"));
    }
}
