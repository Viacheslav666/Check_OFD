package ru.ofd.marking.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.TestPropertySource;
import ru.ofd.marking.IntegrationTestBase;
import ru.ofd.marking.contract.AgentOrgDto;
import ru.ofd.marking.domain.TradePointKey;
import ru.ofd.marking.domain.entity.Kkt;
import ru.ofd.marking.domain.entity.TradePoint;
import ru.ofd.marking.domain.repo.KktRepository;
import ru.ofd.marking.domain.repo.TradePointRepository;
import ru.ofd.marking.ofd.dto.OfdReceiptDto;
import ru.ofd.marking.service.LegalEntitiesService;
import ru.ofd.marking.service.OrgNameRegistry;
import ru.ofd.marking.service.ReceiptIngestService;

/** GET /api/legal-entities: подпись «Название (ИНН)», название из ОФД (тег 1048) и справочника, без выдумок. */
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:legalent;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"
})
class LegalEntitiesApiTest extends IntegrationTestBase {

    @Autowired TestRestTemplate rest;
    @Autowired ReceiptIngestService ingest;
    @Autowired TradePointRepository points;
    @Autowired KktRepository kkts;
    @Autowired OrgNameRegistry orgNames;

    @Test
    void optionLabelFormatsNameAndFallsBackToInn() {
        assertThat(LegalEntitiesService.optionLabel("631227730400", "ИП Яковлев"))
                .isEqualTo("ИП Яковлев (631227730400)");
        assertThat(LegalEntitiesService.optionLabel("631227730400", null)).isEqualTo("631227730400");
        assertThat(LegalEntitiesService.optionLabel("631227730400", "ИНН 631227730400")).isEqualTo("631227730400");
        assertThat(LegalEntitiesService.optionLabel("631227730400", "ИП Яковлев (631227730400)"))
                .isEqualTo("ИП Яковлев (631227730400)");
    }

    @Test
    void listUsesDirectoryNameUntilOfdUserTagArrivesThenPrefersReceiptName() {
        // ИНН из справочника известных юрлиц появляется, как только есть касса/чек с этим ИНН
        kkt("0000000000000701", "631227730400");
        Map<String, Object> yakovlev = byInn("631227730400");
        assertThat(yakovlev.get("name")).isEqualTo("ИП Яковлев");
        assertThat(yakovlev.get("label")).isEqualTo("ИП Яковлев (631227730400)");

        // неизвестный ИНН без названия — в списке только ИНН
        Kkt k = kkt("0000000000000702", "990000000099");
        receipt(k, "990000000099", null);
        Map<String, Object> unknown = byInn("990000000099");
        assertThat(unknown.get("name")).isNull();
        assertThat(unknown.get("label")).isEqualTo("990000000099");

        // тег 1048 из чека запоминается и важнее справочника
        receipt(kkt("0000000000000703", "631227730400"), "631227730400", "ИП Яковлев А.С.");
        assertThat(byInn("631227730400").get("label")).isEqualTo("ИП Яковлев А.С. (631227730400)");
        assertThat(orgNames.name("631227730400")).isEqualTo("ИП Яковлев А.С.");
        assertThat(orgNames.name("990000000099")).isNull();
    }

    @Test
    void rememberFromAgentStatusDoesNotInventNames() {
        orgNames.rememberAll(List.of(new AgentOrgDto("631815489140", "")));
        assertThat(orgNames.name("631815489140")).isNull();
        orgNames.rememberAll(List.of(new AgentOrgDto("631815489140", "ИП Малиновский")));
        assertThat(orgNames.name("631815489140")).isEqualTo("ИП Малиновский");
    }

    Map<String, Object> byInn(String inn) {
        List<Map<String, Object>> rows = rest.exchange("/api/legal-entities", HttpMethod.GET, null,
                new ParameterizedTypeReference<List<Map<String, Object>>>() {}).getBody();
        assertThat(rows).isNotNull();
        return rows.stream().filter(r -> inn.equals(r.get("inn"))).findFirst()
                .orElseThrow(() -> new AssertionError("нет ИНН " + inn + " в " + rows));
    }

    Kkt kkt(String reg, String inn) {
        TradePoint tp = new TradePoint();
        tp.setKeyHash(TradePointKey.hash("legal-ent-" + reg, ""));
        tp.setAddress("Самара");
        tp.setPlace("");
        tp.setDisplayName("Самара");
        tp = points.save(tp);
        Kkt k = new Kkt();
        k.setRegNumber(reg);
        k.setTradePoint(tp);
        k.setInn(inn);
        return kkts.save(k);
    }

    int seq;

    void receipt(Kkt kkt, String inn, String user) {
        OfdReceiptDto d = new OfdReceiptDto();
        d.setDocRawId("le-" + kkt.getRegNumber() + "-" + (++seq));
        d.setUserInn(inn);
        d.setUser(user);
        d.setKktRegNumber(kkt.getRegNumber());
        d.setFnNumber("99980000" + kkt.getRegNumber().substring(13));
        d.setDocNumber((long) (200 + seq));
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
}