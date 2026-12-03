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

/** Выборка чеков для окна монитора: все / с маркировкой / без, включая чеки без расхождения тары. */
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:tara-receipts-api;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"
})
class TaraReceiptsApiTest extends IntegrationTestBase {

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
        tp.setKeyHash(TradePointKey.hash("Мира 2", "Самара"));
        tp.setAddress("Самара, Мира 2");
        tp.setPlace("магазин");
        tp.setDisplayName("Самара, Мира 2");
        tp = tradePoints.save(tp);
        Kkt kkt = new Kkt();
        kkt.setRegNumber("00000000000077002");
        kkt.setTradePoint(tp);
        kkt.setInn(YakovlevCatalog.INN);
        kkt.setLastSeenAt(Instant.parse("2026-11-30T08:00:00Z"));
        kkt = kkts.save(kkt);
        // ПЭТ без пива, без марки — как в сводке «без маркировки» и «ПЭТ без пива».
        receipt(kkt, "raw-r-plain", 11L, "2026-11-30T12:10:00", "пэт бут", 2400L, 1d, false);
        // Маркированный товар без тары пива/ПЭТ — класс none, в старый список расхождений не входил.
        receipt(kkt, "raw-r-marked", 12L, "2026-11-30T12:20:00", "ботинки", 799000L, 1d, true);
    }

    private void receipt(Kkt kkt, String raw, long doc, String when, String name, long price, double qty, boolean marked) {
        OfdReceiptDto dto = new OfdReceiptDto();
        dto.setDocRawId(raw);
        dto.setUserInn(YakovlevCatalog.INN);
        dto.setKktRegNumber(kkt.getRegNumber());
        dto.setFnNumber("9999077001000002");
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

    @Test
    void allReceiptsIncludesClassNoneAndMarkedFilterWorks() throws Exception {
        String base = "/api/tara/receipts?from=2026-11-30T00:00:00Z&to=2026-12-01T00:00:00Z";
        ResponseEntity<String> all = rest.getForEntity(base + "&class=all_receipts", String.class);
        assertThat(all.getStatusCode().value()).isEqualTo(200);
        assertThat(all.getHeaders().getFirst("X-Total-Count")).isEqualTo("2");
        JsonNode items = mapper.readTree(all.getBody());
        assertThat(items).hasSize(2);

        ResponseEntity<String> marked = rest.getForEntity(base + "&class=marked", String.class);
        assertThat(marked.getHeaders().getFirst("X-Total-Count")).isEqualTo("1");
        JsonNode one = mapper.readTree(marked.getBody());
        assertThat(one).hasSize(1);
        assertThat(one.get(0).get("hasMarkedGoods").asBoolean()).isTrue();
        assertThat(one.get(0).get("taraClass").asText()).isEqualTo("none");

        ResponseEntity<String> plain = rest.getForEntity(base + "&class=plain", String.class);
        assertThat(plain.getHeaders().getFirst("X-Total-Count")).isEqualTo("1");
        assertThat(mapper.readTree(plain.getBody()).get(0).get("hasMarkedGoods").asBoolean()).isFalse();

        // прежнее поведение списка расхождений: чек без тары не входит
        ResponseEntity<String> mismatches = rest.getForEntity(base, String.class);
        assertThat(mismatches.getHeaders().getFirst("X-Total-Count")).isEqualTo("1");
    }
}
