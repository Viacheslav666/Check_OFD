package ru.ofd.agent.collect;

import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;
import ru.ofd.agent.config.OfdProperties;

/**
 * Обычный интервал сбора (по умолчанию 15 минут) и замедленный (30 минут), пока ОФД отвечает 429.
 * Сетевая ошибка ставит один досрочный повтор, не дожидаясь следующего cron.
 */
@Component
public class AdaptiveCollectSchedule {
    private static final Logger log = LoggerFactory.getLogger(AdaptiveCollectSchedule.class);

    private final OfdProperties props;
    private final ScheduledExecutorService retries = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "ofd-network-retry");
        t.setDaemon(true);
        return t;
    });
    private final AtomicReference<Runnable> retryAction = new AtomicReference<>();

    private int consecutive429;
    private int consecutiveClean;
    private boolean slowed;
    private int retryGen;
    private Instant networkRetryAt;
    private ScheduledFuture<?> pendingRetry;

    public AdaptiveCollectSchedule(OfdProperties props) {
        this.props = props;
    }

    /** Колбэк ставит планировщик после создания сервиса сбора, чтобы не было цикла зависимостей. */
    public void setRetryAction(Runnable action) {
        retryAction.set(action);
    }

    public synchronized boolean isSlowed() {
        return slowed;
    }

    public synchronized String effectiveCron() {
        String cron = slowed ? slowCron() : normalCron();
        if (!CronExpression.isValidExpression(cron)) {
            return slowed ? "0 */30 * * * *" : "0 */15 * * * *";
        }
        return cron;
    }

    public synchronized Instant networkRetryAt() {
        return networkRetryAt;
    }

    /** Ближайший старт: cron или досрочный повтор после сети, что раньше. */
    public synchronized Instant nextRunAt(Instant now) {
        Instant from = now == null ? Instant.now() : now;
        Instant cronNext = null;
        if (props.getScheduler().isEnabled()) {
            cronNext = CollectScheduler.DynamicCronTrigger.next(effectiveCron(), from);
        }
        Instant retry = networkRetryAt != null && networkRetryAt.isAfter(from) ? networkRetryAt : null;
        if (retry == null) return cronNext;
        if (cronNext == null || retry.isBefore(cronNext)) return retry;
        return cronNext;
    }

    public synchronized void onRunFinished(RunOutcome outcome) {
        if (outcome == null || outcome.aborted()) {
            consecutiveClean = 0;
            consecutive429 = 0;
            return;
        }
        if (outcome.saw429() || outcome.gaveUp()) {
            consecutiveClean = 0;
            consecutive429++;
            cancelRetry();
            int need = Math.max(1, props.getScheduler().getConsecutive429Runs());
            if (!slowed && (outcome.gaveUp() || consecutive429 >= need)) {
                slowed = true;
                consecutiveClean = 0;
                log.warn("Интервал сбора увеличен с «{}» до «{}» из-за HTTP 429 "
                                + "(сдача на этом запуске: {}, запусков с 429 подряд: {}). "
                                + "Обычный интервал вернётся после {} запусков без 429",
                        normalCron(), slowCron(), outcome.gaveUp(), consecutive429,
                        Math.max(1, props.getScheduler().getCleanRunsToRestore()));
            }
            return;
        }
        if (outcome.success()) {
            consecutive429 = 0;
            cancelRetry();
            if (!slowed) return;
            consecutiveClean++;
            int need = Math.max(1, props.getScheduler().getCleanRunsToRestore());
            if (consecutiveClean >= need) {
                slowed = false;
                int restored = consecutiveClean;
                consecutiveClean = 0;
                log.info("Интервал сбора возвращён с «{}» к «{}» после {} запусков без HTTP 429",
                        slowCron(), normalCron(), restored);
            }
            return;
        }
        consecutive429 = 0;
        consecutiveClean = 0;
        if (outcome.network()) armNetworkRetry();
    }

    private void armNetworkRetry() {
        int delay = props.getNetworkRetrySeconds();
        if (delay <= 0) return;
        if (pendingRetry != null && !pendingRetry.isDone()
                && networkRetryAt != null && networkRetryAt.isAfter(Instant.now())) {
            return;
        }
        if (pendingRetry != null) {
            pendingRetry.cancel(false);
            pendingRetry = null;
        }
        int gen = ++retryGen;
        networkRetryAt = Instant.now().plusSeconds(delay);
        log.info("Сетевая ошибка при сборе чеков, повторный запуск через {} с", delay);
        pendingRetry = retries.schedule(() -> fireRetry(gen), delay, TimeUnit.SECONDS);
    }

    private void cancelRetry() {
        retryGen++;
        networkRetryAt = null;
        if (pendingRetry != null) {
            pendingRetry.cancel(false);
            pendingRetry = null;
        }
    }

    private void fireRetry(int gen) {
        Runnable action;
        synchronized (this) {
            if (gen != retryGen) return;
            networkRetryAt = null;
            pendingRetry = null;
            action = retryAction.get();
        }
        if (action == null) return;
        try {
            action.run();
        } catch (RuntimeException e) {
            log.error("Повторный сбор после сбоя сети не запустился: {}", e.getMessage());
        }
    }

    private String normalCron() {
        String cron = props.getScheduler().getCron();
        return cron == null || cron.isBlank() ? "0 */15 * * * *" : cron;
    }

    private String slowCron() {
        String cron = props.getScheduler().getSlowCron();
        return cron == null || cron.isBlank() ? "0 */30 * * * *" : cron;
    }

    @PreDestroy
    void shutdown() {
        retries.shutdownNow();
    }
}
