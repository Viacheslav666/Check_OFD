package ru.ofd.marking.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;
import ru.ofd.marking.IntegrationTestBase;
import ru.ofd.marking.domain.TradePointKey;
import ru.ofd.marking.domain.entity.Agent;
import ru.ofd.marking.domain.entity.Kkt;
import ru.ofd.marking.domain.entity.TradePoint;
import ru.ofd.marking.domain.repo.AgentRepository;
import ru.ofd.marking.domain.repo.KktRepository;
import ru.ofd.marking.domain.repo.TradePointRepository;
import ru.ofd.marking.ofd.dto.OfdReceiptDto;
import ru.ofd.marking.service.ReceiptIngestService;
import ru.ofd.marking.service.SettingsService;
import ru.ofd.marking.service.TaraReportService;

/** Сводка «По ТТ / По юрлицам» на реальном пути записи чеков (классификатор, признак марки, тара). */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:tt-rating;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"
})
class SummaryRatingApiTest extends IntegrationTestBase {

    static final String MALAKHOV = "635001808204";
    static final String OTHER = "631000000777";
    static final String FROM = "2026-11-20T00:00:00Z";
    static final String TO = "2026-11-21T00:00:00Z";

    @Autowired TestRestTemplate rest;
    @Autowired TradePointRepository tradePoints;
    @Autowired KktRepository kkts;
    @Autowired AgentRepository agents;
    @Autowired ReceiptIngestService ingest;
    @Autowired SettingsService settings;
    @Autowired TaraReportService reports;

    int seq;

    @BeforeAll
    void seed() {
        Kkt good = kkt("Самара, Ленина 1", "магазин", "0000000000000101", MALAKHOV);
        Kkt bad = kkt("Тольятти, Мира 2", "магазин", "0000000000000202", MALAKHOV);
        Kkt other = kkt("Сызрань, Гая 3", "киоск", "0000000000000303", OTHER);
        // хорошая точка: всё пиво с маркой
        for (int i = 0; i < 4; i++) {
            receipt(good, MALAKHOV, "Income", item("Пиво Жигулевское бут 0,5", true), item("Хлеб", false));
        }
        // плохая точка: 3 из 4 пива без марки, плюс возврат без марки (в продажи не входит)
        receipt(bad, MALAKHOV, "Income", item("Пиво Жигулевское бут 0,5", true));
        for (int i = 0; i < 3; i++) {
            receipt(bad, MALAKHOV, "Income", item("Пиво Балтика 9 ж/б", false));
        }
        receipt(bad, MALAKHOV, "IncomeReturn", item("Пиво Балтика 9 ж/б", false));
        // чужое юрлицо: табак без марки
        receipt(other, OTHER, "Income", item("Сигареты Winston", false), item("Сигареты Winston", true));
        // название чужого юрлица приходит в статусе агента
        Agent a = new Agent();
        a.setName("rating-agent");
        a.setHost("127.0.0.1");
        a.setPort(1);
        a.setToken("token-rating-agent-0123456789");
        a.setLastStatusJson("{\"orgs\":[{\"inn\":\"" + OTHER + "\",\"name\":\"ООО Ромашка\"}]}");
        agents.save(a);
    }

    private Kkt kkt(String address, String place, String reg, String inn) {
        TradePoint tp = new TradePoint();
        tp.setKeyHash(TradePointKey.hash(address, place));
        tp.setAddress(address);
        tp.setPlace(place);
        tp.setDisplayName(TradePointKey.displayName(address, place));
        tp = tradePoints.save(tp);
        Kkt k = new Kkt();
        k.setRegNumber(reg);
        k.setTradePoint(tp);
        k.setInn(inn);
        return kkts.save(k);
    }

    private static OfdReceiptDto.OfdItemDto item(String name, boolean marked) {
        OfdReceiptDto.OfdItemDto i = new OfdReceiptDto.OfdItemDto();
        i.setName(name);
        i.setPrice(10000L);
        i.setQuantity(1d);
        i.setTotal(10000L);
        if (marked) {
            i.setSubjectType(33);
        }
        return i;
    }

