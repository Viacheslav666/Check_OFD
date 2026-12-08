package ru.ofd.agent.collect;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import ru.ofd.agent.config.OfdProperties;

class AdaptiveCollectScheduleTest {

    private AdaptiveCollectSchedule schedule;

    @AfterEach
    void tearDown() {
        if (schedule != null) schedule.shutdown();
    }

    @Test
    void switchesFrom15To30AfterConsecutive429AndBackAfterCleanRuns() {
        schedule = schedule();
        ListAppender<ILoggingEvent> logs = attachLogs();
        try {
            schedule.onRunFinished(saw429());
            assertThat(schedule.isSlowed()).isFalse();
            assertThat(schedule.effectiveCron()).isEqualTo("0 */15 * * * *");

            schedule.onRunFinished(saw429());
            assertThat(schedule.isSlowed()).isTrue();
            assertThat(schedule.effectiveCron()).isEqualTo("0 */30 * * * *");

            Instant base = ZonedDateTime.of(2026, 12, 1, 10, 1, 0, 0, ZoneId.systemDefault()).toInstant();
            assertThat(CollectScheduler.DynamicCronTrigger.next("0 */15 * * * *", base))
                    .isEqualTo(base.plusSeconds(14 * 60));
            assertThat(CollectScheduler.DynamicCronTrigger.next(schedule.effectiveCron(), base))
                    .isEqualTo(base.plusSeconds(29 * 60));

            schedule.onRunFinished(clean());
            schedule.onRunFinished(clean());
            assertThat(schedule.isSlowed()).isTrue();
            schedule.onRunFinished(clean());
            assertThat(schedule.isSlowed()).isFalse();
            assertThat(schedule.effectiveCron()).isEqualTo("0 */15 * * * *");
        } finally {
            detach(logs);
        }
        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                .anyMatch(m -> m.contains("увеличен") && m.contains("0 */15 * * * *") && m.contains("0 */30 * * * *"));
        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                .anyMatch(m -> m.contains("возвращён") && m.contains("0 */15 * * * *"));
    }

    @Test
    void giveUpSwitchesImmediately() {
        schedule = schedule();
        schedule.onRunFinished(new RunOutcome(true, true, false, false, false));
        assertThat(schedule.isSlowed()).isTrue();
        assertThat(schedule.effectiveCron()).isEqualTo("0 */30 * * * *");
    }

    @Test
    void networkFailureSchedulesOneEarlyRetry() throws Exception {
        OfdProperties props = props();
        props.setNetworkRetrySeconds(1);
        schedule = new AdaptiveCollectSchedule(props);
        CountDownLatch done = new CountDownLatch(1);
        AtomicInteger hits = new AtomicInteger();
        schedule.setRetryAction(() -> {
            hits.incrementAndGet();
            done.countDown();
        });
        schedule.onRunFinished(new RunOutcome(false, false, true, false, false));
        schedule.onRunFinished(new RunOutcome(false, false, true, false, false));
        assertThat(schedule.networkRetryAt()).isNotNull();
        assertThat(schedule.nextRunAt(Instant.now())).isBeforeOrEqualTo(Instant.now().plusSeconds(2));
        assertThat(done.await(3, TimeUnit.SECONDS)).isTrue();
        assertThat(hits).hasValue(1);
    }

    private static AdaptiveCollectSchedule schedule() {
        return new AdaptiveCollectSchedule(props());
    }

    private static OfdProperties props() {
        OfdProperties props = new OfdProperties();
        props.getScheduler().setEnabled(true);
        props.getScheduler().setCron("0 */15 * * * *");
        props.getScheduler().setSlowCron("0 */30 * * * *");
        props.getScheduler().setConsecutive429Runs(2);
        props.getScheduler().setCleanRunsToRestore(3);
        return props;
    }

    private static RunOutcome saw429() {
        return new RunOutcome(true, false, false, true, false);
    }

    private static RunOutcome clean() {
        return new RunOutcome(false, false, false, true, false);
    }

    private static ListAppender<ILoggingEvent> attachLogs() {
        Logger logger = (Logger) LoggerFactory.getLogger(AdaptiveCollectSchedule.class);
        ListAppender<ILoggingEvent> app = new ListAppender<>();
        app.start();
        logger.addAppender(app);
        return app;
    }

    private static void detach(ListAppender<ILoggingEvent> app) {
        ((Logger) LoggerFactory.getLogger(AdaptiveCollectSchedule.class)).detachAppender(app);
    }
}
