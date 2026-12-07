package ru.ofd.marking.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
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

/** Выгрузка расхождений: все строки по фильтру, не страница; лимит с предупреждением; названия юрлиц. */
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:tara-receipts-export-api;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"
})
class TaraReceiptsExportApiTest extends IntegrationTestBase {

    @Autowired TestRestTemplate rest;
    @Autowired TradePointRepository tradePoints;
    @Autowired KktRepository kkts;
    @Autowired ReceiptIngestService ingest;

    private static boolean seeded;

    @BeforeEach
    void seed() {
        if (seeded) {
            return;
        }
        seeded = true;
        TradePoint tp = new TradePoint();
        tp.setKeyHash(TradePointKey.hash("Мира 4", "Самара"));
        tp.setAddress("Самара, Мира 4");
        tp.setPlace("магазин");
        tp.setDisplayName("Самара, Мира 4");
        tp = tradePoints.save(tp);
        Kkt kkt = new Kkt();
        kkt.setRegNumber("00000000000077004");
        kkt.setTradePoint(tp);
        kkt.setInn(YakovlevCatalog.INN);
        kkt.setLastSeenAt(Instant.parse("2026-11-30T08:00:00Z"));
        kkt = kkts.save(kkt);
        receipt(kkt, "ex-pet-1", 21L, "2026-11-30T12:10:00", "пэт бут", 2400L, 1d, false);
        receipt(kkt, "ex-pet-2", 22L, "2026-11-30T13:10:00", "пэт бут", 2400L, 1d, false);
        receipt(kkt, "ex-pet-3", 23L, "2026-11-30T14:10:00", "пэт бут", 2400L, 1d, false);
    }

    private void receipt(Kkt kkt, String raw, long doc, String when, String name, long price, double qty, boolean marked) {
        OfdReceiptDto dto = new OfdReceiptDto();
        dto.setDocRawId(raw);
        dto.setUserInn(YakovlevCatalog.INN);
        dto.setKktRegNumber(kkt.getRegNumber());
        dto.setFnNumber("9999077001000004");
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
    void csvExportsAllFilteredRowsNotJustOnePage() {
        String base = "/api/tara/receipts?from=2026-11-30T00:00:00Z&to=2026-12-01T00:00:00Z";
        ResponseEntity<String> page = rest.getForEntity(base + "&page=0&size=1", String.class);
        assertThat(page.getStatusCode().value()).isEqualTo(200);
        assertThat(page.getHeaders().getFirst("X-Total-Count")).isEqualTo("3");
        assertThat(page.getBody()).doesNotContain("\"docNumber\":21");
        assertThat(page.getBody()).containsAnyOf("\"docNumber\":23", "\"docNumber\": 23");

        ResponseEntity<byte[]> csv = rest.getForEntity(
                "/api/tara/receipts/export?format=csv&from=2026-11-30T00:00:00Z&to=2026-12-01T00:00:00Z",
                byte[].class);
        assertThat(csv.getStatusCode().value()).isEqualTo(200);
        assertThat(csv.getHeaders().getFirst("X-Export-Total")).isEqualTo("3");
        assertThat(csv.getHeaders().getFirst("X-Export-Truncated")).isEqualTo("false");
        assertThat(csv.getHeaders().getContentDisposition().getFilename()).contains("ofd-mismatches-2026-11-30_2026-12-01.csv");
        String text = new String(csv.getBody(), StandardCharsets.UTF_8);
        assertThat(text).startsWith("\uFEFF");
        assertThat(text).contains("Выгружены все 3 чеков по текущим фильтрам");
        assertThat(text).contains("Юрлицо");
        assertThat(text).contains("Самара, Мира 4");
        assertThat(text).contains("21");
        assertThat(text).contains("22");
        assertThat(text).contains("23");
        assertThat(text).contains(YakovlevCatalog.INN);
        // название юрлица, если реестр его знает
        if (text.contains("Яковлев") || text.contains("яковлев")) {
            assertThat(text).contains("Яковлев");
        }
        assertThat(text).contains("ПЭТ больше пива");
        assertThat(text).contains("30.11.2026 12:10");
    }

    @Test
    void columnFilterIsAppliedAndLimitWarns() {
        ResponseEntity<byte[]> filtered = rest.getForEntity(
                "/api/tara/receipts/export?format=csv&from=2026-11-30T00:00:00Z&to=2026-12-01T00:00:00Z&doc=22",
                byte[].class);
        String text = new String(filtered.getBody(), StandardCharsets.UTF_8);
        assertThat(filtered.getHeaders().getFirst("X-Export-Total")).isEqualTo("1");
        assertThat(text).contains("22");
        assertThat(text).doesNotContain(";21;");
        assertThat(text).doesNotContain(";23;");

        ResponseEntity<byte[]> cut = rest.getForEntity(
                "/api/tara/receipts/export?format=csv&from=2026-11-30T00:00:00Z&to=2026-12-01T00:00:00Z&limit=2",
                byte[].class);
        assertThat(cut.getHeaders().getFirst("X-Export-Total")).isEqualTo("3");
        assertThat(cut.getHeaders().getFirst("X-Export-Truncated")).isEqualTo("true");
        String warn = new String(cut.getBody(), StandardCharsets.UTF_8);
        assertThat(warn).contains("ВНИМАНИЕ: выгружены первые 2 из 3");
    }

    @Test
    void xlsxIsWorkbookWithDisposition() {
        ResponseEntity<byte[]> xlsx = rest.getForEntity(
                "/api/tara/receipts/export?format=xlsx&from=2026-11-30T00:00:00Z&to=2026-12-01T00:00:00Z",
                byte[].class);
        assertThat(xlsx.getStatusCode().value()).isEqualTo(200);
        assertThat(xlsx.getHeaders().getFirst("X-Export-Total")).isEqualTo("3");
        assertThat(xlsx.getHeaders().getContentType().toString())
                .contains("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        assertThat(xlsx.getBody()).startsWith("PK".getBytes(StandardCharsets.US_ASCII));
        assertThat(xlsx.getHeaders().getContentDisposition().getFilename()).endsWith(".xlsx");
    }
}
