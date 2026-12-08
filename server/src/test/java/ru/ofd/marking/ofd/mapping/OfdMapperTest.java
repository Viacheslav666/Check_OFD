package ru.ofd.marking.ofd.mapping;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.ofd.marking.contract.OfdTime;
import ru.ofd.marking.domain.ProductGroup;
import ru.ofd.marking.domain.entity.Receipt;
import ru.ofd.marking.domain.entity.TradePoint;
import ru.ofd.marking.ofd.dto.OfdReceiptDto;
import ru.ofd.marking.service.NomenclatureClassifier;

@ExtendWith(MockitoExtension.class)
class OfdMapperTest {

    @Mock NomenclatureClassifier classifier;
    OfdMapper mapper;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.lenient().when(classifier.classify(anyString())).thenReturn(ProductGroup.OTHER);
        mapper = new OfdMapper(new ObjectMapper(), classifier);
    }

    @Test
    void mapsMarkedReceiptFromFfd12Sample() {
        OfdReceiptDto dto = new OfdReceiptDto();
        dto.setId("ee19889a-11b4-428d-83be-3dc9065dc28c");
        dto.setTag(3);
        dto.setDocDateTime("2022-10-01T11:16:00");
        dto.setCDateUtc("2022-10-01T08:16:08");
        dto.setKktRegNumber("0005956962031875");
        dto.setTotalSumm(923900L);
        OfdReceiptDto.OfdItemDto marked = new OfdReceiptDto.OfdItemDto();
        marked.setName("ботинки");
        marked.setSubjectType(33);
        marked.setProductCode(Map.of("Code_GS_1M", "0104660184311215215osnRMP5"));
        marked.setPrice(799000L);
        marked.setQuantity(1.0);
        marked.setTotal(799000L);
        OfdReceiptDto.OfdItemDto plain = new OfdReceiptDto.OfdItemDto();
        plain.setName("носки");
        plain.setSubjectType(1);
        plain.setProductCode(Map.of());
        dto.setItems(List.of(marked, plain));

        TradePoint tp = new TradePoint();
        tp.setId(1L);
        Receipt r = mapper.toReceipt(dto, tp);

        assertTrue(r.isHasMarkedGoods());
        assertEquals(2, r.getItems().size());
        assertTrue(r.getItems().get(0).isMarked());
        assertFalse(r.getItems().get(1).isMarked());
    }

    @Test
    void accepts12DigitInn() {
        OfdReceiptDto dto = new OfdReceiptDto();
        dto.setId("x");
        dto.setUserInn("123456789012");
        dto.setDocDateTime("2026-01-01T10:00:00");
        dto.setItems(List.of());
        Receipt r = mapper.toReceipt(dto, new TradePoint());
        assertEquals("123456789012", r.getUserInn());
    }

    @Test
    void naiveDocDateIsSamaraAndCDateIsMoscow() {
        Receipt r = map("2026-12-07T12:29:00", "2026-12-07T11:30:00", null, null);
        assertEquals(Instant.parse("2026-12-07T08:29:00Z"), r.getDocDateTime());
        assertEquals(Instant.parse("2026-12-07T08:30:00Z"), r.getCDateUtc());
        assertEquals(60L, r.getOfdLagSeconds());

        Receipt sameWall = map("2026-12-07T12:29:00", "2026-12-07T12:28:00", null, null);
        assertEquals(Instant.parse("2026-12-07T09:28:00Z"), sameWall.getCDateUtc());
        assertEquals(3540L, sameWall.getOfdLagSeconds());
    }

    @Test
    void oldAgentNaiveAndZuluBecomeTheSameInstant() {
        Receipt naive = map("2026-12-07T12:29:00", "2026-12-07T11:30:00", "2.2.0", null);
        Receipt zulu = map("2026-12-07T12:29:00Z", "2026-12-07T11:30:00Z", "2.2.0", null);
        assertEquals(Instant.parse("2026-12-07T08:29:00Z"), naive.getDocDateTime());
        assertEquals(naive.getDocDateTime(), zulu.getDocDateTime());
        assertEquals(Instant.parse("2026-12-07T08:30:00Z"), naive.getCDateUtc());
        assertEquals(naive.getCDateUtc(), zulu.getCDateUtc());
        assertEquals(60L, naive.getOfdLagSeconds());
        assertEquals(60L, zulu.getOfdLagSeconds());
    }

    @Test
    void newAgentInstantIsNotShiftedAgain() {
        Receipt offset = map("2026-12-07T12:29:00+04:00", "2026-12-07T11:30:00+03:00",
                OfdTime.ZONED_AGENT_VERSION, OfdTime.TIME_MODEL);
        assertEquals(Instant.parse("2026-12-07T08:29:00Z"), offset.getDocDateTime());
        assertEquals(Instant.parse("2026-12-07T08:30:00Z"), offset.getCDateUtc());
        assertEquals(60L, offset.getOfdLagSeconds());

        Receipt zulu = map("2026-12-07T08:29:00Z", "2026-12-07T08:30:00Z",
                OfdTime.ZONED_AGENT_VERSION, OfdTime.TIME_MODEL);
        assertEquals(offset.getDocDateTime(), zulu.getDocDateTime());
        assertEquals(offset.getCDateUtc(), zulu.getCDateUtc());

        Receipt unknown = map("2026-12-07T08:29:00Z", "2026-12-07T08:30:00Z", null, null);
        assertEquals(Instant.parse("2026-12-07T08:29:00Z"), unknown.getDocDateTime());
        assertEquals(60L, unknown.getOfdLagSeconds());
    }

    private Receipt map(String doc, String cdate, String version, String timeModel) {
        OfdReceiptDto dto = new OfdReceiptDto();
        dto.setId("time-" + doc);
        dto.setDocDateTime(doc);
        dto.setCDateUtc(cdate);
        dto.setItems(List.of());
        return mapper.toReceipt(dto, new TradePoint(), version, timeModel);
    }
}
