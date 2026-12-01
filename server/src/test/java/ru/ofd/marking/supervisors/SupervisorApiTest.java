package ru.ofd.marking.supervisors;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import ru.ofd.marking.IntegrationTestBase;
import ru.ofd.marking.domain.TradePointKey;
import ru.ofd.marking.domain.entity.Kkt;
import ru.ofd.marking.domain.entity.TradePoint;
import ru.ofd.marking.domain.repo.KktRepository;
import ru.ofd.marking.domain.repo.ReceiptRepository;
import ru.ofd.marking.domain.repo.TradePointRepository;
import ru.ofd.marking.domain.tara.YakovlevCatalog;
import ru.ofd.marking.ofd.dto.OfdReceiptDto;
import ru.ofd.marking.security.SecretStore;
import ru.ofd.marking.service.AlertMarker;
import ru.ofd.marking.service.ReceiptIngestService;
import ru.ofd.marking.service.SettingsService;
import ru.ofd.marking.service.TradePointRatingService;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Супервайзеры: API, импорт точек ЕСМ, маршрутизация уведомлений в личку (поддельный Matrix-сервер). */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:supervisors;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"
})
class SupervisorApiTest extends IntegrationTestBase {

    static final String MALAKHOV = "635001808204";
    static final String OTHER = "631000000777";
    static final String FROM = "2026-11-20T00:00:00Z";
    static final String TO = "2026-11-21T00:00:00Z";
    static final String TOKEN = "syt_fake_bot_token_0123456789";
    static final String COMMON = "!common:fake.local";
    static final String IVANOV = "@ivanov:fake.local";

    @Autowired TestRestTemplate rest;
    @Autowired TradePointRepository tradePoints;
    @Autowired KktRepository kkts;
    @Autowired ReceiptRepository receipts;
    @Autowired ReceiptIngestService ingest;
    @Autowired SettingsService settings;
    @Autowired SecretStore secrets;
    @Autowired SupervisorNotifier notifier;
    @Autowired SupervisorDigest digest;
    @Autowired TradePointRatingService rating;
    @Autowired AlertMarker alerts;
    @Autowired JdbcTemplate jdbc;

    FakeHomeserver hs;
    Kkt bad;
    Kkt good;
    Kkt other;
    int seq;

    @BeforeAll
    void seed() throws Exception {
        hs = new FakeHomeserver();
        bad = kkt("Самарская обл, г. Тольятти, ул. Мира, д. 2", "магазин", "0000000000000202", "00109321097812", MALAKHOV);
        good = kkt("Самара, Ленина 1", "магазин", "0000000000000101", "00109322508999", MALAKHOV);
        other = kkt("Сызрань, Гая 3", "киоск", "0000000000000303", null, OTHER);
        receipt(bad, MALAKHOV, item("Пиво Жигулевское бут 0,5", true));
        for (int i = 0; i < 3; i++) {
            receipt(bad, MALAKHOV, item("Пиво Балтика 9 ж/б", false));
        }
        for (int i = 0; i < 4; i++) {
            receipt(good, MALAKHOV, item("Пиво Жигулевское бут 0,5", true));
        }
        receipt(other, OTHER, item("Сигареты Winston", false), item("Сигареты Winston", true));
    }

