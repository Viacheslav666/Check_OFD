package ru.ofd.marking.service;

import org.springframework.beans.factory.ObjectProvider;
import ru.ofd.marking.supervisors.SupervisorNotifier;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.ofd.marking.bus.OfdEventBus;
import ru.ofd.marking.bus.OfdTopics;
import ru.ofd.marking.config.CentralProperties;
import ru.ofd.marking.domain.entity.Receipt;
import ru.ofd.marking.domain.entity.ReceiptItem;
import ru.ofd.marking.domain.entity.ReceiptTara;
import ru.ofd.marking.domain.repo.ReceiptRepository;
import ru.ofd.marking.domain.repo.ReceiptTaraRepository;
import ru.ofd.marking.domain.tara.NameNorm;
import ru.ofd.marking.domain.tara.PetNames;
import ru.ofd.marking.domain.tara.TaraClass;
import ru.ofd.marking.domain.tara.TaraOutcome;
import ru.ofd.marking.notify.MatrixSender;
import ru.ofd.marking.notify.MatrixTexts;
import ru.ofd.marking.security.SecretStore;

@Service
public class TaraService {

    private static final Logger log = LoggerFactory.getLogger(TaraService.class);

    private final TaraEngine engine;
    private final ReceiptTaraRepository taraRepository;
    private final ReceiptRepository receiptRepository;
    private final SettingsService settings;
    private final PostCommit postCommit;
    private final OfdEventBus bus;
    private final MatrixSender matrix;
    private final SecretStore secrets;
    private final AlertMarker alerts;
    private final ObjectProvider<SupervisorNotifier> notifier;

    private final OrgNameRegistry orgNames;
    private final CentralProperties props;

    public TaraService(TaraEngine engine, ReceiptTaraRepository taraRepository, ReceiptRepository receiptRepository,
                       SettingsService settings, PostCommit postCommit, OfdEventBus bus, MatrixSender matrix,
                       SecretStore secrets, AlertMarker alerts, ObjectProvider<SupervisorNotifier> notifier,
                       OrgNameRegistry orgNames, CentralProperties props) {
        this.orgNames = orgNames;
        this.engine = engine;
        this.taraRepository = taraRepository;
        this.receiptRepository = receiptRepository;
        this.settings = settings;
        this.postCommit = postCommit;
        this.bus = bus;
        this.matrix = matrix;
        this.secrets = secrets;
        this.alerts = alerts;
        this.notifier = notifier;
        this.props = props;
    }

    @Transactional
    public TaraOutcome apply(Receipt receipt, boolean notify) {
        try {
            return applyOnce(receipt, notify);
        } catch (RuntimeException e) {
            log.warn("Тара: чек не классифицирован ({})", e.getClass().getSimpleName());
            return null;
        }
    }

    private TaraOutcome applyOnce(Receipt receipt, boolean notify) {
        receiptRepository.flush();
        TaraOutcome outcome = engine.classify(receipt.getUserInn(), receipt.getItems());
        ReceiptTara row = taraRepository.findById(receipt.getId()).orElseGet(ReceiptTara::new);
        row.setReceiptId(receipt.getId());
        row.setBeerLiters(outcome.beerLiters());
        row.setPetCapacityLiters(outcome.petCapacityLiters());
        row.setPetPieces(outcome.petPieces());
        row.setTaraClass(outcome.taraClass().wire());
        row.setToleranceApplied(outcome.toleranceLiters());
        row.setUnderfill(outcome.underfill());
        row.setComputedAt(Instant.now());
        taraRepository.save(row);
        log.info("Тара: чек {} класс {}", receipt.getOfdRawId(), outcome.taraClass().wire());

        String key = OfdTopics.key(receipt.getOfdRawId(), receipt.getUserInn(), receipt.getFnNumber(), receipt.getDocNumber());
        Map<String, Object> receiptBody = receiptBody(receipt);
        Map<String, Object> taraBody = taraBody(receipt, outcome);
        // central.matrix-tara-alerts=false: срочные алерты по расхождениям тары в Matrix не шлются.
        boolean immediate = notify && props.isMatrixTaraAlerts()
                && outcome.immediate(settings.decimal("tara_alert_liters", "10"))
                && !alerts.alreadySent(receipt.getId());
        String immediateText = immediate ? immediateText(receipt, outcome) : null;
        long receiptId = receipt.getId();
        Long tradePointId = receipt.getTradePoint() == null ? null : receipt.getTradePoint().getId();
        boolean markingEvent = !receipt.isHasMarkedGoods() || receipt.getItems().stream()
                .anyMatch(i -> i.getSubjectType() != null && (i.getSubjectType() == 30 || i.getSubjectType() == 32));
        postCommit.run(() -> {
            bus.publish(OfdTopics.RECEIPTS, key, receiptBody);
            if (outcome.taraClass() != TaraClass.NONE) {
                bus.publish(OfdTopics.TARA, key, taraBody);
            }
            if (markingEvent) {
                bus.publish(OfdTopics.MARKING, key, markingBody(receipt));
            }
            if (immediateText != null && sendImmediateFor(tradePointId, immediateText, receiptId)) {
                alerts.markSent(receiptId);
            }
        });
        return outcome;
    }

