package ru.ofd.marking.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import ru.ofd.marking.IntegrationTestBase;
import ru.ofd.marking.domain.TradePointKey;
import ru.ofd.marking.domain.entity.Kkt;
import ru.ofd.marking.domain.entity.Receipt;
import ru.ofd.marking.domain.entity.TradePoint;
import ru.ofd.marking.domain.repo.KktRepository;
import ru.ofd.marking.domain.repo.ReceiptRepository;
import ru.ofd.marking.domain.repo.TradePointRepository;

@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:receipt-retention;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "central.receipt-retention-days=90"
})
class ReceiptRetentionServiceTest extends IntegrationTestBase {

    @Autowired ReceiptRetentionService retention;
    @Autowired ReceiptRepository receipts;
    @Autowired TradePointRepository tradePoints;
    @Autowired KktRepository kkts;
    @Autowired JdbcTemplate jdbc;

    @Test
    void purgesOnlyReceiptsOlderThanConfiguredDays() {
        TradePoint tp = new TradePoint();
        tp.setKeyHash(TradePointKey.hash("Retention", "Самара"));
        tp.setAddress("Самара, Retention");
        tp.setPlace("магазин");
        tp.setDisplayName("Самара, Retention");
        tp = tradePoints.save(tp);
        Kkt kkt = new Kkt();
        kkt.setRegNumber("0000000000000090");
        kkt.setTradePoint(tp);
        kkt.setInn("631227730400");
        kkt.setLastSeenAt(Instant.now());
        kkt = kkts.save(kkt);

        persist(kkt, tp, "old-90", Instant.now().minus(91, ChronoUnit.DAYS));
        persist(kkt, tp, "fresh-90", Instant.now().minus(10, ChronoUnit.DAYS));

        assertThat(retention.countOlderThanDays(90)).isEqualTo(1);
        assertThat(retention.purgeOlderThanDays(0)).isZero();
        assertThat(retention.purgeOlderThanDays(90)).isEqualTo(1);
        assertThat(receipts.findByOfdRawId("old-90")).isEmpty();
        assertThat(receipts.findByOfdRawId("fresh-90")).isPresent();
        assertThat(jdbc.queryForObject("select count(*) from receipt", Integer.class)).isEqualTo(1);
    }

    private void persist(Kkt kkt, TradePoint tp, String raw, Instant when) {
        Receipt r = new Receipt();
        r.setOfdRawId(raw);
        r.setDocTag(3);
        r.setKktRegNumber(kkt.getRegNumber());
        r.setTradePoint(tp);
        r.setUserInn("631227730400");
        r.setDocDateTime(when);
        r.setTotalSumKopecks(100);
        r.setHasMarkedGoods(false);
        receipts.save(r);
    }
}
