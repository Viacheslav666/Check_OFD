package ru.ofd.marking.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.ofd.marking.config.CentralProperties;
import ru.ofd.marking.domain.repo.ReceiptRepository;

/**
 * Удаляет из центра чеки старше срока хранения (по {@code doc_date_time}).
 * Связанные позиции и расчёт тары уходят каскадом. 0 дней — очистка выключена.
 */
@Service
public class ReceiptRetentionService {
    private static final Logger log = LoggerFactory.getLogger(ReceiptRetentionService.class);

    private final ReceiptRepository receipts;
    private final CentralProperties props;

    public ReceiptRetentionService(ReceiptRepository receipts, CentralProperties props) {
        this.receipts = receipts;
        this.props = props;
    }

    @Scheduled(cron = "${central.receipt-retention-cron:0 0 3 * * *}")
    public void scheduled() {
        int days = props.getReceiptRetentionDays();
        if (days <= 0) {
            return;
        }
        int deleted = purgeOlderThanDays(days);
        if (deleted > 0) {
            log.info("Очистка чеков центра: удалено {} старше {} дней", deleted, days);
        }
    }

    @Transactional
    public int purgeOlderThanDays(int days) {
        if (days <= 0) {
            return 0;
        }
        Instant border = Instant.now().minus(days, ChronoUnit.DAYS);
        return (int) receipts.deleteByDocDateTimeBefore(border);
    }

    /** Сколько чеков попало бы под очистку (без удаления). */
    @Transactional(readOnly = true)
    public long countOlderThanDays(int days) {
        if (days <= 0) {
            return 0;
        }
        return receipts.countByDocDateTimeBefore(Instant.now().minus(days, ChronoUnit.DAYS));
    }
}
