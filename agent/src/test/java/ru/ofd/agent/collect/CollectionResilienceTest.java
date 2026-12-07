package ru.ofd.agent.collect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.test.util.ReflectionTestUtils;
import ru.ofd.agent.config.AgentProperties;
import ru.ofd.agent.config.OfdProperties;
import ru.ofd.agent.ofd.OfdApiClient;
import ru.ofd.agent.ofd.OfdNetworkException;
import ru.ofd.agent.ofd.OfdRateLimitException;
import ru.ofd.agent.ofd.RateLimitEvents;
import ru.ofd.agent.orgs.OrgNameService;
import ru.ofd.agent.security.AllowlistHolder;
import ru.ofd.agent.store.AgentStore;
import ru.ofd.agent.web.AgentController;
import ru.ofd.agent.web.LocalController;
import ru.ofd.marking.ofd.dto.OfdKktDto;

/** Сторож зависшего сбора, окно после сетевого сбоя и переключение интервала 15↔30. */
class CollectionResilienceTest {

    private static final String INN = "7707083893";
    private static final String RNM = "0000000000000001";

    private EmbeddedDatabase db;
    private OfdProperties props;
    private OfdApiClient ofd;
    private AdaptiveCollectSchedule schedule;
    private RateLimitEvents events;
    private CollectorService collector;
    private AgentStore store;

