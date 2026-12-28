package ru.ofd.marking.notify;

import org.springframework.beans.factory.ObjectProvider;
import ru.ofd.marking.supervisors.SupervisorDigest;
import ru.ofd.marking.supervisors.SupervisorReturnsReport;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ru.ofd.marking.bus.OfdEventBus;
import ru.ofd.marking.bus.OfdTopics;
import ru.ofd.marking.config.CentralProperties;
import ru.ofd.marking.service.AlertMarker;
import ru.ofd.marking.service.SettingsService;
import ru.ofd.marking.service.TaraReportService;
import ru.ofd.marking.service.TaraService;

/** Часовой дайджест не позже 5 минут после конца часа (минута задаётся, по умолчанию 4-я). */
@Component
public class MatrixScheduler {

    private static final Logger log = LoggerFactory.getLogger(MatrixScheduler.class);

    private final CentralProperties props;
    private final SettingsService settings;
    private final TaraReportService reports;
    private final TaraService tara;
    private final OfdEventBus bus;
    private final AlertMarker alerts;
    private final ObjectProvider<SupervisorDigest> supervisorDigest;
    private final ObjectProvider<SupervisorReturnsReport> returnsReport;

    public MatrixScheduler(CentralProperties props, SettingsService settings, TaraReportService reports,
                           TaraService tara, OfdEventBus bus, AlertMarker alerts,
                           ObjectProvider<SupervisorDigest> supervisorDigest,
                           ObjectProvider<SupervisorReturnsReport> returnsReport) {
        this.props = props;
        this.settings = settings;
        this.reports = reports;
        this.tara = tara;
        this.bus = bus;
        this.alerts = alerts;
        this.supervisorDigest = supervisorDigest;
        this.returnsReport = returnsReport;
    }

    @Scheduled(fixedDelayString = "${central.matrix-tick-ms:60000}", initialDelayString = "${central.matrix-tick-ms:60000}")
    public void tick() {
        if (!props.isMatrixSchedulerEnabled()) {
            return;
        }
        try {
            boolean matrix = settings.flag("matrix_enabled", false);
            boolean kafka = settings.flag("kafka_enabled", false);
            // central.matrix-tara-alerts=false: уведомления по таре в Matrix выключены,
            // остаётся только ежедневный отчёт по возвратам и точкам без чеков в ОФД.
            boolean taraAlerts = props.isMatrixTaraAlerts();
            boolean hourlyMatrix = matrix && taraAlerts;
            if (hourlyMatrix || kafka) {
                hourly(hourlyMatrix);
            }
            if (matrix) {
                endOfDay();
                if (taraAlerts && ZonedDateTime.now(reports.zoneId()).getMinute() % 10 == 0) {
                    pending();
                }
            }
        } catch (Exception e) {
            log.warn("Matrix: планировщик, {}", e.getClass().getSimpleName());
        }
    }

    private void hourly(boolean matrix) {
        ZoneId zone = reports.zoneId();
        ZonedDateTime now = ZonedDateTime.now(zone);
        int minute = settings.integer("matrix_digest_minute", 4);
        ZonedDateTime hourStart = now.withMinute(0).withSecond(0).withNano(0);
        ZonedDateTime dueEnd = now.getMinute() >= minute ? hourStart : hourStart.minusHours(1);
        String last = settings.get("matrix_last_hour", "");
        Instant nextEnd;
        if (last.isBlank()) {
            nextEnd = dueEnd.toInstant();
        } else {
            Instant stored = Instant.parse(last);
            Instant candidate = stored.plus(1, ChronoUnit.HOURS);
            if (candidate.isAfter(dueEnd.toInstant())) {
                return;
            }
            if (Duration.between(candidate, dueEnd.toInstant()).toHours() > 6) {
                candidate = dueEnd.toInstant().minus(6, ChronoUnit.HOURS);
            }
            nextEnd = candidate;
        }
        Instant from = nextEnd.minus(1, ChronoUnit.HOURS);
        String text = reports.hourlyText(from, nextEnd);
        bus.publish(OfdTopics.HOURLY, from + "|" + nextEnd, Map.of(
                "from", from.toString(), "to", nextEnd.toString(), "text", text));
        if (!matrix || tara.sendImmediate(text)) {
            settings.update(Map.of("matrix_last_hour", nextEnd.toString()));
            if (matrix) {
                log.info("Matrix: часовой дайджест отправлен");
            }
        }
    }

