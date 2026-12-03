package ru.ofd.marking.domain.repo;

import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.ofd.marking.domain.entity.ReceiptTara;

public interface ReceiptTaraRepository extends JpaRepository<ReceiptTara, Long> {

    @Query("""
            select r.id, r.docDateTime, r.tradePoint.displayName, r.docNumber, r.userInn,
                   t.beerLiters, t.petCapacityLiters, t.taraClass, r.hasMarkedGoods, r.operationType,
                   r.tradePoint.id, t.petPieces
            from Receipt r, ReceiptTara t
            where r.id = t.receiptId
              and r.docDateTime >= :from and r.docDateTime < :to
            """)
    List<Object[]> window(@Param("from") Instant from, @Param("to") Instant to);

    @Query("""
            select distinct r.id, r.docDateTime, r.tradePoint.displayName, r.docNumber, r.userInn,
                   t.beerLiters, t.petCapacityLiters, t.taraClass, r.hasMarkedGoods, r.operationType,
                   r.tradePoint.id, t.petPieces
            from Receipt r, ReceiptTara t, ReceiptItem i
            where r.id = t.receiptId
              and i.receipt = r
              and i.marked = false
              and i.nameNorm = :itemNorm
              and r.docDateTime >= :from and r.docDateTime < :to
            """)
    List<Object[]> windowUnmarkedItem(@Param("from") Instant from, @Param("to") Instant to,
                                      @Param("itemNorm") String itemNorm);

    @Query("""
            select r.userInn, count(r), sum(case when r.hasMarkedGoods then 1 else 0 end)
            from Receipt r
            where r.docDateTime >= :from and r.docDateTime < :to
            group by r.userInn
            """)
    List<Object[]> markingByInn(@Param("from") Instant from, @Param("to") Instant to);

    @Query("""
            select r.tradePoint.id, r.tradePoint.displayName, count(r),
                   sum(case when r.hasMarkedGoods then 1 else 0 end)
            from Receipt r
            where r.docDateTime >= :from and r.docDateTime < :to
            group by r.tradePoint.id, r.tradePoint.displayName
            """)
    List<Object[]> markingByPoint(@Param("from") Instant from, @Param("to") Instant to);
}
