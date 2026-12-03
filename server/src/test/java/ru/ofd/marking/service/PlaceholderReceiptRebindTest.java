package ru.ofd.marking.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import ru.ofd.marking.IntegrationTestBase;
import ru.ofd.marking.domain.entity.Kkt;
import ru.ofd.marking.domain.entity.Receipt;
import ru.ofd.marking.domain.entity.TradePoint;
import ru.ofd.marking.domain.repo.KktRepository;
import ru.ofd.marking.domain.repo.ReceiptRepository;
import ru.ofd.marking.ofd.dto.OfdKktDto;
import ru.ofd.marking.ofd.dto.OfdReceiptDto;

/**
 * Cheki uspeli zapisatsya na zaglushku, potomu chto spravochnik kass prishyol pozzhe.
 * Kogda u KKT poyavlyaetsya nastoyashchiy adres (opros ili ruchnaya privyazka ZN), cheki pereezzhayut.
 */
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:rebindtp;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"
})
class PlaceholderReceiptRebindTest extends IntegrationTestBase {

    static final String INN = "631815489140";
    static final String RNM = "0009647606024436";
    static final String SERIAL = "00109326224137";

    @Autowired TradePointService tradePoints;
    @Autowired ReceiptIngestService ingest;
    @Autowired PlaceholderReceiptRebindService rebind;
    @Autowired ReceiptRepository receipts;
    @Autowired KktRepository kkts;
    @Autowired TestRestTemplate rest;

    int seq;

    @Test
    void receiptsArrivedBeforeKktCatalogAreMovedOnUpsert() {
        Kkt placeholder = tradePoints.upsertKkt(
                dto(RNM, SERIAL, PlaceholderReceiptRebindService.placeholderAddress("1C-TEST")),
                null, INN);
        assertThat(PlaceholderReceiptRebindService.isPlaceholder(placeholder.getTradePoint())).isTrue();
        receipt(placeholder, "early-1");
        receipt(placeholder, "early-2");
        assertThat(receiptsOn(placeholder.getTradePoint().getId())).isEqualTo(2);

        Kkt real = tradePoints.upsertKkt(dto(RNM, SERIAL, "s.Kurumoch prospect Lenina 20", "magazin"), null, INN);
        assertThat(PlaceholderReceiptRebindService.isPlaceholder(real.getTradePoint())).isFalse();
        assertThat(real.getTradePoint().getId()).isNotEqualTo(placeholder.getTradePoint().getId());
        assertThat(receiptsOn(placeholder.getTradePoint().getId())).isZero();
        assertThat(receiptsOn(real.getTradePoint().getId())).isEqualTo(2);
        assertThat(receipts.findAll().stream().filter(r -> RNM.equals(r.getKktRegNumber()))).allMatch(r -> r.getTradePoint().getId().equals(real.getTradePoint().getId()));

        assertThat(rebind.rebindAll()).isZero();
        assertThat(rebind.rebindForKkt(RNM, real.getTradePoint().getId())).isZero();
    }

    @Test
    void doesNotMoveOntoAnotherPlaceholder() {
        Kkt first = tradePoints.upsertKkt(
                dto("0005548335031621", "SN-KROTOVKA", PlaceholderReceiptRebindService.placeholderAddress("A")),
                null, INN);
        receipt(first, "stay-1");
        Long placeholderId = first.getTradePoint().getId();

        Kkt stillUnknown = tradePoints.upsertKkt(
                dto("0005548335031621", "SN-KROTOVKA", PlaceholderReceiptRebindService.placeholderAddress("B")),
                null, INN);
        assertThat(PlaceholderReceiptRebindService.isPlaceholder(stillUnknown.getTradePoint())).isTrue();
        assertThat(receiptsOn(placeholderId)).isEqualTo(1);
        assertThat(rebind.rebindAll()).isZero();
    }

