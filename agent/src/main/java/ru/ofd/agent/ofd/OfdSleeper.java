package ru.ofd.agent.ofd;

import java.time.Duration;

/** Пауза между повторами. В тестах подменяется, чтобы не ждать секунды по-настоящему. */
@FunctionalInterface
public interface OfdSleeper {
    void sleep(Duration duration) throws InterruptedException;

    OfdSleeper SYSTEM = duration -> {
        if (duration == null || duration.isZero() || duration.isNegative()) return;
        Thread.sleep(duration.toMillis());
    };
}
