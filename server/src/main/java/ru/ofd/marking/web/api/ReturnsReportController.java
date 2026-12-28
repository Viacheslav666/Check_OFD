package ru.ofd.marking.web.api;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.ofd.marking.supervisors.SupervisorReturnsReport;

/**
 * Ручной запуск и предпросмотр ежедневного отчёта «Возвраты + точки без отправки чеков в ОФД».
 * <pre>
 * GET  /api/admin/reports/returns-silent?date=ГГГГ-ММ-ДД            — предпросмотр текста (ничего не отправляет)
 * POST /api/admin/reports/returns-silent/send?date=...&amp;force=false — отправить в общий чат супервайзеров
 * </pre>
 * Без {@code date} берётся текущий день по Europe/Samara. Без {@code force=true} повтор за тот же день не шлётся.
 */
@RestController
@RequestMapping("/api/admin/reports/returns-silent")
public class ReturnsReportController {

    private static final ZoneId SAMARA = ZoneId.of("Europe/Samara");

    private final SupervisorReturnsReport report;

    public ReturnsReportController(SupervisorReturnsReport report) {
        this.report = report;
    }

    @GetMapping
    public Map<String, Object> preview(
            @RequestParam(value = "date", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return report.describe(day(date));
    }

    @PostMapping("/send")
    public Map<String, Object> send(
            @RequestParam(value = "date", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(value = "force", defaultValue = "false") boolean force) {
        LocalDate d = day(date);
        SupervisorReturnsReport.Result result = report.sendForDay(d, force);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("day", d.toString());
        out.put("result", result.name());
        out.put("ok", result == SupervisorReturnsReport.Result.SENT);
        return out;
    }

    private static LocalDate day(LocalDate date) {
        return date == null ? LocalDate.now(SAMARA) : date;
    }
}
