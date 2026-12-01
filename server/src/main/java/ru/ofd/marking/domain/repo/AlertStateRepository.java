package ru.ofd.marking.domain.repo;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.ofd.marking.domain.entity.AlertState;

public interface AlertStateRepository extends JpaRepository<AlertState, Long> {
    boolean existsByReceiptIdAndAlertKind(Long receiptId, String alertKind);
}
