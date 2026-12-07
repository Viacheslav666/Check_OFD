package ru.ofd.marking.domain.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import ru.ofd.marking.domain.entity.TradePointStatus.Kind;

class TradePointStatusTest {

    @Test
    void closedWithoutEndStaysActive() {
        LocalDate today = LocalDate.of(2026, 12, 7);
        assertThat(TradePointStatus.activeOn(Kind.CLOSED, today.minusDays(1), null, today)).isTrue();
        assertThat(TradePointStatus.activeOn(Kind.REPAIR, today, null, today)).isTrue();
        assertThat(TradePointStatus.activeOn(Kind.ACTIVE, today, null, today)).isFalse();
    }

    @Test
    void dateToIsExclusive() {
        LocalDate today = LocalDate.of(2026, 12, 7);
        assertThat(TradePointStatus.activeOn(Kind.CLOSED, today.minusDays(10), today, today)).isFalse();
        assertThat(TradePointStatus.activeOn(Kind.CLOSED, today.minusDays(10), today.plusDays(1), today)).isTrue();
        assertThat(TradePointStatus.activeOn(Kind.REPAIR, today.plusDays(1), null, today)).isFalse();
    }
}