    private void receipt(Kkt kkt, String inn, String operation, OfdReceiptDto.OfdItemDto... items) {
        int n = ++seq;
        OfdReceiptDto dto = new OfdReceiptDto();
        dto.setDocRawId("tt-rating-" + n);
        dto.setUserInn(inn);
        dto.setKktRegNumber(kkt.getRegNumber());
        dto.setFnNumber("99990000" + kkt.getRegNumber().substring(13));
        dto.setDocNumber((long) n);
        dto.setDocDateTime("2026-11-20T1" + (n % 10) + ":00:00");
        dto.setCDateUtc("2026-11-20T0" + (n % 10) + ":00:30");
        dto.setOperationType(operation);
        dto.setTotalSumm(10000L * items.length);
        dto.setItems(List.of(items));
        assertThat(ingest.ingest(dto, kkt, null)).isTrue();
    }

    private List<Map<String, Object>> get(String path) {
        return rest.exchange(path, HttpMethod.GET, null,
                new ParameterizedTypeReference<List<Map<String, Object>>>() {}).getBody();
    }

    @Test
    void byTradePointRanksWorstFirstWithOrgNames() {
        List<Map<String, Object>> rows = get("/api/summary/trade-points?from=" + FROM + "&to=" + TO);
        // доля по чекам: Тольятти 3/4 = 75 %; Сызрань 0/1 (в чеке есть марка, хотя 1 из 2 пачек без марки);
        // Самара 0/4. При равенстве 0 % — по названию: Самара, затем Сызрань.
        assertThat(rows).extracting(r -> r.get("tradePoint"))
                .containsExactly("Тольятти, Мира 2 — магазин", "Самара, Ленина 1 — магазин", "Сызрань, Гая 3 — киоск");
        Map<String, Object> worst = rows.get(0);
        assertThat(worst.get("rank")).isEqualTo(1);
        assertThat(worst.get("orgName")).isEqualTo("ИП Малахов");
        assertThat(worst.get("receipts")).isEqualTo(4);   // возврат не считается
        assertThat(worst.get("beerItems")).isEqualTo(4);
        assertThat(worst.get("unmarkedItems")).isEqualTo(3);
        assertThat(worst.get("markedGroupReceipts")).isEqualTo(4);
        assertThat(worst.get("unmarkedGroupReceipts")).isEqualTo(3);
        assertThat(worst.get("plainReceipts")).isEqualTo(3);
        assertThat(worst.get("unmarkedPercent")).isEqualTo(75.0);
        assertThat(worst.get("kkts")).isEqualTo("0000000000000202");
        assertThat(rows.get(1).get("unmarkedPercent")).isEqualTo(0.0);
        assertThat(rows.get(2).get("orgName")).isEqualTo("ООО Ромашка");
        assertThat(rows.get(2).get("unmarkedItems")).isEqualTo(1);
        assertThat(rows.get(2).get("unmarkedGroupReceipts")).isEqualTo(0);
        assertThat(rows.get(2).get("plainReceipts")).isEqualTo(0);
        assertThat(rows.get(2).get("unmarkedPercent")).isEqualTo(0.0);
        assertThat(rows.toString()).doesNotContain("token-rating-agent");
    }

    @Test
    void respectsLegalEntityFilterAndSortSwitch() {
        List<Map<String, Object>> rows = get("/api/summary/trade-points?from=" + FROM + "&to=" + TO
                + "&inn=" + MALAKHOV + "&dir=asc");
        assertThat(rows).extracting(r -> r.get("tradePoint"))
                .containsExactly("Самара, Ленина 1 — магазин", "Тольятти, Мира 2 — магазин");
        ResponseEntity<String> bad = rest.getForEntity("/api/summary/trade-points?sort=nope", String.class);
        assertThat(bad.getStatusCode().value()).isEqualTo(400);
    }

    @Test
    void periodFilterApplies() {
        assertThat(get("/api/summary/trade-points?from=2026-11-22T00:00:00Z&to=2026-11-23T00:00:00Z")).isEmpty();
    }

