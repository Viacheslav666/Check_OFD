package ru.ofd.agent.ofd;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Optional;

/** Разбор заголовка Retry-After: дельта-секунды или HTTP-date (RFC 9110 / RFC 1123). */
public final class RetryAfter {
    private RetryAfter() {}

    public static Optional<Duration> parse(String header, Instant now) {
        if (header == null) return Optional.empty();
        String value = header.trim();
        if (value.isEmpty()) return Optional.empty();
        if (value.chars().allMatch(Character::isDigit)) {
            try {
                return Optional.of(Duration.ofSeconds(Long.parseLong(value)));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        }
        try {
            Instant when = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            Duration wait = Duration.between(now == null ? Instant.now() : now, when);
            return Optional.of(wait.isNegative() ? Duration.ZERO : wait);
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    /** Отрицательное и пустое ожидание становится нулём; дольше потолка — обрезается. */
    public static Duration cap(Duration wait, Duration max) {
        Duration value = wait == null || wait.isNegative() ? Duration.ZERO : wait;
        if (max == null || max.isNegative()) return value;
        return value.compareTo(max) > 0 ? max : value;
    }
}