    /** Пересчёт прошлых чеков после правки справочника. Немедленные алерты повторно не шлются. */
    @Transactional
    public int recomputeAll() {
        int page = 0;
        int done = 0;
        while (true) {
            var batch = receiptRepository.findAll(PageRequest.of(page, 200));
            if (batch.isEmpty()) {
                break;
            }
            for (Receipt receipt : batch.getContent()) {
                receipt.getItems().size();
                apply(receipt, false);
                done++;
            }
            if (!batch.hasNext()) {
                break;
            }
            page++;
        }
        log.info("Тара: пересчитано чеков {}", done);
        return done;
    }

    /** Срочный алерт по точке: в личку её супервайзеру или в общий чат (см. {@link SupervisorNotifier}). */
    public boolean sendImmediateFor(Long tradePointId, String text, long receiptId) {
        SupervisorNotifier n = notifier.getIfAvailable();
        if (n == null) {
            return sendImmediate(text);
        }
        return n.immediate(tradePointId, text, "receipt:" + receiptId);
    }

    public boolean sendImmediate(String text) {
        if (!settings.flag("matrix_enabled", false)) {
            return false;
        }
        String token = secrets.get(SecretStore.MATRIX_TOKEN);
        return matrix.send(settings.get("matrix_homeserver", ""), settings.get("matrix_room_id", ""), token, text);
    }

    private String immediateText(Receipt receipt, TaraOutcome outcome) {
        ZoneId zone = zone();
        StringBuilder positions = new StringBuilder();
        for (ReceiptItem item : receipt.getItems()) {
            String name = NameNorm.normalize(item.getName());
            if (PetNames.isPet(name)) {
                positions.append(item.getName()).append(" × ").append(item.getQuantity()).append('\n');
            }
        }
        String point = receipt.getTradePoint() == null ? "" : receipt.getTradePoint().getDisplayName();
        return MatrixTexts.immediate(MatrixTexts.formatWhen(receipt.getDocDateTime(), zone), point,
                receipt.getDocNumber(), outcome.taraClass().wire(), outcome.beerLiters(),
                outcome.petCapacityLiters(), positions.toString());
    }

    private ZoneId zone() {
        try {
            return ZoneId.of(settings.get("matrix_zone", "Europe/Samara"));
        } catch (Exception e) {
            return ZoneId.of("Europe/Samara");
        }
    }

    private Map<String, Object> receiptBody(Receipt receipt) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (ReceiptItem item : receipt.getItems()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", item.getName());
            row.put("priceKopecks", item.getPriceKopecks());
            row.put("quantity", item.getQuantity());
            row.put("totalKopecks", item.getTotalKopecks());
            row.put("subjectType", item.getSubjectType());
            row.put("marked", item.isMarked());
            row.put("productCode", item.getProductCodeJson());
            items.add(row);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("rawId", receipt.getOfdRawId());
        body.put("inn", receipt.getUserInn());
        body.put("orgName", orgNames.name(receipt.getUserInn()));
        body.put("fn", receipt.getFnNumber());
        body.put("docNumber", receipt.getDocNumber());
        body.put("kktRegNumber", receipt.getKktRegNumber());
        body.put("tradePoint", receipt.getTradePoint() == null ? null : receipt.getTradePoint().getDisplayName());
        body.put("docDateTime", receipt.getDocDateTime());
        body.put("cDateUtc", receipt.getCDateUtc());
        body.put("ofdLagSeconds", receipt.getOfdLagSeconds());
        body.put("totalSumKopecks", receipt.getTotalSumKopecks());
        body.put("operationType", receipt.getOperationType());
        body.put("hasMarkedGoods", receipt.isHasMarkedGoods());
        body.put("items", items);
        return body;
    }

    private Map<String, Object> taraBody(Receipt receipt, TaraOutcome outcome) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("rawId", receipt.getOfdRawId());
        body.put("inn", receipt.getUserInn());
        body.put("orgName", orgNames.name(receipt.getUserInn()));
        body.put("fn", receipt.getFnNumber());
        body.put("docNumber", receipt.getDocNumber());
        body.put("class", outcome.taraClass().wire());
        body.put("beerLiters", outcome.beerLiters());
        body.put("petCapacityLiters", outcome.petCapacityLiters());
        body.put("petPieces", outcome.petPieces());
        body.put("toleranceLiters", outcome.toleranceLiters());
        body.put("underfill", outcome.underfill());
        return body;
    }

    private Map<String, Object> markingBody(Receipt receipt) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("rawId", receipt.getOfdRawId());
        body.put("inn", receipt.getUserInn());
        body.put("orgName", orgNames.name(receipt.getUserInn()));
        body.put("fn", receipt.getFnNumber());
        body.put("docNumber", receipt.getDocNumber());
        body.put("hasMarkedGoods", receipt.isHasMarkedGoods());
        List<Integer> quality = new ArrayList<>();
        for (ReceiptItem item : receipt.getItems()) {
            if (item.getSubjectType() != null && (item.getSubjectType() == 30 || item.getSubjectType() == 32)) {
                quality.add(item.getSubjectType());
            }
        }
        body.put("subjectTypes30or32", quality);
        return body;
    }

    public BigDecimal alertLiters() {
        return settings.decimal("tara_alert_liters", "10");
    }
}