    @Test
    void byLegalEntityShowsNames() {
        List<Map<String, Object>> rows = get("/api/summary/legal-entities?from=" + FROM + "&to=" + TO);
        // сначала худшие: у Малахова 3 из 8 чеков без марки (37,5 %), у Ромашки 0 из 1 (в чеке есть марка)
        assertThat(rows).extracting(r -> r.get("orgName")).containsExactly("ИП Малахов", "ООО Ромашка");
        assertThat(rows.get(0).get("tradePoints")).isEqualTo(2);
        assertThat(rows.get(0).get("unmarkedPercent")).isEqualTo(37.5);
        assertThat(rows.get(0).get("markedGroupReceipts")).isEqualTo(8);
        assertThat(rows.get(0).get("unmarkedGroupReceipts")).isEqualTo(3);
        assertThat(rows.get(0).get("plainReceipts")).isEqualTo(3);
        assertThat(rows.get(1).get("unmarkedPercent")).isEqualTo(0.0);
        assertThat(rows.get(1).get("plainReceipts")).isEqualTo(0);
        assertThat(rows.get(1).get("unmarkedItems")).isEqualTo(1);
    }

    @Test
    void manualNameOverrideWins() {
        settings.update(Map.of("org_name_" + OTHER, "ООО «Ромашка-Плюс»"));
        try {
            assertThat(get("/api/summary/legal-entities?from=" + FROM + "&to=" + TO))
                    .extracting(r -> r.get("orgName")).contains("ООО «Ромашка-Плюс»");
        } finally {
            settings.update(Map.of("org_name_" + OTHER, ""));
        }
    }

    @Test
    void exportsExcelAndCsv() throws Exception {
        ResponseEntity<byte[]> xlsx = rest.getForEntity("/api/summary/export?view=trade-points&format=xlsx&from="
                + FROM + "&to=" + TO, byte[].class);
        assertThat(xlsx.getStatusCode().value()).isEqualTo(200);
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx.getBody()))) {
            var sheet = wb.getSheet("По ТТ");
            assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).isEqualTo("Место");
            assertThat(sheet.getRow(1).getCell(1).getStringCellValue()).isEqualTo("Тольятти, Мира 2 — магазин");
            assertThat(sheet.getRow(1).getCell(5).getStringCellValue()).isEqualTo("ИП Малахов");
            assertThat(wb.getSheet("Как считается").getRow(1).getCell(0).getStringCellValue())
                    .contains("Доля без марки").contains("чеков без единой марки");
        }
        ResponseEntity<byte[]> csv = rest.getForEntity("/api/summary/export?view=legal-entities&format=csv&from="
                + FROM + "&to=" + TO, byte[].class);
        String text = new String(csv.getBody(), StandardCharsets.UTF_8);
        assertThat(text).startsWith("\uFEFFМесто;Юрлицо;ТТ;Чеков").contains("ИП Малахов").contains("37,5");
    }

    @Test
    void methodDescribesReceiptFormula() {
        Map<String, Object> method = rest.exchange("/api/summary/method", HttpMethod.GET, null,
                new ParameterizedTypeReference<Map<String, Object>>() {}).getBody();
        assertThat(method.get("formula").toString()).contains("чеков без единой марки");
        assertThat(method.get("formula").toString()).contains("всех чеков точки за период");
        assertThat(method.get("formula").toString()).contains("прихода");
    }

    @Test
    void endOfDayDigestGetsTradePointRating() {
        String text = reports.endOfDayText(Instant.parse(FROM), Instant.parse(TO));
        assertThat(text).contains("Рейтинг ТТ").contains("1. Тольятти, Мира 2 — магазин — ИП Малахов: 75.0%");
        settings.update(Map.of("matrix_tt_rating_top", "0"));
        try {
            assertThat(reports.endOfDayText(Instant.parse(FROM), Instant.parse(TO))).doesNotContain("Рейтинг ТТ");
        } finally {
            settings.update(Map.of("matrix_tt_rating_top", "10"));
        }
    }
}
