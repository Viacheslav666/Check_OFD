package ru.ofd.marking.domain.repo;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import ru.ofd.marking.domain.ProductGroup;
import ru.ofd.marking.domain.entity.Receipt;

/** Агрегаты для рейтинга ТТ. Вид операции отдаётся наружу, отбор продаж — в Java (OperationKinds), как в сводке. */
public interface RatingQueryRepository extends Repository<Receipt, Long> {

    @Query("""
            select r.tradePoint.id, r.userInn, r.operationType, count(r),
                   sum(case when r.hasMarkedGoods then 1 else 0 end), sum(r.totalSumKopecks)
            from Receipt r
            where r.docDateTime >= :from and r.docDateTime < :to
            group by r.tradePoint.id, r.userInn, r.operationType
            """)
    List<Object[]> receipts(@Param("from") Instant from, @Param("to") Instant to);

    @Query("""
            select r.tradePoint.id, r.userInn, r.operationType, i.productGroup, count(i),
                   sum(case when i.marked then 1 else 0 end)
            from ReceiptItem i join i.receipt r
            where r.docDateTime >= :from and r.docDateTime < :to
            group by r.tradePoint.id, r.userInn, r.operationType, i.productGroup
            """)
    List<Object[]> items(@Param("from") Instant from, @Param("to") Instant to);

    @Query("""
            select r.tradePoint.id, r.userInn, r.operationType, t.taraClass, count(r)
            from Receipt r, ReceiptTara t
            where r.id = t.receiptId
              and r.docDateTime >= :from and r.docDateTime < :to
              and t.taraClass in ('pet_over', 'beer_over')
            group by r.tradePoint.id, r.userInn, r.operationType, t.taraClass
            """)
    List<Object[]> taraProblems(@Param("from") Instant from, @Param("to") Instant to);

    /** Чеки с хотя бы одной позицией из указанных групп: всего и из них без единой марки (hasMarkedGoods = false). */
    @Query("""
            select r.tradePoint.id, r.userInn, r.operationType, count(r),
                   sum(case when r.hasMarkedGoods = false then 1 else 0 end)
            from Receipt r
            where r.docDateTime >= :from and r.docDateTime < :to
              and exists (select 1 from ReceiptItem i where i.receipt = r and i.productGroup in :groups)
            group by r.tradePoint.id, r.userInn, r.operationType
            """)
    List<Object[]> markableReceipts(@Param("from") Instant from, @Param("to") Instant to,
                                    @Param("groups") Collection<ProductGroup> groups);

    @Query("""
            select distinct r.tradePoint.id, r.kktRegNumber
            from Receipt r
            where r.docDateTime >= :from and r.docDateTime < :to
            """)
    List<Object[]> kkts(@Param("from") Instant from, @Param("to") Instant to);
}
