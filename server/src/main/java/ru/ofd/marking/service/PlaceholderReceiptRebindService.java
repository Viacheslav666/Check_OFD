package ru.ofd.marking.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import ru.ofd.marking.config.CentralProperties;
import ru.ofd.marking.domain.entity.TradePoint;

/**
 * Переносит чеки с заглушки «Адрес не указан (агент …)» на текущую точку кассы,
 * когда справочник ККТ приходит позже, чем сами чеки.
 * <p>
 * Агрегаты рейтинга, часовой сводки и расхождений тары считаются с {@code receipt.trade_point_id}
 * и отдельной копии точки не хранят — после перепривязки они обновляются сами.
 * Заглушки не удаляются.
 */
@Service
public class PlaceholderReceiptRebindService {

    private static final Logger log = LoggerFactory.getLogger(PlaceholderReceiptRebindService.class);

    /** Как в {@code AgentSyncService.resolveUnknownKkt}. */
    public static final String PLACEHOLDER_PREFIX = "Адрес не указан (агент ";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate txNew;
    private final int batchSize;

    public PlaceholderReceiptRebindService(JdbcTemplate jdbc, PlatformTransactionManager txm,
                                           CentralProperties props) {
        this.jdbc = jdbc;
        this.txNew = new TransactionTemplate(txm);
        this.txNew.setPropagationBehavior(TransactionTemplate.PROPAGATION_REQUIRES_NEW);
        int batch = props.getPlaceholderRebindBatchSize();
        this.batchSize = batch > 0 ? batch : 2000;
    }

    public static String placeholderAddress(String agentName) {
        return PLACEHOLDER_PREFIX + agentName + ")";
    }

    public static boolean isPlaceholder(TradePoint tp) {
        return tp != null && isPlaceholderName(tp.getDisplayName());
    }

    public static boolean isPlaceholderName(String name) {
        return name != null && name.startsWith(PLACEHOLDER_PREFIX);
    }

    /**
     * Чеки этой ККТ, сидящие на заглушке, переносятся на {@code destTradePointId},
     * если сама целевая точка не заглушка. Идемпотентно.
     */
    @Transactional
    public int rebindForKkt(String regNumber, Long destTradePointId) {
        if (regNumber == null || regNumber.isBlank() || destTradePointId == null) {
            return 0;
        }
        if (isPlaceholderName(displayName(destTradePointId))) {
            return 0;
        }
        int n = jdbc.update("""
                UPDATE receipt r
                SET trade_point_id = ?
                WHERE r.kkt_reg_number = ?
                  AND r.trade_point_id <> ?
                  AND EXISTS (
                    SELECT 1 FROM trade_point old
                    WHERE old.id = r.trade_point_id
                      AND old.display_name LIKE ?
                  )
                """, destTradePointId, regNumber.trim(), destTradePointId, PLACEHOLDER_PREFIX + "%");
        if (n > 0) {
            log.info("Перепривязка чеков ККТ {}: {} шт. на точку {}", regNumber, n, destTradePointId);
        }
        return n;
    }

    /**
     * Полный проход по всем кассам, батчами в отдельных транзакциях — без долгой блокировки.
     * Идемпотентно: повторный вызов ничего не меняет.
     */
    public int rebindAll() {
        int total = 0;
        while (true) {
            Integer moved = txNew.execute(status -> rebindBatch());
            if (moved == null || moved == 0) {
                break;
            }
            total += moved;
        }
        if (total > 0) {
            log.info("Перепривязка чеков с заглушек: всего {}", total);
        }
        return total;
    }

    private int rebindBatch() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT r.id AS receipt_id, k.trade_point_id AS dest_id
                FROM receipt r
                JOIN kkt k ON k.reg_number = r.kkt_reg_number
                JOIN trade_point dest ON dest.id = k.trade_point_id
                JOIN trade_point old ON old.id = r.trade_point_id
                WHERE old.display_name LIKE ?
                  AND dest.display_name NOT LIKE ?
                  AND r.trade_point_id <> k.trade_point_id
                LIMIT ?
                """, PLACEHOLDER_PREFIX + "%", PLACEHOLDER_PREFIX + "%", batchSize);
        if (rows.isEmpty()) {
            return 0;
        }
        Map<Long, List<Long>> byDest = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            Long dest = ((Number) row.get("dest_id")).longValue();
            Long id = ((Number) row.get("receipt_id")).longValue();
            byDest.computeIfAbsent(dest, x -> new ArrayList<>()).add(id);
        }
        int moved = 0;
        for (Map.Entry<Long, List<Long>> e : byDest.entrySet()) {
            moved += updateIds(e.getKey(), e.getValue());
        }
        return moved;
    }

    private int updateIds(Long destId, List<Long> ids) {
        String placeholders = String.join(",", ids.stream().map(id -> "?").toList());
        List<Object> args = new ArrayList<>();
        args.add(destId);
        args.addAll(ids);
        return jdbc.update("UPDATE receipt SET trade_point_id = ? WHERE id IN (" + placeholders + ")",
                args.toArray());
    }

    private String displayName(Long tradePointId) {
        List<String> names = jdbc.queryForList("SELECT display_name FROM trade_point WHERE id = ?",
                String.class, tradePointId);
        return names.isEmpty() ? null : names.get(0);
    }
}