package ru.ofd.marking.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;
import ru.ofd.marking.IntegrationTestBase;
import ru.ofd.marking.domain.TradePointKey;
import ru.ofd.marking.domain.entity.Agent;
import ru.ofd.marking.domain.entity.Kkt;
import ru.ofd.marking.domain.entity.Receipt;
import ru.ofd.marking.domain.entity.TradePoint;
import ru.ofd.marking.domain.repo.AgentRepository;
import ru.ofd.marking.domain.repo.KktRepository;
import ru.ofd.marking.domain.repo.ReceiptRepository;
import ru.ofd.marking.domain.repo.TradePointRepository;
import ru.ofd.marking.ofd.dto.OfdReceiptDto;
import ru.ofd.marking.service.ReceiptIngestService;
import ru.ofd.marking.service.SilentPointsService;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:silentpts;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"
})
class SilentPointsApiTest extends IntegrationTestBase {

    static final String INN = "635001808204";
    static final ZoneId SAMARA = ZoneId.of("Europe/Samara");

    @Autowired TestRestTemplate rest;
    @Autowired TradePointRepository points;
    @Autowired KktRepository kkts;
    @Autowired ReceiptRepository receipts;
    @Autowired AgentRepository agents;
    @Autowired ReceiptIngestService ingest;

    Instant now;
    TradePoint silentTp;
    TradePoint freshTp;
    TradePoint oldTp;
    TradePoint closedTp;
    TradePoint hiddenTp;
    TradePoint noneTp;
    Agent live;
    Agent dead;

    @BeforeAll
    void seed() {
        now = Instant.now();
        live = agent("silent-live", now.minus(Duration.ofMinutes(2)), null);
        dead = agent("silent-dead", now.minus(Duration.ofHours(4)), null);
        silentTp = point("Самара, Тихая 1", "магазин", "0000000000000701", "SN-S1", INN, dead.getId());
        freshTp = point("Самара, Живая 2", "магазин", "0000000000000702", "SN-S2", INN, live.getId());
        oldTp = point("Самара, Старая 3", "магазин", "0000000000000703", "SN-S3", INN, live.getId());
        closedTp = point("Самара, Закрытая 4", "магазин", "0000000000000704", "SN-S4", INN, live.getId());
        hiddenTp = point("Самара, Скрытая 5", "магазин", "0000000000000705", "SN-S5", INN, live.getId());
        hiddenTp.setHidden(true);
        points.save(hiddenTp);
        noneTp = point("Самара, Пустая 6", "магазин", "0000000000000706", "SN-S6", INN, live.getId());
        receipt(silentTp, "0000000000000701", now.minus(Duration.ofHours(15)), now.minus(Duration.ofHours(14)));
        receipt(freshTp, "0000000000000702", now.minus(Duration.ofHours(2)), now.minus(Duration.ofHours(2)));
        receipt(oldTp, "0000000000000703", now.minus(Duration.ofDays(40)), now.minus(Duration.ofDays(40)));
        receipt(closedTp, "0000000000000704", now.minus(Duration.ofHours(20)), now.minus(Duration.ofHours(19)));
        receipt(hiddenTp, "0000000000000705", now.minus(Duration.ofHours(18)), now.minus(Duration.ofHours(18)));
        LocalDate today = LocalDate.now(SAMARA);
        Map<String, Object> created = call("POST", "/api/trade-points/statuses", Map.of(
                "tradePointId", closedTp.getId(),
                "status", "CLOSED",
                "dateFrom", today.minusDays(2).toString(),
                "comment", "Ремонт фасада",
                "updatedBy", "test"), 201);
        assertThat(created.get("status")).isEqualTo("CLOSED");
    }

