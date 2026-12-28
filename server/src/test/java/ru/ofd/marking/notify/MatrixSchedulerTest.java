package ru.ofd.marking.notify;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import ru.ofd.marking.bus.OfdEventBus;
import ru.ofd.marking.config.CentralProperties;
import ru.ofd.marking.service.AlertMarker;
import ru.ofd.marking.service.SettingsService;
import ru.ofd.marking.service.TaraReportService;
import ru.ofd.marking.service.TaraService;
import ru.ofd.marking.supervisors.SupervisorDigest;
import ru.ofd.marking.supervisors.SupervisorReturnsReport;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Флаг central.matrix-tara-alerts: при false в Matrix остаётся только ежедневный отчёт
 * по возвратам и точкам без чеков в ОФД, все уведомления по таре выключены.
 */
class MatrixSchedulerTest {

    private static final ZoneId SAMARA = ZoneId.of("Europe/Samara");

    private final Map<String, String> store = new HashMap<>();
    private CentralProperties props;
    private SettingsService settings;
    private TaraReportService reports;
    private TaraService tara;
    private OfdEventBus bus;
    private AlertMarker alerts;
    private SupervisorDigest digest;
    private SupervisorReturnsReport returns;
    private MatrixScheduler scheduler;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        props = new CentralProperties();
        settings = mock(SettingsService.class);
        reports = mock(TaraReportService.class);
        tara = mock(TaraService.class);
        bus = mock(OfdEventBus.class);
        alerts = mock(AlertMarker.class);
        digest = mock(SupervisorDigest.class);
        returns = mock(SupervisorReturnsReport.class);
        ObjectProvider<SupervisorDigest> digestProvider = mock(ObjectProvider.class);
        ObjectProvider<SupervisorReturnsReport> returnsProvider = mock(ObjectProvider.class);
        when(digestProvider.getIfAvailable()).thenReturn(digest);
        when(returnsProvider.getIfAvailable()).thenReturn(returns);

        when(settings.get(anyString(), anyString())).thenAnswer(inv ->
                store.getOrDefault(inv.<String>getArgument(0), inv.<String>getArgument(1)));
        when(settings.flag(anyString(), anyBoolean())).thenAnswer(inv -> {
            String v = store.get(inv.<String>getArgument(0));
            return v == null ? inv.<Boolean>getArgument(1) : Boolean.parseBoolean(v);
        });
        when(settings.integer(anyString(), anyInt())).thenAnswer(inv -> {
            String v = store.get(inv.<String>getArgument(0));
            return v == null ? inv.<Integer>getArgument(1) : Integer.parseInt(v);
        });
        when(settings.decimal(anyString(), anyString())).thenAnswer(inv ->
                new BigDecimal(store.getOrDefault(inv.<String>getArgument(0), inv.<String>getArgument(1))));
        when(settings.update(any())).thenAnswer(inv -> {
            store.putAll(inv.<Map<String, String>>getArgument(0));
            return store;
        });

        when(reports.zoneId()).thenReturn(SAMARA);
        when(reports.hourlyText(any(), any())).thenReturn("часовой дайджест по таре");
        when(reports.endOfDayText(any(), any())).thenReturn("дневная сводка по таре");
        when(tara.sendImmediate(anyString())).thenReturn(true);
        when(tara.sendImmediateFor(any(), anyString(), anyLong())).thenReturn(true);

        store.put("matrix_enabled", "true");
        store.put("kafka_enabled", "false");
        // Дневной отчёт «наступает» в текущий час, чтобы тест не зависел от времени запуска.
        store.put("matrix_eod_hour", String.valueOf(ZonedDateTime.now(SAMARA).getHour()));
        store.put("matrix_digest_minute", "0");

        scheduler = new MatrixScheduler(props, settings, reports, tara, bus, alerts, digestProvider, returnsProvider);
    }

    private static void call(MatrixScheduler s, String name) throws Exception {
        Method m = MatrixScheduler.class.getDeclaredMethod(name);
        m.setAccessible(true);
        m.invoke(s);
    }

    private void oneLargeGap() {
        Map<String, Object> row = new HashMap<>();
        row.put("receiptId", 7L);
        row.put("tradePointId", 3L);
        row.put("tradePoint", "Точка");
        row.put("docDateTime", Instant.now());
        row.put("docNumber", 42L);
        row.put("taraClass", "MISMATCH");
        row.put("beerLiters", new BigDecimal("30"));
        row.put("petCapacityLiters", new BigDecimal("10"));
        when(reports.largeGaps(any(), any(), any())).thenReturn(List.of(row));
    }

    @Test
    void taraAlertsOffKeepsOnlyReturnsReport() throws Exception {
        props.setMatrixTaraAlerts(false);
        oneLargeGap();

        scheduler.tick();
        call(scheduler, "pending");

        verify(tara, never()).sendImmediate(anyString());
        verify(tara, never()).sendImmediateFor(any(), anyString(), anyLong());
        verify(reports, never()).hourlyText(any(), any());
        verify(reports, never()).endOfDayText(any(), any());
        verify(digest, never()).send(any(), any(), anyString());
        verify(returns).sendScheduled(ZonedDateTime.now(SAMARA).toLocalDate());
    }

    @Test
    void taraAlertsOffStillPublishesHourlyToKafka() {
        props.setMatrixTaraAlerts(false);
        store.put("kafka_enabled", "true");

        scheduler.tick();

        verify(bus).publish(anyString(), anyString(), any());
        verify(tara, never()).sendImmediate(anyString());
    }

    @Test
    void taraAlertsOnKeepsPreviousBehaviour() throws Exception {
        assertTrue(props.isMatrixTaraAlerts(), "по умолчанию уведомления по таре включены");
        oneLargeGap();

        scheduler.tick();
        call(scheduler, "pending");

        // часовой дайджест + дневная сводка по таре
        verify(tara, org.mockito.Mockito.times(2)).sendImmediate(anyString());
        verify(reports).hourlyText(any(), any());
        verify(reports).endOfDayText(any(), any());
        verify(digest).send(any(), any(), anyString());
        verify(tara).sendImmediateFor(any(), anyString(), anyLong());
        verify(returns).sendScheduled(ZonedDateTime.now(SAMARA).toLocalDate());
    }

    @Test
    void matrixDisabledSendsNothing() throws Exception {
        store.put("matrix_enabled", "false");
        oneLargeGap();

        scheduler.tick();

        verify(tara, never()).sendImmediate(anyString());
        verify(returns, never()).sendScheduled(any());
    }
}