    @AfterAll
    void stop() {
        hs.close();
    }

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM supervisor_notification");
        jdbc.update("DELETE FROM trade_point_supervisor");
        jdbc.update("DELETE FROM esm_point");
        jdbc.update("DELETE FROM supervisor");
        Map<String, String> s = new HashMap<>();
        s.put("matrix_enabled", "false");
        s.put(SupervisorService.ROUTING_ENABLED, "true");
        s.put(SupervisorService.DETAILS_TO_COMMON, "false");
        s.put(SupervisorService.FALLBACK_TO_COMMON, "true");
        s.put(SupervisorService.DM_PER_HOUR, "30");
        s.put(SupervisorService.PROBLEM_PERCENT, "25");
        s.put(EsmImportService.APPLY_SUPERVISORS, "true");
        settings.update(s);
        hs.reset();
    }

    // ---------- API ----------

    @Test
    void supervisorCrudAndValidation() {
        Map<String, Object> s = post("/api/supervisors", Map.of("name", "Иванов И.", "matrixUserId", "@Ivanov:fake.local"));
        assertThat(s.get("matrixUserId")).isEqualTo(IVANOV);
        assertThat(s.get("active")).isEqualTo(true);
        assertThat(status("POST", "/api/supervisors", Map.of("name", "X", "matrixUserId", "ivanov"))).isEqualTo(400);
        assertThat(status("POST", "/api/supervisors", Map.of("name", "Дубль", "matrixUserId", IVANOV))).isEqualTo(400);
        long id = ((Number) s.get("id")).longValue();
        Map<String, Object> upd = send("PUT", "/api/supervisors/" + id, Map.of("name", "Иванов Иван", "active", false));
        assertThat(upd.get("name")).isEqualTo("Иванов Иван");
        assertThat(upd.get("active")).isEqualTo(false);
        assertThat(list("/api/supervisors")).singleElement().satisfies(r -> assertThat(r.get("tradePoints")).isEqualTo(0));
        assertThat(status("DELETE", "/api/supervisors/" + id, null)).isEqualTo(200);
        assertThat(list("/api/supervisors")).isEmpty();
        assertThat(status("DELETE", "/api/supervisors/" + id, null)).isEqualTo(404);
    }

    @Test
    void assignPointsAndFilterRatingBySupervisor() throws Exception {
        long ivanov = supervisor("Иванов И.", IVANOV);
        Map<String, Object> r = post("/api/trade-points/assign",
                Map.of("tradePointIds", List.of(tp(bad), tp(other)), "supervisorId", ivanov));
        assertThat(r.get("changed")).isEqualTo(2);
        assertThat(list("/api/trade-points/assignments?supervisorId=" + ivanov))
                .extracting(m -> m.get("tradePoint")).containsExactlyInAnyOrder(
                        bad.getTradePoint().getDisplayName(), other.getTradePoint().getDisplayName());
        assertThat(list("/api/trade-points/assignments?supervisorId=0"))
                .extracting(m -> m.get("tradePoint")).containsExactly(good.getTradePoint().getDisplayName());

        List<Map<String, Object>> rows = list("/api/summary/trade-points?from=" + FROM + "&to=" + TO + "&supervisorId=" + ivanov);
        assertThat(rows).hasSize(2).allSatisfy(m -> assertThat(m.get("supervisorName")).isEqualTo("Иванов И."));
        assertThat(list("/api/summary/trade-points?from=" + FROM + "&to=" + TO + "&supervisorId=0"))
                .singleElement().satisfies(m -> assertThat(m.get("supervisorName")).isEqualTo(""));

        ResponseEntity<byte[]> xlsx = rest.getForEntity("/api/summary/export?view=trade-points&format=xlsx&from="
                + FROM + "&to=" + TO, byte[].class);
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx.getBody()))) {
            var head = wb.getSheet("По ТТ").getRow(0);
            assertThat(head.getCell(6).getStringCellValue()).isEqualTo("Супервайзер");
            assertThat(wb.getSheet("По ТТ").getRow(1).getCell(6).getStringCellValue()).isEqualTo("Иванов И.");
        }

        Map<String, Object> unassign = new HashMap<>();
        unassign.put("tradePointIds", List.of(tp(other)));
        unassign.put("supervisorId", null);
        post("/api/trade-points/assign", unassign);
        assertThat(list("/api/trade-points/assignments?supervisorId=" + ivanov)).hasSize(1);
        assertThat(status("POST", "/api/trade-points/assign", Map.of("tradePointIds", List.of(999999), "supervisorId", ivanov)))
                .isEqualTo(400);
    }

    @Test
    void esmImportMatchesBySerialThenAddressAndKeepsManualDecisions() {
        List<Map<String, Object>> rows = List.of(
                Map.of("accountName", "ИП Малахов", "name", "Касса Тольятти", "address", "что-то не то 1",
                        "serialNumber", "109321097812", "supervisorName", "Петров П.", "supervisorMatrixId", "@petrov:fake.local"),
                Map.of("accountName", "ИП Малахов", "name", "Касса Самара", "address", "г. Самара, ул. Ленина, д. 1"),
                Map.of("accountName", "ООО Нет", "name", "Неизвестная", "address", "Чапаевск, Луначарского 9", "serialNumber", "777"));
        Map<String, Object> res = post("/api/trade-points/esm-import?full=true", rows);
        assertThat(res.get("total")).isEqualTo(3);
        assertThat(res.get("matched")).isEqualTo(2);
        assertThat((Map<String, Object>) res.get("byMethod")).containsEntry("SERIAL", 1).containsEntry("ADDRESS", 1).containsEntry("NONE", 1);
        assertThat(res.get("supervisorsCreated")).isEqualTo(1);
        assertThat(res.get("assigned")).isEqualTo(1);
        assertThat(list("/api/supervisors")).singleElement().satisfies(s -> {
            assertThat(s.get("matrixUserId")).isEqualTo("@petrov:fake.local");
            assertThat(s.get("tradePoints")).isEqualTo(1);
        });
        Map<String, Object> badRow = list("/api/trade-points/assignments").stream()
                .filter(m -> ((Number) m.get("tradePointId")).longValue() == tp(bad)).findFirst().orElseThrow();
        assertThat(badRow.get("esmName")).isEqualTo("Касса Тольятти");
        assertThat(badRow.get("esmMatch")).isEqualTo("SERIAL");
        assertThat(badRow.get("assignSource")).isEqualTo("ESM");

        long ivanov = supervisor("Иванов И.", IVANOV);
        post("/api/trade-points/assign", Map.of("tradePointIds", List.of(tp(bad)), "supervisorId", ivanov));
        post("/api/trade-points/esm-import", rows);
        assertThat(list("/api/trade-points/assignments?supervisorId=" + ivanov)).hasSize(1);

        List<Map<String, Object>> unmatched = list("/api/trade-points/esm-points?unmatched=true");
        assertThat(unmatched).singleElement().satisfies(u -> assertThat(u.get("name")).isEqualTo("Неизвестная"));
        Number esmId = (Number) unmatched.get(0).get("id");
        Map<String, Object> linked = post("/api/trade-points/esm-points/" + esmId + "/link", Map.of("tradePointId", tp(other)));
        assertThat(linked.get("matchMethod")).isEqualTo("MANUAL");
        post("/api/trade-points/esm-import?full=true", rows);
        assertThat(list("/api/trade-points/esm-points?unmatched=true")).isEmpty();

        post("/api/trade-points/esm-import?full=true", rows.subList(0, 1));
        assertThat(list("/api/trade-points/esm-points")).filteredOn(p -> Boolean.FALSE.equals(p.get("present"))).hasSize(2);
        assertThat(rest.getForObject("/api/trade-points/esm-import", Map.class).get("lastAt")).isNotNull();
    }

    @Test
    void esmImportJsonWithInternetHintsFromMonitorTab() {
        Map<String, Object> body = Map.of(
                "rows", List.of(Map.of("accountName", "ИП Малахов", "name", "Касса Самара",
                        "address", "г. Самара, ул. Ленина, д. 1")),
                "hints", List.of(Map.of("name", "Самара Ленина 1", "supervisorName", "Петров П.",
                        "supervisorMatrixId", "@petrov:fake.local")));
        Map<String, Object> res = post("/api/trade-points/esm-import?full=true", body);
        assertThat(res.get("matched")).isEqualTo(1);
        assertThat(res.get("supervisorsCreated")).isEqualTo(1);
        assertThat(res.get("assigned")).isEqualTo(1);
    }

    @Test
    void esmImportFromCsvFile() {
        String csv = "Кабинет;Название;Адрес;ЗН\nИП Малахов;Касса Самара;;00109322508999\n";
        LinkedMultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new ByteArrayResource(csv.getBytes(StandardCharsets.UTF_8)) {
            @Override
            public String getFilename() {
                return "points.csv";
            }
        });
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.MULTIPART_FORM_DATA);
        ResponseEntity<Map> r = rest.postForEntity("/api/trade-points/esm-import", new HttpEntity<>(form, h), Map.class);
        assertThat(r.getStatusCode().value()).isEqualTo(200);
        assertThat(r.getBody().get("matched")).isEqualTo(1);
    }

    @Test
    void esmImportSettingsNeverExposePassword() {
        Map<String, Object> st = send("PUT", "/api/trade-points/esm-import/settings",
                Map.of("url", "http://192.168.31.196:8080", "login", "ofd-reader", "password", "monitor-secret-pw", "intervalMinutes", 360));
        assertThat(st.get("passwordSet")).isEqualTo(true);
        assertThat(st.toString()).doesNotContain("monitor-secret-pw");
        assertThat(jdbc.queryForList("SELECT * FROM app_settings").toString()).doesNotContain("monitor-secret-pw");
        assertThat(status("PUT", "/api/trade-points/esm-import/settings", Map.of("url", "ftp://x"))).isEqualTo(400);
        send("PUT", "/api/trade-points/esm-import/settings", Map.of("clearPassword", true));
    }

    // ---------- маршрутизация в Matrix ----------

    @Test
    void problemAlertGoesToSupervisorDirectRoomNotCommonChat() {
        matrixOn();
        long ivanov = supervisor("Иванов И.", IVANOV);
        assign(ivanov, bad);

        assertThat(notifier.immediate(tp(bad), "Тара: проблема в Тольятти", "receipt:1")).isTrue();
        var create = hs.calls("POST", "/createRoom");
        assertThat(create).singleElement().satisfies(c -> assertThat(c.body()).contains("\"is_direct\":true")
                .contains("\"invite\":[\"" + IVANOV + "\"]").doesNotContain("m.room.encryption"));
        assertThat(hs.direct).contains(IVANOV).contains("!dm");
        String room = room(ivanov);
        assertThat(hs.messagesTo(room)).singleElement().satisfies(b -> assertThat(b).contains("проблема в Тольятти"));
        assertThat(hs.messagesTo(COMMON)).isEmpty();

        assertThat(notifier.immediate(tp(bad), "Тара: проблема в Тольятти", "receipt:1")).isTrue();
        assertThat(hs.messagesTo(room)).hasSize(1);

        assertThat(notifier.immediate(tp(good), "Тара: проблема в Самаре", "receipt:2")).isTrue();
        assertThat(hs.messagesTo(COMMON)).singleElement().satisfies(b -> assertThat(b).contains("Самаре"));
        assertThat(hs.messagesTo(room)).hasSize(1);

        assertThat(hs.calls).allSatisfy(c -> {
            assertThat(c.auth()).isEqualTo("Bearer " + TOKEN);
            assertThat(c.body()).doesNotContain(TOKEN);
            assertThat(c.path()).doesNotContain(TOKEN);
        });
    }

    @Test
    void rateLimitDefersAndDuplicateToCommonIsOptional() {
        matrixOn();
        settings.update(Map.of(SupervisorService.DM_PER_HOUR, "2"));
        long ivanov = supervisor("Иванов И.", IVANOV);
        assign(ivanov, bad);
        assertThat(notifier.immediate(tp(bad), "a1", "k1")).isTrue();
        assertThat(notifier.immediate(tp(bad), "a2", "k2")).isTrue();
        assertThat(notifier.immediate(tp(bad), "a3", "k3")).isFalse();
        assertThat(hs.messagesTo(COMMON)).isEmpty();

        settings.update(Map.of(SupervisorService.DM_PER_HOUR, "30", SupervisorService.DETAILS_TO_COMMON, "true"));
        assertThat(notifier.immediate(tp(bad), "a4", "k4")).isTrue();
        assertThat(hs.messagesTo(COMMON)).singleElement().satisfies(b -> assertThat(b).contains("a4").contains("Супервайзер: Иванов И."));
    }

    @Test
    void lostRoomIsRecreatedAndFailedDmFallsBackToCommon() {
        matrixOn();
        long ivanov = supervisor("Иванов И.", IVANOV);
        assign(ivanov, bad);
        jdbc.update("UPDATE supervisor SET dm_room_id = '!gone:fake.local' WHERE id = ?", ivanov);
        hs.forbiddenRooms.add("!gone:fake.local");
        assertThat(notifier.immediate(tp(bad), "после выхода", "k1")).isTrue();
        String room = room(ivanov);
        assertThat(room).startsWith("!dm");
        assertThat(hs.messagesTo(room)).hasSize(1);

        hs.forbiddenAll = true;
        assertThat(notifier.immediate(tp(bad), "совсем не доходит", "k2")).isTrue();
        hs.forbiddenAll = false;
        assertThat(hs.messagesTo(COMMON)).singleElement().satisfies(b -> assertThat(b).contains("не доставлено супервайзеру Иванов И."));
    }

    @Test
    void inactiveSupervisorOrRoutingOffUsesCommonChat() {
        matrixOn();
        long ivanov = supervisor("Иванов И.", IVANOV);
        assign(ivanov, bad);
        send("PUT", "/api/supervisors/" + ivanov, Map.of("active", false));
        notifier.immediate(tp(bad), "неактивный", "k1");
        send("PUT", "/api/supervisors/" + ivanov, Map.of("active", true));
        send("PUT", "/api/supervisors/settings", Map.of("routingEnabled", false));
        notifier.immediate(tp(bad), "выключено", "k2");
        assertThat(hs.messagesTo(COMMON)).hasSize(2);
        assertThat(hs.calls("POST", "/createRoom")).isEmpty();
    }

    @Test
    void ingestedTaraAlertIsRoutedEndToEnd() {
        matrixOn();
        Kkt y = kkt("Сергиевск, Ленина 95", "магазин", "0000000000031783", "00109300000001", YakovlevCatalog.INN);
        long ivanov = supervisor("Иванов И.", IVANOV);
        assign(ivanov, y);
        OfdReceiptDto dto = new OfdReceiptDto();
        dto.setDocRawId("sup-raw-1");
        dto.setUserInn(YakovlevCatalog.INN);
        dto.setKktRegNumber(y.getRegNumber());
        dto.setFnNumber("9999073178300001");
        dto.setDocNumber(31783L);
        dto.setDocDateTime("2026-11-24T16:42:00");
        dto.setCDateUtc("2026-11-24T12:42:30");
        dto.setOperationType("Income");
        dto.setTotalSumm(192000L);
        OfdReceiptDto.OfdItemDto item = new OfdReceiptDto.OfdItemDto();
        item.setName("пэт бут");
        item.setPrice(2400L);
        item.setQuantity(80d);
        item.setTotal(192000L);
        dto.setItems(List.of(item));
        assertThat(ingest.ingest(dto, y, null)).isTrue();
        assertThat(hs.messagesTo(room(ivanov))).singleElement().satisfies(b -> assertThat(b).contains("Сергиевск"));
        assertThat(hs.messagesTo(COMMON)).isEmpty();
        long receiptId = receipts.findByOfdRawId("sup-raw-1").orElseThrow().getId();
        assertThat(alerts.alreadySent(receiptId)).isTrue();
    }

    @Test
    void dailyRatingSplitsBetweenCommonChatAndSupervisors() {
        matrixOn();
        long ivanov = supervisor("Иванов И.", IVANOV);
        assign(ivanov, bad);
        String common = rating.matrixBlock(Instant.parse(FROM), Instant.parse(TO));
        assertThat(common).contains("Рейтинг ТТ без супервайзера").contains("Сызрань")
                .doesNotContain("Тольятти").contains("Проблемные ТТ отправлены супервайзерам в личку: Иванов И. — 1");

        assertThat(digest.send(Instant.parse(FROM), Instant.parse(TO), "2026-11-20")).isEqualTo(1);
        assertThat(hs.messagesTo(room(ivanov))).singleElement().satisfies(b -> assertThat(b)
                .contains("ваши точки: проблемных 1 из 1").contains("Тольятти").contains("75.0%")
                .doesNotContain("Сызрань").doesNotContain("Самара, Ленина"));
        assertThat(digest.send(Instant.parse(FROM), Instant.parse(TO), "2026-11-20")).isZero();

        settings.update(Map.of(SupervisorService.DETAILS_TO_COMMON, "true"));
        assertThat(rating.matrixBlock(Instant.parse(FROM), Instant.parse(TO))).startsWith("Рейтинг ТТ (худшие").contains("Тольятти");
    }

    // ---------- помощники ----------

    private String room(long supervisorId) {
        return jdbc.queryForObject("SELECT dm_room_id FROM supervisor WHERE id = ?", String.class, supervisorId);
    }

    private void matrixOn() {
        settings.update(Map.of("matrix_enabled", "true", "matrix_homeserver", hs.url(), "matrix_room_id", COMMON));
        secrets.put(SecretStore.MATRIX_TOKEN, TOKEN);
    }

    private long supervisor(String name, String mx) {
        return ((Number) post("/api/supervisors", Map.of("name", name, "matrixUserId", mx)).get("id")).longValue();
    }

    private void assign(long supervisorId, Kkt k) {
        post("/api/trade-points/assign", Map.of("tradePointIds", List.of(tp(k)), "supervisorId", supervisorId));
    }

    private static Long tp(Kkt k) {
        return k.getTradePoint().getId();
    }

    private Kkt kkt(String address, String place, String reg, String serial, String inn) {
        TradePoint tp = new TradePoint();
        tp.setKeyHash(TradePointKey.hash(address, place));
        tp.setAddress(address);
        tp.setPlace(place);
        tp.setDisplayName(TradePointKey.displayName(address, place));
        tp = tradePoints.save(tp);
        Kkt k = new Kkt();
        k.setRegNumber(reg);
        k.setSerialNumber(serial);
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

    private void receipt(Kkt kkt, String inn, OfdReceiptDto.OfdItemDto... items) {
        int n = ++seq;
        OfdReceiptDto dto = new OfdReceiptDto();
        dto.setDocRawId("sup-" + n);
        dto.setUserInn(inn);
        dto.setKktRegNumber(kkt.getRegNumber());
        dto.setFnNumber("99980000" + kkt.getRegNumber().substring(13));
        dto.setDocNumber((long) n);
        dto.setDocDateTime("2026-11-20T1" + (n % 10) + ":00:00");
        dto.setCDateUtc("2026-11-20T0" + (n % 10) + ":00:30");
        dto.setOperationType("Income");
        dto.setTotalSumm(10000L * items.length);
        dto.setItems(List.of(items));
        assertThat(ingest.ingest(dto, kkt, null)).isTrue();
    }

    private Map<String, Object> post(String path, Object body) {
        return send("POST", path, body);
    }

    private Map<String, Object> send(String method, String path, Object body) {
        ResponseEntity<Map<String, Object>> r = rest.exchange(path, HttpMethod.valueOf(method), json(body),
                new ParameterizedTypeReference<Map<String, Object>>() {});
        assertThat(r.getStatusCode().value()).as(method + " " + path + " " + r.getBody()).isEqualTo(200);
        return r.getBody();
    }

    private int status(String method, String path, Object body) {
        return rest.exchange(path, HttpMethod.valueOf(method), json(body), String.class).getStatusCode().value();
    }

    private static HttpEntity<Object> json(Object body) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        return new HttpEntity<>(body, h);
    }

    private List<Map<String, Object>> list(String path) {
        return rest.exchange(path, HttpMethod.GET, null,
                new ParameterizedTypeReference<List<Map<String, Object>>>() {}).getBody();
    }
}