    @Test
    void silentListUsesDocTimeThresholdExcludesClosedHiddenAndStale() {
        Map<String, Object> body = call("GET", "/api/trade-points/silent?hours=12&lookbackDays=30", null, 200);
        assertThat(body.get("hours")).isEqualTo(12);
        assertThat(body.get("lookbackDays")).isEqualTo(30);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> silent = (List<Map<String, Object>>) body.get("silent");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> excluded = (List<Map<String, Object>>) body.get("excluded");
        List<String> silentNames = silent.stream().map(r -> String.valueOf(r.get("tradePoint"))).toList();
        List<String> excludedNames = excluded.stream().map(r -> String.valueOf(r.get("tradePoint"))).toList();
        assertThat(silentNames).contains("Самара, Тихая 1 — магазин");
        assertThat(silentNames).doesNotContain("Самара, Живая 2 — магазин", "Самара, Старая 3 — магазин",
                "Самара, Закрытая 4 — магазин", "Самара, Скрытая 5 — магазин", "Самара, Пустая 6 — магазин");
        assertThat(excludedNames).contains("Самара, Закрытая 4 — магазин");
        Map<String, Object> row = silent.stream()
                .filter(r -> "Самара, Тихая 1 — магазин".equals(r.get("tradePoint")))
                .findFirst().orElseThrow();
        assertThat(row.get("inn")).isEqualTo(INN);
        assertThat(String.valueOf(row.get("orgName"))).contains("Малахов");
        assertThat(String.valueOf(row.get("kktList"))).contains("0000000000000701");
        assertThat(((Number) row.get("hoursSinceReceipt")).doubleValue()).isGreaterThan(12);
        assertThat(row.get("lastReceiptAt")).isNotNull();
        assertThat(row.get("lastArrivalAt")).isNotNull();
        assertThat(row.get("agentState")).isEqualTo("OFFLINE");
        assertThat(String.valueOf(row.get("agentSummary"))).contains("не в сети");
        assertThat(((Number) body.get("silentCount")).intValue()).isEqualTo(silent.size());
    }

    @Test
    void defaultThresholdIsTwelveHoursAndInnFilterWorks() {
        Map<String, Object> all = call("GET", "/api/trade-points/silent", null, 200);
        assertThat(all.get("hours")).isEqualTo(SilentPointsService.DEFAULT_HOURS);
        Map<String, Object> none = call("GET", "/api/trade-points/silent?inn=631227730400", null, 200);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> silent = (List<Map<String, Object>>) none.get("silent");
        assertThat(silent).isEmpty();
        assertThat(call("GET", "/api/trade-points/silent?hours=0", null, 400).get("message")).isNotNull();
    }

    @Test
    void statusCrudEndAndConflict() {
        LocalDate today = LocalDate.now(SAMARA);
        Map<String, Object> created = call("POST", "/api/trade-points/statuses", Map.of(
                "tradePointId", silentTp.getId(),
                "status", "REPAIR",
                "dateFrom", today.toString(),
                "comment", "Поломка кассы",
                "updatedBy", "admin"), 201);
        long id = ((Number) created.get("id")).longValue();
        assertThat(created.get("statusTitle")).isEqualTo("На ремонте");
        assertThat(created.get("active")).isEqualTo(true);
        assertThat(created.get("updatedBy")).isEqualTo("admin");

        List<Map<String, Object>> listed = list("/api/trade-points/statuses");
        assertThat(listed).anyMatch(r -> id == ((Number) r.get("id")).longValue());

        assertThat(status("POST", "/api/trade-points/statuses", Map.of(
                "tradePointId", silentTp.getId(),
                "status", "CLOSED",
                "dateFrom", today.toString()))).isEqualTo(409);

        Map<String, Object> replaced = call("POST", "/api/trade-points/statuses", Map.of(
                "tradePointId", silentTp.getId(),
                "status", "CLOSED",
                "dateFrom", today.toString(),
                "replace", true,
                "comment", "Закрыли"), 201);
        assertThat(replaced.get("status")).isEqualTo("CLOSED");

        call("PUT", "/api/trade-points/statuses/" + replaced.get("id"), Map.of(
                "comment", "Закрыли до весны"), 200);
        Map<String, Object> ended = call("POST", "/api/trade-points/statuses/" + replaced.get("id") + "/end",
                Map.of("updatedBy", "admin"), 200);
        assertThat(ended.get("active")).isEqualTo(false);
        assertThat(ended.get("dateTo")).isEqualTo(today.toString());

        // после снятия статуса точка снова в списке молчащих
        Map<String, Object> body = call("GET", "/api/trade-points/silent?hours=12", null, 200);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> silent = (List<Map<String, Object>>) body.get("silent");
        assertThat(silent).anyMatch(r -> silentTp.getId().equals(((Number) r.get("tradePointId")).longValue()));

        assertThat(status("DELETE", "/api/trade-points/statuses/" + replaced.get("id"), null)).isEqualTo(200);
        assertThat(status("GET", "/api/trade-points/statuses/" + replaced.get("id"), null)).isEqualTo(404);
        assertThat(status("POST", "/api/trade-points/statuses", Map.of("status", "REPAIR"))).isEqualTo(400);
    }

