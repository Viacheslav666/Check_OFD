package ru.ofd.marking.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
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
import ru.ofd.marking.domain.entity.Kkt;
import ru.ofd.marking.domain.repo.KktRepository;
import ru.ofd.marking.domain.repo.TradePointRepository;
import ru.ofd.marking.ofd.dto.OfdKktDto;
import ru.ofd.marking.ofd.dto.OfdReceiptDto;
import ru.ofd.marking.service.ReceiptIngestService;
import ru.ofd.marking.service.TradePointService;

/** CRUD торговых точек: создание, правка, ЗН ККТ, скрытие/возврат, удаление. */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:tpcrud;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"
})
class TradePointCrudApiTest extends IntegrationTestBase {

    static final String INN = "635001808204";

    @Autowired TestRestTemplate rest;
    @Autowired TradePointService tradePointService;
    @Autowired ReceiptIngestService ingest;
    @Autowired KktRepository kkts;
    @Autowired TradePointRepository points;

    static Long manualId;
    static Long autoId;

    OfdKktDto dto(String reg, String serial, String address) {
        OfdKktDto d = new OfdKktDto();
        d.setId("ofd-" + reg);
        d.setKktRegId(reg);
        d.setKktName("Касса " + reg);
        d.setSerialNumber(serial);
        d.setFnNumber("9999000000000" + reg.substring(13));
        d.setFiscalAddress(address);
        d.setFiscalPlace("магазин");
        return d;
    }

    @Test
    @Order(1)
    void createManualPointWithSerialsAndValidation() {
        Map<String, Object> created = call("POST", "/api/trade-points", Map.of(
                "name", "ТЕСТ точка А", "address", "Самара, Тестовая 1", "inn", INN,
                "serials", List.of("SN-A1", "SN-A2")), 201);
        manualId = ((Number) created.get("tradePointId")).longValue();
        assertThat(created.get("tradePoint")).isEqualTo("ТЕСТ точка А");
        assertThat(created.get("manual")).isEqualTo(true);
        assertThat(created.get("hidden")).isEqualTo(false);
        assertThat(created.get("serials")).isEqualTo("SN-A1, SN-A2");

        assertThat(listed(false)).anyMatch(r -> manualId.equals(id(r)));

        // тот же ЗН во второй точке -> 409
        assertThat(status("POST", "/api/trade-points", Map.of("name", "Б", "inn", INN, "serials", "SN-A2"))).isEqualTo(409);
        // дубль внутри запроса, плохой ИНН, пустое название и адрес -> 400
        assertThat(status("POST", "/api/trade-points", Map.of("name", "В", "inn", INN, "serials", "X1, X1"))).isEqualTo(400);
        assertThat(status("POST", "/api/trade-points", Map.of("name", "Г", "inn", "123"))).isEqualTo(400);
        assertThat(status("POST", "/api/trade-points", Map.of("inn", INN))).isEqualTo(400);
        assertThat(status("POST", "/api/trade-points", Map.of("name", "Д"))).isEqualTo(400);
        // после отказов Б не появилась
        assertThat(listed(false)).noneMatch(r -> "Б".equals(r.get("tradePoint")));
    }

    @Test
    @Order(2)
    void editRenamesAndChangesSerials() {
        Map<String, Object> r = call("PUT", "/api/trade-points/" + manualId, Map.of(
                "name", "ТЕСТ точка А2", "address", "Самара, Тестовая 2", "serials", "SN-A1, SN-A3"), 200);
        assertThat(r.get("tradePoint")).isEqualTo("ТЕСТ точка А2");
        assertThat(r.get("address")).isEqualTo("Самара, Тестовая 2");
        assertThat(r.get("serials")).isEqualTo("SN-A1, SN-A3");
        assertThat(call("GET", "/api/trade-points/" + manualId, null, 200).get("tradePoint")).isEqualTo("ТЕСТ точка А2");
        assertThat(status("PUT", "/api/trade-points/999999", Map.of("name", "x"))).isEqualTo(404);
        // освободившийся SN-A2 можно привязать в другую точку
        Map<String, Object> b = call("POST", "/api/trade-points", Map.of("name", "ТЕСТ точка Б", "inn", INN,
                "serials", "SN-A2"), 201);
        assertThat(b.get("serials")).isEqualTo("SN-A2");
        // а занятый SN-A3 в Б перенести нельзя
        assertThat(status("PUT", "/api/trade-points/" + b.get("tradePointId"), Map.of("serials", "SN-A2, SN-A3"))).isEqualTo(409);
        assertThat(status("DELETE", "/api/trade-points/" + b.get("tradePointId"), null)).isEqualTo(200);
    }

    @Test
    @Order(3)
    void serialBindingSurvivesOfdSyncAndReturnsOnRemoval() {
        Kkt k = tradePointService.upsertKkt(dto("0000000000000501", "SN-AUTO-1", "Самара, Авто 5"), null, INN);
        autoId = k.getTradePoint().getId();
        assertThat(point(autoId).get("serials")).isEqualTo("SN-AUTO-1");

        call("PUT", "/api/trade-points/" + manualId, Map.of("serials", "SN-A1, SN-A3, SN-AUTO-1"), 200);
        assertThat(point(autoId).get("serials")).isEqualTo("");
        assertThat(point(manualId).get("serials")).isEqualTo("SN-A1, SN-A3, SN-AUTO-1");

        // повторная синхронизация с ОФД не возвращает ККТ на адрес из чека
        tradePointService.upsertKkt(dto("0000000000000501", "SN-AUTO-1", "Самара, Авто 5"), null, INN);
        assertThat(point(manualId).get("serials")).isEqualTo("SN-A1, SN-A3, SN-AUTO-1");
        assertThat(point(autoId).get("serials")).isEqualTo("");

        // чек по ККТ уходит в ручную точку
        receipt(kkts.findByRegNumber("0000000000000501").orElseThrow());

        // снимаем ЗН: ККТ возвращается в точку из чеков
        call("PUT", "/api/trade-points/" + manualId, Map.of("serials", "SN-A1, SN-A3"), 200);
        assertThat(point(autoId).get("serials")).isEqualTo("SN-AUTO-1");
        // убрать ККТ из её родной точки без переноса нельзя
        assertThat(status("PUT", "/api/trade-points/" + autoId, Map.of("serials", ""))).isEqualTo(409);
    }

