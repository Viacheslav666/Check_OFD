package ru.ofd.marking.domain.repo;

import java.time.LocalDate;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.ofd.marking.domain.entity.TradePointStatus;
import ru.ofd.marking.domain.entity.TradePointStatus.Kind;

public interface TradePointStatusRepository extends JpaRepository<TradePointStatus, Long> {

    List<TradePointStatus> findByTradePoint_IdOrderByDateFromDescIdDesc(Long tradePointId);

    List<TradePointStatus> findAllByOrderByDateFromDescIdDesc();

    @Query("""
            select s from TradePointStatus s
            where s.status in :kinds
              and s.dateFrom <= :today
              and (s.dateTo is null or s.dateTo > :today)
            """)
    List<TradePointStatus> findActive(@Param("kinds") List<Kind> kinds, @Param("today") LocalDate today);
}