    private Agent agent(String name, Instant success, String error) {
        Agent a = new Agent();
        a.setName(name);
        a.setHost("127.0.0.1");
        a.setPort(18500);
        a.setToken("token-" + name + "-01234567");
        a.setEnabled(true);
        a.setLastPollAt(success);
        a.setLastSuccessAt(success);
        a.setLastError(error);
        return agents.save(a);
    }

    private TradePoint point(String address, String place, String reg, String serial, String inn, Long agentId) {
        TradePoint tp = new TradePoint();
        tp.setKeyHash(TradePointKey.hash(address, place));
        tp.setAddress(address);
        tp.setPlace(place);
        tp.setDisplayName(TradePointKey.displayName(address, place));
        tp.setInn(inn);
        tp = points.save(tp);
        Kkt k = new Kkt();
        k.setRegNumber(reg);
        k.setSerialNumber(serial);
        k.setTradePoint(tp);
        k.setInn(inn);
        k.setAgentId(agentId);
        kkts.save(k);
        return tp;
    }

    int seq = 0;

    private void receipt(TradePoint tp, String reg, Instant doc, Instant arrived) {
        int n = ++seq;
        OfdReceiptDto d = new OfdReceiptDto();
        d.setDocRawId("silent-" + reg + "-" + n);
        d.setUserInn(INN);
        d.setKktRegNumber(reg);
        d.setFnNumber("88880000" + reg.substring(13));
        d.setDocNumber((long) (500 + n));
        d.setDocDateTime("2026-11-20T10:00:00");
        d.setOperationType("Income");
        d.setTotalSumm(10000L);
        OfdReceiptDto.OfdItemDto i = new OfdReceiptDto.OfdItemDto();
        i.setName("Товар");
        i.setPrice(10000L);
        i.setQuantity(1d);
        i.setTotal(10000L);
        d.setItems(List.of(i));
        Kkt k = kkts.findByRegNumber(reg).orElseThrow();
        assertThat(ingest.ingest(d, k, null)).isTrue();
        Receipt r = receipts.findByOfdRawId(d.getDocRawId()).orElseThrow();
        r.setDocDateTime(doc);
        r.setCreatedAt(arrived);
        r.setTradePoint(tp);
        receipts.save(r);
    }

    Map<String, Object> call(String method, String path, Object body, int expected) {
        ResponseEntity<Map<String, Object>> r = rest.exchange(path, HttpMethod.valueOf(method), json(body),
                new ParameterizedTypeReference<Map<String, Object>>() {});
        assertThat(r.getStatusCode().value()).as(method + " " + path + " " + r.getBody()).isEqualTo(expected);
        return r.getBody();
    }

    List<Map<String, Object>> list(String path) {
        return rest.exchange(path, HttpMethod.GET, null,
                new ParameterizedTypeReference<List<Map<String, Object>>>() {}).getBody();
    }

    int status(String method, String path, Object body) {
        return rest.exchange(path, HttpMethod.valueOf(method), json(body), String.class).getStatusCode().value();
    }

    static HttpEntity<Object> json(Object body) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        return new HttpEntity<>(body, h);
    }
}
