package ru.ofd.marking.domain.repo;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.ofd.marking.domain.entity.FnsReceiptError;

public interface FnsReceiptErrorRepository extends JpaRepository<FnsReceiptError, Long> {

    Optional<FnsReceiptError> findByDedupKey(String dedupKey);

    @Query("""
            SELECT e FROM FnsReceiptError e
            WHERE COALESCE(e.docDateTime, e.ofdDateTime, e.collectedAt) >= :from
              AND COALESCE(e.docDateTime, e.ofdDateTime, e.collectedAt) < :to
            ORDER BY COALESCE(e.docDateTime, e.ofdDateTime, e.collectedAt) DESC, e.id DESC
            """)
    List<FnsReceiptError> findInRange(@Param("from") Instant from, @Param("to") Instant to);
}