    @Test
    @Order(4)
    void autoPointIsHiddenNotDeletedAndCanBeRestored() {
        Map<String, Object> r = call("DELETE", "/api/trade-points/" + autoId, null, 200);
        assertThat(r.get("action")).isEqualTo("HIDDEN");
        assertThat(points.existsById(autoId)).isTrue();
        assertThat(listed(false)).noneMatch(x -> autoId.equals(id(x)));
        assertThat(listed(true)).anyMatch(x -> autoId.equals(id(x)) && Boolean.TRUE.equals(x.get("hidden")));
        // повторная синхронизация не воскрешает скрытую точку
        tradePointService.upsertKkt(dto("0000000000000501", "SN-AUTO-1", "Самара, Авто 5"), null, INN);
        assertThat(listed(false)).noneMatch(x -> autoId.equals(id(x)));

        Map<String, Object> back = call("POST", "/api/trade-points/" + autoId + "/restore", null, 200);
        assertThat(back.get("hidden")).isEqualTo(false);
        assertThat(listed(false)).anyMatch(x -> autoId.equals(id(x)));
        call("POST", "/api/trade-points/" + autoId + "/hide", null, 200);
        call("POST", "/api/trade-points/" + autoId + "/restore", null, 200);
    }

    @Test
    @Order(5)
    void manualPointWithoutReceiptsIsDeleted() {
        Map<String, Object> c = call("POST", "/api/trade-points", Map.of("name", "ТЕСТ удаляемая", "inn", INN,
                "serials", "SN-DEL-1"), 201);
        long id = ((Number) c.get("tradePointId")).longValue();
        assertThat(call("DELETE", "/api/trade-points/" + id, null, 200).get("action")).isEqualTo("DELETED");
        assertThat(points.existsById(id)).isFalse();
        assertThat(status("GET", "/api/trade-points/" + id, null)).isEqualTo(404);
        // ЗН освободился
        Map<String, Object> again = call("POST", "/api/trade-points", Map.of("name", "ТЕСТ снова", "inn", INN,
                "serials", "SN-DEL-1"), 201);
        assertThat(call("DELETE", "/api/trade-points/" + again.get("tradePointId"), null, 200).get("action")).isEqualTo("DELETED");
    }

    @Test
    @Order(6)
    void manualPointWithReceiptsCannotBeDeletedOnlyHidden() {
        Kkt k = tradePointService.upsertKkt(dto("0000000000000601", "SN-R-1", "Самара, Чеки 6"), null, INN);
        call("PUT", "/api/trade-points/" + manualId, Map.of("serials", "SN-A1, SN-A3, SN-R-1"), 200);
        receipt(kkts.findByRegNumber("0000000000000601").orElseThrow());
        assertThat(status("DELETE", "/api/trade-points/" + manualId, null)).isEqualTo(409);
        assertThat(points.existsById(manualId)).isTrue();
        assertThat(call("POST", "/api/trade-points/" + manualId + "/hide", null, 200).get("hidden")).isEqualTo(true);
        assertThat(k.getRegNumber()).isEqualTo("0000000000000601");
    }

    // ----- helpers -----

    int seq = 0;

    void receipt(Kkt kkt) {
        OfdReceiptDto d = new OfdReceiptDto();
        d.setDocRawId("crud-" + kkt.getRegNumber() + "-" + (++seq));
        d.setUserInn(INN);
        d.setKktRegNumber(kkt.getRegNumber());
        d.setFnNumber("99980000" + kkt.getRegNumber().substring(13));
        d.setDocNumber((long) (100 + seq));
        d.setDocDateTime("2026-11-20T10:00:00");
        d.setCDateUtc("2026-11-20T06:00:30");
        d.setOperationType("Income");
        d.setTotalSumm(10000L);
        OfdReceiptDto.OfdItemDto i = new OfdReceiptDto.OfdItemDto();
        i.setName("Товар");
        i.setPrice(10000L);
        i.setQuantity(1d);
        i.setTotal(10000L);
        d.setItems(List.of(i));
        assertThat(ingest.ingest(d, kkt, null)).isTrue();
    }

    Map<String, Object> point(long id) {
        return call("GET", "/api/trade-points/" + id, null, 200);
    }

    static Long id(Map<String, Object> row) {
        return ((Number) row.get("tradePointId")).longValue();
    }

    List<Map<String, Object>> listed(boolean hidden) {
        return rest.exchange("/api/trade-points/assignments" + (hidden ? "?includeHidden=true" : ""), HttpMethod.GET, null,
                new ParameterizedTypeReference<List<Map<String, Object>>>() {}).getBody();
    }

    Map<String, Object> call(String method, String path, Object body, int expected) {
        ResponseEntity<Map<String, Object>> r = rest.exchange(path, HttpMethod.valueOf(method), json(body),
                new ParameterizedTypeReference<Map<String, Object>>() {});
        assertThat(r.getStatusCode().value()).as(method + " " + path + " " + r.getBody()).isEqualTo(expected);
        return r.getBody();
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