    @Test
    void manualSerialBindingMovesPlaceholderReceipts() {
        Kkt k = tradePoints.upsertKkt(
                dto("0005548438017281", "SN-GLINKA", PlaceholderReceiptRebindService.placeholderAddress("1C-TEST")),
                null, INN);
        receipt(k, "manual-1");
        Long placeholderId = k.getTradePoint().getId();

        Map<String, Object> created = rest.exchange("/api/trade-points", HttpMethod.POST, json(Map.of(
                "name", "Krasnaya Glinka", "address", "Krasnaya Glinka kvartal 1 dom 6",
                "inn", INN, "serials", List.of("SN-GLINKA"))),
                new ParameterizedTypeReference<Map<String, Object>>() {}).getBody();
        assertThat(created).isNotNull();
        Long manualId = ((Number) created.get("tradePointId")).longValue();

        assertThat(receiptsOn(placeholderId)).isZero();
        assertThat(receiptsOn(manualId)).isEqualTo(1);
        Kkt rebound = kkts.findByRegNumber("0005548438017281").orElseThrow();
        assertThat(rebound.getTradePoint().getId()).isEqualTo(manualId);
    }

    @Test
    void rebindAllMovesLeftoversWhenCatalogAlreadyUpdated() {
        Kkt placeholder = tradePoints.upsertKkt(
                dto("0006746301036783", "SN-CHAP", PlaceholderReceiptRebindService.placeholderAddress("1C-TEST")),
                null, INN);
        receipt(placeholder, "late-catalog-1");
        Long placeholderId = placeholder.getTradePoint().getId();
        TradePoint placeholderTp = placeholder.getTradePoint();

        Kkt real = tradePoints.upsertKkt(
                dto("0006746301036783", "SN-CHAP", "g. Chapaevsk, ul. Lenina, d. 55", "magazin"),
                null, INN);
        // upsert already moved receipts; put them back to simulate the stand (kkt updated, receipts not)
        List<Receipt> moved = receipts.findAll().stream()
                .filter(r -> "0006746301036783".equals(r.getKktRegNumber()))
                .toList();
        moved.forEach(r -> r.setTradePoint(placeholderTp));
        receipts.saveAll(moved);
        receipts.flush();
        assertThat(receiptsOn(placeholderId)).isEqualTo(1);

        assertThat(rebind.rebindAll()).isEqualTo(1);
        assertThat(receiptsOn(placeholderId)).isZero();
        assertThat(receiptsOn(real.getTradePoint().getId())).isEqualTo(1);
        assertThat(rebind.rebindAll()).isZero();
    }

    OfdKktDto dto(String reg, String serial, String address) {
        return dto(reg, serial, address, "");
    }

    OfdKktDto dto(String reg, String serial, String address, String place) {
        OfdKktDto d = new OfdKktDto();
        d.setId("ofd-" + reg);
        d.setKktRegId(reg);
        d.setKktName("Kassa " + reg);
        d.setSerialNumber(serial);
        d.setFnNumber("7380" + reg.substring(reg.length() - 9));
        d.setFiscalAddress(address);
        d.setFiscalPlace(place);
        return d;
    }

    void receipt(Kkt kkt, String rawId) {
        OfdReceiptDto d = new OfdReceiptDto();
        d.setDocRawId(rawId);
        d.setUserInn(INN);
        d.setKktRegNumber(kkt.getRegNumber());
        d.setFnNumber(kkt.getFnNumber());
        d.setDocNumber((long) (40000 + (++seq)));
        d.setDocDateTime("2026-12-01T12:00:00");
        d.setCDateUtc("2026-12-01T08:00:30");
        d.setOperationType("Income");
        d.setTotalSumm(10000L);
        OfdReceiptDto.OfdItemDto i = new OfdReceiptDto.OfdItemDto();
        i.setName("Pivo");
        i.setPrice(10000L);
        i.setQuantity(1d);
        i.setTotal(10000L);
        d.setItems(List.of(i));
        assertThat(ingest.ingest(d, kkt, null)).isTrue();
    }

    long receiptsOn(Long tradePointId) {
        return receipts.findAll().stream().filter(r -> tradePointId.equals(r.getTradePoint().getId())).count();
    }

    static HttpEntity<Object> json(Object body) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        return new HttpEntity<>(body, h);
    }
}