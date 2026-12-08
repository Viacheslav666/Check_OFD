package ru.ofd.marking.ofd.mapping;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import ru.ofd.marking.config.OfdTimeProperties;
import ru.ofd.marking.contract.OfdLag;
import ru.ofd.marking.contract.OfdTime;
import ru.ofd.marking.domain.MarkingDetector;
import ru.ofd.marking.domain.ProductGroup;
import ru.ofd.marking.domain.entity.Receipt;
import ru.ofd.marking.domain.entity.ReceiptItem;
import ru.ofd.marking.domain.entity.TradePoint;
import ru.ofd.marking.ofd.dto.OfdReceiptDto;
import ru.ofd.marking.service.NomenclatureClassifier;

/**
 * Единственный слой, где «сырые» поля ОФД становятся доменом.
 * Assumptions (Q1–Q4) не протекают наружу.
 */
@Component
public class OfdMapper {

    private final ObjectMapper objectMapper;
    private final NomenclatureClassifier classifier;
    private final OfdTimeProperties times;

    @Autowired
    public OfdMapper(ObjectMapper objectMapper, NomenclatureClassifier classifier, OfdTimeProperties times) {
        this.objectMapper = objectMapper;
        this.classifier = classifier;
        this.times = times == null ? new OfdTimeProperties() : times;
    }

    /** Тесты: пояса по умолчанию Europe/Samara и Europe/Moscow. */
    public OfdMapper(ObjectMapper objectMapper, NomenclatureClassifier classifier) {
        this(objectMapper, classifier, new OfdTimeProperties());
    }

    public Receipt toReceipt(OfdReceiptDto dto, TradePoint tradePoint) {
        return toReceipt(dto, tradePoint, null, null);
    }

    /**
     * @param agentVersion версия агента из статуса или страницы чеков; {@code null} — источник неизвестен
     * @param timeModel    {@link OfdTime#TIME_MODEL} у нового агента, иначе {@code null}
     */
    public Receipt toReceipt(OfdReceiptDto dto, TradePoint tradePoint, String agentVersion, String timeModel) {
        Receipt r = new Receipt();
        String rawId = firstNonBlank(dto.getDocRawId(), dto.getId());
        r.setOfdRawId(rawId);
        r.setDocTag(dto.getTag() == null ? 3 : dto.getTag());
        r.setBso(Boolean.TRUE.equals(dto.getIsBso()));
        r.setCorrection(Boolean.TRUE.equals(dto.getIsCorrection()));
        r.setOperationType(dto.getOperationType());
        r.setUserInn(trimInn(dto.getUserInn()));
        r.setKktRegNumber(dto.getKktRegNumber());
        r.setTradePoint(tradePoint);
        r.setFnNumber(dto.getFnNumber());
        r.setDocNumber(dto.getDocNumber());
        r.setDocShiftNumber(dto.getDocShiftNumber());
        r.setReceiptNumber(dto.getReceiptNumber());
        String inn = trimInn(dto.getUserInn());
        ZoneId kktZone = times.kktZone(inn);
        ZoneId cdateZone = times.cdateZone(inn);
        r.setDocDateTime(orEpoch(OfdTime.parseReported(dto.getDocDateTime(), kktZone, agentVersion, timeModel)));
        r.setCDateUtc(orEpoch(OfdTime.parseReported(dto.getCDateUtc(), cdateZone, agentVersion, timeModel)));
        r.setOfdLagSeconds(OfdLag.seconds(dto.getCDateUtc(), dto.getDocDateTime(), cdateZone, kktZone,
                agentVersion, timeModel));
        r.setTotalSumKopecks(dto.getTotalSumm() == null ? 0L : dto.getTotalSumm());
        r.setFiscalSign(dto.getDecimalFiscalSign());

        boolean anyMarked = false;
        if (dto.getItems() != null) {
            int line = 1;
            for (OfdReceiptDto.OfdItemDto item : dto.getItems()) {
                ReceiptItem ri = toItem(item, line++);
                r.addItem(ri);
                if (ri.isMarked()) {
                    anyMarked = true;
                }
            }
        }
        r.setHasMarkedGoods(anyMarked);
        return r;
    }

    private ReceiptItem toItem(OfdReceiptDto.OfdItemDto item, int line) {
        ReceiptItem ri = new ReceiptItem();
        ri.setLineNo(line);
        ri.setName(item.getName() == null ? "" : item.getName());
        ri.setPriceKopecks(item.getPrice());
        ri.setQuantity(item.getQuantity() == null ? null : BigDecimal.valueOf(item.getQuantity()));
        ri.setTotalKopecks(item.getTotal());
        ri.setSubjectType(item.getSubjectType());
        ri.setNdsRate(item.getNDS_Rate());
        String pcJson = productCodeJson(item.getProductCode());
        ri.setProductCodeJson(pcJson);
        ri.setMarked(MarkingDetector.isMarked(item.getSubjectType(), pcJson));
        ProductGroup group = classifier.classify(ri.getName());
        ri.setProductGroup(group);
        return ri;
    }

    private String productCodeJson(Map<String, Object> productCode) {
        if (productCode == null || productCode.isEmpty()) {
            return "{}";
        }
        try {
            return objectMapper.writeValueAsString(productCode);
        } catch (Exception e) {
            return "{}";
        }
    }

    private static Instant orEpoch(Instant instant) {
        return instant == null ? Instant.EPOCH : instant;
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) return a.trim();
        if (b != null && !b.isBlank()) return b.trim();
        throw new IllegalArgumentException("Receipt without Id/DocRawId");
    }

    private static String trimInn(String inn) {
        if (inn == null) return null;
        return inn.trim();
    }
}