    private void endOfDay() {
        ZoneId zone = reports.zoneId();
        ZonedDateTime now = ZonedDateTime.now(zone);
        int hour = settings.integer("matrix_eod_hour", 23);
        int minute = settings.integer("matrix_digest_minute", 4);
        if (now.getHour() != hour || now.getMinute() < minute) {
            return;
        }
        String day = now.toLocalDate().toString();
        // Отчёт «Возвраты + точки без отправки чеков в ОФД» в общий чат супервайзеров.
        // Своя отметка об отправке (matrix_last_returns_report), поэтому не зависит от matrix_last_eod
        // и не шлётся повторно, если endOfDay за день вызывается несколько раз.
        SupervisorReturnsReport returns = returnsReport == null ? null : returnsReport.getIfAvailable();
        if (returns != null) {
            try {
                returns.sendScheduled(now.toLocalDate());
            } catch (Exception e) {
                log.warn("Matrix: отчёт по возвратам не отправлен, {}", e.getClass().getSimpleName());
            }
        }
        if (!props.isMatrixTaraAlerts()) {
            // Дневная сводка по таре и рейтинг ТТ супервайзерам выключены флагом.
            return;
        }
        if (day.equals(settings.get("matrix_last_eod", ""))) {
            return;
        }
        Instant from = now.toLocalDate().atStartOfDay(zone).toInstant();
        String text = reports.endOfDayText(from, now.toInstant());
        if (tara.sendImmediate(text)) {
            settings.update(Map.of("matrix_last_eod", day));
            log.info("Matrix: дневная сводка отправлена");
            SupervisorDigest digest = supervisorDigest.getIfAvailable();
            if (digest != null) {
                try {
                    digest.send(from, now.toInstant(), day);
                } catch (Exception e) {
                    log.warn("Matrix ЛС: дневной рейтинг супервайзерам не отправлен, {}", e.getClass().getSimpleName());
                }
            }
        }
    }

    private void pending() {
        if (!props.isMatrixTaraAlerts()) {
            return;
        }
        BigDecimal threshold = settings.decimal("tara_alert_liters", "10");
        Instant to = Instant.now();
        Instant from = to.minus(24, ChronoUnit.HOURS);
        int sent = 0;
        for (Map<String, Object> row : reports.largeGaps(from, to, threshold)) {
            if (sent >= 20) {
                break;
            }
            long id = ((Number) row.get("receiptId")).longValue();
            if (alerts.alreadySent(id)) {
                continue;
            }
            Object when = row.get("docDateTime");
            String whenText = when instanceof Instant instant
                    ? MatrixTexts.formatWhen(instant, reports.zoneId())
                    : String.valueOf(when);
            String text = MatrixTexts.immediate(
                    whenText,
                    String.valueOf(row.get("tradePoint")),
                    row.get("docNumber") == null ? null : ((Number) row.get("docNumber")).longValue(),
                    String.valueOf(row.get("taraClass")),
                    (BigDecimal) row.get("beerLiters"),
                    (BigDecimal) row.get("petCapacityLiters"),
                    "");
            Long tradePointId = row.get("tradePointId") == null ? null : ((Number) row.get("tradePointId")).longValue();
            if (tara.sendImmediateFor(tradePointId, text, id)) {
                alerts.markSent(id);
                sent++;
            }
        }
    }
}