    @BeforeEach
    void setUp() {
        db = new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2).generateUniqueName(true).build();
        props = new OfdProperties();
        props.setMode(OfdProperties.Mode.mock);
        props.setInn(INN);
        props.setApiKey("super-secret-ofd-key");
        props.setMaxDepthDays(1);
        props.setMaxWindowDays(30);
        props.setOverlapHours(1);
        props.setMaxRunSeconds(600);
        props.setNetworkRetrySeconds(90);
        props.getScheduler().setEnabled(true);
        props.getScheduler().setCron("0 */15 * * * *");
        props.getScheduler().setSlowCron("0 */30 * * * *");
        props.getScheduler().setConsecutive429Runs(2);
        props.getScheduler().setCleanRunsToRestore(3);
        store = new AgentStore(new JdbcTemplate(db), new com.fasterxml.jackson.databind.ObjectMapper()
                .registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule()),
                props, new DataSourceTransactionManager(db));
        ReflectionTestUtils.invokeMethod(store, "init");
        ofd = mock(OfdApiClient.class);
        schedule = new AdaptiveCollectSchedule(props);
        events = new RateLimitEvents();
        OrgNameService names = new OrgNameService(store, props);
        collector = new CollectorService(ofd, props, new AgentProperties(), store, names, schedule, events);
    }

    @AfterEach
    void tearDown() {
        if (collector != null) collector.shutdownWatchdog();
        if (schedule != null) schedule.shutdown();
        if (db != null) db.shutdown();
    }

    @Test
    void watchdogReleasesStuckRunAndNextRunStarts() {
        props.setMaxRunSeconds(1);
        doAnswer(inv -> {
            try {
                Thread.sleep(30_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted", e);
            }
            return List.of();
        }).when(ofd).listKkts(any());
        long started = System.nanoTime();
        collector.collect();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(10));
        assertThat(collector.isRunning()).isFalse();
        assertThat(collector.status().lastRunStatus()).isEqualTo(CollectorService.STATUS_ABORTED);
        assertThat(collector.status().lastCollectError()).contains("сторожем");

        doReturn(List.of()).when(ofd).listKkts(any());
        collector.collect();
        assertThat(collector.isRunning()).isFalse();
        assertThat(collector.status().lastRunStatus()).isEqualTo(CollectorService.STATUS_SUCCESS);
    }

    @Test
    void networkFailureKeepsWindowAndNextRunCoversTheGap() {
        OfdKktDto kkt = new OfdKktDto();
        kkt.setKktRegId(RNM);
        doReturn(List.of(kkt)).when(ofd).listKkts(INN);
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<Instant> from = new AtomicReference<>();
        AtomicReference<Instant> to = new AtomicReference<>();
        doAnswer(inv -> {
            int n = calls.incrementAndGet();
            if (n == 2) {
                throw new OfdNetworkException("Не удалось связаться с ОФД: HTTP connect timed out",
                        new java.net.http.HttpConnectTimeoutException("HTTP connect timed out"));
            }
            if (n >= 3) {
                from.set(inv.getArgument(2));
                to.set(inv.getArgument(3));
            }
            return List.of();
        }).when(ofd).receiptsInfo(any(), any(), any(), any());

        collector.collect();
        Instant saved = store.collectState(RNM).orElseThrow().lastSuccessTo();
        assertThat(saved).isNotNull();
        assertThat(collector.status().lastRunStatus()).isEqualTo(CollectorService.STATUS_SUCCESS);

        collector.collect();
        Instant failedAt = Instant.now();
        assertThat(collector.isRunning()).isFalse();
        assertThat(store.collectState(RNM).orElseThrow().lastSuccessTo().toEpochMilli()).isEqualTo(saved.toEpochMilli());
        assertThat(store.collectState(RNM).orElseThrow().initialDone()).isTrue();
        assertThat(store.collectState(RNM).orElseThrow().lastError()).contains("HTTP connect timed out");
        assertThat(collector.status().lastRunStatus()).isEqualTo(CollectorService.STATUS_FAILED);
        assertThat(collector.status().lastCollectError()).contains("HTTP connect timed out");
        assertThat(collector.status().nextRunAt()).isNotNull().isBefore(failedAt.plusSeconds(91));
        assertThat(schedule.networkRetryAt()).isNotNull();

        Map<String, Object> health = new AgentController(collector, store, schedule).health();
        assertThat(health).containsEntry("status", "UP");
        assertThat(health).containsEntry("lastRunStatus", CollectorService.STATUS_FAILED);
        assertThat(health.get("lastRunError").toString()).contains("HTTP connect timed out");
        assertThat(health.get("nextRunAt")).isInstanceOf(Instant.class);
        assertThat(health.toString()).doesNotContain("super-secret-ofd-key").doesNotContain("AuthToken");

        Map<String, Object> local = new LocalController(collector, props, new AgentProperties(),
                new AllowlistHolder(List.of("127.0.0.1")), schedule, 18500).status();
        assertThat(local.get("lastRunStatus")).isEqualTo(CollectorService.STATUS_FAILED);
        assertThat(local.get("nextRunAt")).isNotNull();
        assertThat(local.get("lastCollectError").toString()).contains("HTTP connect timed out");
        assertThat(local.toString()).doesNotContain("super-secret-ofd-key");

        collector.collect();
        assertThat(collector.isRunning()).isFalse();
        assertThat(collector.status().lastRunStatus()).isEqualTo(CollectorService.STATUS_SUCCESS);
        assertThat(from.get()).isCloseTo(saved.minus(1, ChronoUnit.HOURS), within(3, ChronoUnit.SECONDS));
        assertThat(to.get()).isAfter(failedAt.minusSeconds(2));
    }

    @Test
    void adaptiveIntervalSwitches15To30AndBack() {
        doAnswer(inv -> {
            events.mark429();
            return List.of();
        }).when(ofd).listKkts(any());
        collector.collect();
        assertThat(schedule.isSlowed()).isFalse();
        assertThat(collector.isRunning()).isFalse();
        collector.collect();
        assertThat(schedule.isSlowed()).isTrue();
        assertThat(schedule.effectiveCron()).isEqualTo("0 */30 * * * *");
        assertThat(collector.status().lastRunStatus()).isEqualTo(CollectorService.STATUS_SUCCESS);

        doReturn(List.of()).when(ofd).listKkts(any());
        collector.collect();
        collector.collect();
        assertThat(schedule.isSlowed()).isTrue();
        collector.collect();
        assertThat(schedule.isSlowed()).isFalse();
        assertThat(schedule.effectiveCron()).isEqualTo("0 */15 * * * *");
    }

    @Test
    void rateLimitGiveUpStopsTheRunAndSlowsTheSchedule() {
        doThrow(new OfdRateLimitException(
                "ОФД HTTP 429: повторы исчерпаны, запрос оставлен до следующего запуска"))
                .when(ofd).listKkts(any());
        collector.collect();
        assertThat(collector.isRunning()).isFalse();
        assertThat(collector.status().lastRunStatus()).isEqualTo(CollectorService.STATUS_RATE_LIMITED);
        assertThat(collector.status().lastCollectError()).contains("429");
        assertThat(schedule.isSlowed()).isTrue();
        assertThat(schedule.effectiveCron()).isEqualTo("0 */30 * * * *");

        doReturn(List.of()).when(ofd).listKkts(any());
        collector.collect();
        assertThat(collector.isRunning()).isFalse();
        assertThat(collector.status().lastRunStatus()).isEqualTo(CollectorService.STATUS_SUCCESS);
    }
}
