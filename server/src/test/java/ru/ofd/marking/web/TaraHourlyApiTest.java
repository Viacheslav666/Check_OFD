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

/** Почасовая сводка, X-Total-Count у списка расхождений, класс pet_no_beer и проверка нового агента. */
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:tara-hourly;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"
})
class TaraHourlyApiTest extends IntegrationTestBase {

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
        tp.setKeyHash(TradePointKey.hash("Мира 1", "Самара"));
        tp.setAddress("Самара, Мира 1");
        tp.setPlace("магазин");
        tp.setDisplayName("Самара, Мира 1");
        tp = tradePoints.save(tp);
        Kkt kkt = new Kkt();
        kkt.setRegNumber("00000000000077001");
        kkt.setTradePoint(tp);
        kkt.setInn(YakovlevCatalog.INN);
        kkt.setLastSeenAt(Instant.parse("2026-11-30T08:00:00Z"));
        kkt = kkts.save(kkt);
        // 12:10 Самара = 08:10 UTC: только ПЭТ 3 л, пива нет → pet_over и pet_no_beer.
        receipt(kkt, "raw-h-1", 1L, "2026-11-30T08:10:00Z", "пэт бут", 2400L, 1d);
        // 12:40 Самара.
        receipt(kkt, "raw-h-2", 2L, "2026-11-30T08:40:00Z", "пэт бут", 2400L, 2d);
        // 15:05 Самара, другой час.
        receipt(kkt, "raw-h-3", 3L, "2026-11-30T11:05:00Z", "пэт бут", 1800L, 1d);
        // 00:30 Самара 30.11 = 21:30 UTC 29.11 — должен войти в сутки 30.11, не 29.11.
        receipt(kkt, "raw-h-0", 4L, "2026-11-29T20:30:00Z", "пэт бут", 2400L, 1d);
        // Наивный вечер 06.12 20:15 — местное время кассы, не UTC и не час 0 следующих суток.
        receipt(kkt, "raw-h-eve", 5L, "2026-12-06T20:15:00", "пэт бут", 2400L, 1d);
    }

    private void receipt(Kkt kkt, String raw, long doc, String when, String name, long price, double qty) {
        OfdReceiptDto dto = new OfdReceiptDto();
        dto.setDocRawId(raw);
        dto.setUserInn(YakovlevCatalog.INN);
        dto.setKktRegNumber(kkt.getRegNumber());
        dto.setFnNumber("9999077001000001");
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
        dto.setItems(List.of(item));
        assertThat(ingest.ingest(dto, kkt, null)).isTrue();
    }

    @Test
    void hourlyReturns24BucketsByKktLocalTime() throws Exception {
        JsonNode body = mapper.readTree(rest.getForObject(
                "/api/tara/hourly?date=2026-11-30&inn=" + YakovlevCatalog.INN, String.class));
        assertThat(body.get("date").asText()).isEqualTo("2026-11-30");
        assertThat(body.get("hours")).hasSize(24);
        JsonNode noon = body.get("hours").get(12);
        assertThat(noon.get("hour").asInt()).isEqualTo(12);
        assertThat(noon.get("receipts").asLong()).isEqualTo(2);
        assertThat(noon.get("plain").asLong()).isEqualTo(2);
        assertThat(noon.get("petOver").asLong()).isEqualTo(2);
        assertThat(noon.get("petNoBeer").asLong()).isEqualTo(2);
        assertThat(body.get("zone").asText()).isEqualTo("Europe/Samara");
        assertThat(body.get("hours").get(15).get("receipts").asLong()).isEqualTo(1);
        assertThat(body.get("hours").get(0).get("receipts").asLong()).isEqualTo(1);
        assertThat(body.get("hours").get(3).get("receipts").asLong()).isZero();
        assertThat(body.get("hours").get(20).get("receipts").asLong()).isZero();
        assertThat(body.get("totals").get("receipts").asLong()).isEqualTo(4);
        assertThat(body.get("totals").get("petNoBeer").asLong()).isEqualTo(4);

        JsonNode prev = mapper.readTree(rest.getForObject(
                "/api/tara/hourly?date=2026-11-29&inn=" + YakovlevCatalog.INN, String.class));
        assertThat(prev.get("hours").get(20).get("receipts").asLong()).isZero();
        assertThat(prev.get("totals").get("receipts").asLong()).isZero();
    }

    @Test
    void naiveEveningStaysOnTheSamaraDay() throws Exception {
        JsonNode day = mapper.readTree(rest.getForObject(
                "/api/tara/hourly?date=2026-12-06&inn=" + YakovlevCatalog.INN, String.class));
        assertThat(day.get("hours").get(20).get("receipts").asLong()).isEqualTo(1);
        assertThat(day.get("hours").get(0).get("receipts").asLong()).isZero();
        JsonNode next = mapper.readTree(rest.getForObject(
                "/api/tara/hourly?date=2026-12-07&inn=" + YakovlevCatalog.INN, String.class));
        assertThat(next.get("hours").get(0).get("receipts").asLong()).isZero();
        assertThat(next.get("totals").get("receipts").asLong()).isZero();
    }

    @Test
    void receiptsCarryTotalHeaderAndPetNoBeerFilter() throws Exception {
        ResponseEntity<String> page = rest.getForEntity(
                "/api/tara/receipts?from=2026-11-30T00:00:00Z&to=2026-12-01T00:00:00Z&class=pet_no_beer&size=2&page=0",
                String.class);
        assertThat(page.getStatusCode().value()).isEqualTo(200);
        assertThat(page.getHeaders().getFirst("X-Total-Count")).isEqualTo("3");
        JsonNode items = mapper.readTree(page.getBody());
        assertThat(items).hasSize(2);
        assertThat(items.get(0).get("petWithoutBeer").asBoolean()).isTrue();
        ResponseEntity<String> second = rest.getForEntity(
                "/api/tara/receipts?from=2026-11-30T00:00:00Z&to=2026-12-01T00:00:00Z&class=pet_no_beer&size=2&page=1",
                String.class);
        assertThat(mapper.readTree(second.getBody())).hasSize(1);
        assertThat(second.getHeaders().getFirst("X-Total-Count")).isEqualTo("3");
        JsonNode summary = mapper.readTree(rest.getForObject(
                "/api/tara/summary?from=2026-11-30T00:00:00Z&to=2026-12-01T00:00:00Z", String.class));
        assertThat(summary.get("petNoBeer").asLong()).isEqualTo(3);
    }

    @Test
    void testNewChecksWithoutSaving() throws Exception {
        String before = rest.getForObject("/api/agents", String.class);
        ResponseEntity<String> res = rest.postForEntity("/api/admin/agents/test-new",
                Map.of("host", "127.0.0.1", "port", 1, "token", "token-0123456789abcd"), String.class);
        assertThat(res.getStatusCode().value()).isEqualTo(200);
        JsonNode body = mapper.readTree(res.getBody());
        assertThat(body.get("reachable").asBoolean()).isFalse();
        assertThat(body.get("ok").asBoolean()).isFalse();
        assertThat(res.getBody()).doesNotContain("token-0123456789abcd");
        assertThat(rest.getForObject("/api/agents", String.class)).isEqualTo(before);
        ResponseEntity<String> noToken = rest.postForEntity("/api/admin/agents/test-new",
                Map.of("host", "127.0.0.1", "port", 1), String.class);
        assertThat(noToken.getStatusCode().value()).isEqualTo(400);
    }
}
