package ru.ofd.marking.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;
import ru.ofd.marking.IntegrationTestBase;
import ru.ofd.marking.domain.TradePointKey;
import ru.ofd.marking.domain.entity.Kkt;
import ru.ofd.marking.domain.entity.TradePoint;
import ru.ofd.marking.domain.repo.KktRepository;
import ru.ofd.marking.domain.repo.TradePointRepository;
import ru.ofd.marking.domain.tara.YakovlevCatalog;
import ru.ofd.marking.ofd.dto.OfdReceiptDto;
import ru.ofd.marking.service.ReceiptIngestService;

/** Топ немаркированных, но маркируемых позиций и отбор чеков по nameNorm. */
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:unmarked-markable-api;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"
})
class UnmarkedMarkableApiTest extends IntegrationTestBase {

    @Autowired TestRestTemplate rest;
    @Autowired TradePointRepository tradePoints;
    @Autowired KktRepository kkts;
    @Autowired ReceiptIngestService ingest;

    private final ObjectMapper mapper = new ObjectMapper();
    private static boolean seeded;

    @BeforeEach
    void seed() {
        if (seeded) {
            return;
        }
        seeded = true;
        TradePoint tp = new TradePoint();
        tp.setKeyHash(TradePointKey.hash("Мира 3", "Самара"));
        tp.setAddress("Самара, Мира 3");
        tp.setPlace("магазин");
        tp.setDisplayName("Самара, Мира 3");
        tp = tradePoints.save(tp);
        Kkt kkt = new Kkt();
        kkt.setRegNumber("00000000000077003");
        kkt.setTradePoint(tp);
        kkt.setInn(YakovlevCatalog.INN);
        kkt.setLastSeenAt(Instant.parse("2026-11-01T08:00:00Z"));
        kkt = kkts.save(kkt);

        // История + продажи без марки: «жигулевское» (и по названию, и была с маркой).
        receipt(kkt, "um-zhig-m", 101L, "2026-11-10T10:00:00", "жигулевское", 8000L, 1d, true);
        receipt(kkt, "um-zhig-1", 102L, "2026-11-20T10:00:00", "Жигулевское", 8000L, 1d, false);
        receipt(kkt, "um-zhig-2", 103L, "2026-11-21T10:00:00", "жигулевское", 8000L, 1d, false);
        receipt(kkt, "um-zhig-3", 104L, "2026-11-22T10:00:00", "жигулевское", 8000L, 2d, false);

        // Только по названию (на стенде так бывает у «пиво венское» без истории в выборке).
        receipt(kkt, "um-ven-1", 105L, "2026-11-20T11:00:00", "пиво венское", 9000L, 1d, false);
        receipt(kkt, "um-ven-2", 106L, "2026-11-21T11:00:00", "пиво венское", 9000L, 1d, false);

        // Только история: нейтральное имя, которое словарь не знает.
        receipt(kkt, "um-sec-m", 107L, "2026-11-05T09:00:00", "напиток секретный xyz", 5000L, 1d, true);
        receipt(kkt, "um-sec-1", 108L, "2026-11-20T12:00:00", "напиток секретный xyz", 5000L, 1d, false);
        receipt(kkt, "um-sec-2", 109L, "2026-11-21T12:00:00", "напиток секретный xyz", 5000L, 1d, false);

        // Мусор: тара и снеки, даже если одна позиция «чипсы» когда-то ушла с маркой.
        receipt(kkt, "um-pack", 110L, "2026-11-20T13:00:00", "пэт бут", 2400L, 1d, false);
        receipt(kkt, "um-bag", 111L, "2026-11-20T13:01:00", "пакет", 100L, 1d, false);
        receipt(kkt, "um-chip-m", 112L, "2026-11-06T09:00:00", "чипсы", 15000L, 1d, true);
        receipt(kkt, "um-chip-u", 113L, "2026-11-20T13:02:00", "чипсы", 15000L, 1d, false);
        receipt(kkt, "um-choc", 114L, "2026-11-20T13:03:00", "ммдемс шоколад", 7000L, 1d, false);
    }

    private void receipt(Kkt kkt, String raw, long doc, String when, String name, long price, double qty, boolean marked) {
        OfdReceiptDto dto = new OfdReceiptDto();
        dto.setDocRawId(raw);
        dto.setUserInn(YakovlevCatalog.INN);
        dto.setKktRegNumber(kkt.getRegNumber());
        dto.setFnNumber("9999077001000003");
        dto.setDocNumber(doc);
        dto.setDocDateTime(when);
        dto.setCDateUtc(when);
        dto.setOperationType("Income");
        long total = Math.round(price * qty);
        dto.setTotalSumm(total);
        OfdReceiptDto.OfdItemDto item = new OfdReceiptDto.OfdItemDto();
        item.setName(name);
        item.setPrice(price);
        item.setQuantity(qty);
        item.setTotal(total);
        if (marked) {
            item.setSubjectType(33);
            item.setProductCode(Map.of("Code_GS_1M", "0104660184311215215osnRMP5"));
        }
        dto.setItems(List.of(item));
        assertThat(ingest.ingest(dto, kkt, null)).isTrue();
    }

