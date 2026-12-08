package ru.ofd.agent.ofd;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import org.junit.jupiter.api.Test;

class RetryAfterTest {

    @Test
    void parsesSecondsAndHttpDateAndCapsTheWait() {
        Instant now = Instant.parse("2026-12-07T10:00:00Z");
        assertThat(RetryAfter.parse("12", now)).contains(Duration.ofSeconds(12));
        assertThat(RetryAfter.parse(" 0 ", now)).contains(Duration.ZERO);

        String future = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.ofInstant(now.plusSeconds(40), ZoneOffset.UTC));
        assertThat(RetryAfter.parse(future, now)).contains(Duration.ofSeconds(40));

        String past = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.ofInstant(now.minusSeconds(5), ZoneOffset.UTC));
        assertThat(RetryAfter.parse(past, now)).contains(Duration.ZERO);
        assertThat(RetryAfter.parse("not-a-date", now)).isEmpty();
        assertThat(RetryAfter.parse(null, now)).isEmpty();

        assertThat(RetryAfter.cap(Duration.ofSeconds(500), Duration.ofSeconds(120))).isEqualTo(Duration.ofSeconds(120));
        assertThat(RetryAfter.cap(Duration.ofSeconds(12), Duration.ofSeconds(120))).isEqualTo(Duration.ofSeconds(12));
        assertThat(RetryAfter.cap(Duration.ofSeconds(-3), Duration.ofSeconds(120))).isEqualTo(Duration.ZERO);
    }
}
