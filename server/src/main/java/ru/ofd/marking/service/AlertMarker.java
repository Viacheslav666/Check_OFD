package ru.ofd.marking.service;

import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.ofd.marking.domain.entity.AlertState;
import ru.ofd.marking.domain.repo.AlertStateRepository;

@Service
public class AlertMarker {

    public static final String IMMEDIATE = "IMMEDIATE_TARA";

    private final AlertStateRepository repo;

    public AlertMarker(AlertStateRepository repo) {
        this.repo = repo;
    }

    @Transactional(readOnly = true)
    public boolean alreadySent(long receiptId) {
        return repo.existsByReceiptIdAndAlertKind(receiptId, IMMEDIATE);
    }

    @Transactional
    public void markSent(long receiptId) {
        if (alreadySent(receiptId)) {
            return;
        }
        AlertState row = new AlertState();
        row.setReceiptId(receiptId);
        row.setAlertKind(IMMEDIATE);
        row.setSentAt(Instant.now());
        repo.save(row);
    }
}