    private static final String PERIOD = "from=2026-11-20T00:00:00Z&to=2026-11-23T00:00:00Z";

    @Test
    void topUsesNameAndHistoryAndDropsJunk() throws Exception {
        ResponseEntity<String> res = rest.getForEntity("/api/tara/unmarked-top?" + PERIOD + "&limit=20", String.class);
        assertThat(res.getStatusCode().value()).isEqualTo(200);
        JsonNode body = mapper.readTree(res.getBody());
        JsonNode rows = body.get("rows");
        assertThat(rows.isArray()).isTrue();
        Map<String, JsonNode> byNorm = new java.util.LinkedHashMap<>();
        for (JsonNode row : rows) {
            byNorm.put(row.get("nameNorm").asText(), row);
        }
        assertThat(byNorm.keySet()).doesNotContain("пэт бут", "пакет", "чипсы", "ммдемс шоколад");

        JsonNode zhig = byNorm.get("жигулевское");
        assertThat(zhig).isNotNull();
        assertThat(zhig.get("reason").asText()).isEqualTo("both");
        assertThat(zhig.get("items").asInt()).isEqualTo(3);
        assertThat(zhig.get("receipts").asInt()).isEqualTo(3);

        JsonNode ven = byNorm.get("пиво венское");
        assertThat(ven).isNotNull();
        assertThat(ven.get("reason").asText()).isEqualTo("name");
        assertThat(ven.get("receipts").asInt()).isEqualTo(2);

        JsonNode sec = byNorm.get("напиток секретный xyz");
        assertThat(sec).isNotNull();
        assertThat(sec.get("reason").asText()).isEqualTo("history");
        assertThat(sec.get("receipts").asInt()).isEqualTo(2);
    }

    @Test
    void reasonFilterAndLimit() throws Exception {
        JsonNode onlyHist = mapper.readTree(rest.getForEntity(
                "/api/tara/unmarked-top?" + PERIOD + "&reason=history&limit=10", String.class).getBody());
        assertThat(names(onlyHist.get("rows"))).containsExactly("напиток секретный xyz");

        JsonNode onlyName = mapper.readTree(rest.getForEntity(
                "/api/tara/unmarked-top?" + PERIOD + "&reason=name&limit=10", String.class).getBody());
        assertThat(names(onlyName.get("rows"))).containsExactly("пиво венское");

        JsonNode both = mapper.readTree(rest.getForEntity(
                "/api/tara/unmarked-top?" + PERIOD + "&reason=both&limit=10", String.class).getBody());
        assertThat(names(both.get("rows"))).containsExactly("жигулевское");

        JsonNode limited = mapper.readTree(rest.getForEntity(
                "/api/tara/unmarked-top?" + PERIOD + "&limit=10", String.class).getBody());
        assertThat(limited.get("limit").asInt()).isEqualTo(10);
    }

    @Test
    void receiptsForItemMatchTopCount() throws Exception {
        JsonNode top = mapper.readTree(rest.getForEntity(
                "/api/tara/unmarked-top?" + PERIOD + "&limit=20", String.class).getBody()).get("rows");
        JsonNode zhig = null;
        for (JsonNode row : top) {
            if ("жигулевское".equals(row.get("nameNorm").asText())) {
                zhig = row;
            }
        }
        assertThat(zhig).isNotNull();
        int expected = zhig.get("receipts").asInt();
        String url = "/api/tara/receipts?" + PERIOD + "&class=all_receipts&itemNorm=жигулевское&page=0&size=25";
        ResponseEntity<String> res = rest.getForEntity(url, String.class);
        assertThat(res.getStatusCode().value()).isEqualTo(200);
        assertThat(res.getHeaders().getFirst("X-Total-Count")).isEqualTo(String.valueOf(expected));
        JsonNode items = mapper.readTree(res.getBody());
        assertThat(items).hasSize(expected);
    }

    private static List<String> names(JsonNode rows) {
        List<String> out = new java.util.ArrayList<>();
        for (JsonNode row : rows) {
            out.add(row.get("nameNorm").asText());
        }
        return out;
    }
}
