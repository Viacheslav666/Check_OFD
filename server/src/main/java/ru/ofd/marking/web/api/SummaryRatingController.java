package ru.ofd.marking.web.api;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import ru.ofd.marking.export.TtRatingExport;
import ru.ofd.marking.service.TradePointRatingService;

/** Сводка «По юрлицам / По ТТ» с рейтингом ТТ и выгрузкой. Период по умолчанию — 30 дней, как у остальной сводки. */
@RestController
@RequestMapping("/api/summary")
public class SummaryRatingController {

    private static final DateTimeFormatter LABEL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final TradePointRatingService rating;

    public SummaryRatingController(TradePointRatingService rating) {
        this.rating = rating;
    }

    @GetMapping("/trade-points")
    public List<Map<String, Object>> tradePoints(
            @RequestParam(value = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(value = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(value = "inn", required = false) String inn,
            @RequestParam(value = "sort", required = false) String sort,
            @RequestParam(value = "dir", required = false) String dir,
            @RequestParam(value = "supervisorId", required = false) Long supervisorId) {
        Instant[] p = period(from, to);
        return guarded(() -> rating.byTradePoint(p[0], p[1], inn, sort, dir, supervisorId));
    }

    @GetMapping("/legal-entities")
    public List<Map<String, Object>> legalEntities(
            @RequestParam(value = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(value = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(value = "inn", required = false) String inn,
            @RequestParam(value = "sort", required = false) String sort,
            @RequestParam(value = "dir", required = false) String dir) {
        Instant[] p = period(from, to);
        return guarded(() -> rating.byLegalEntity(p[0], p[1], inn, sort, dir));
    }

    @GetMapping("/method")
    public Map<String, Object> method() {
        return rating.method();
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> export(
            @RequestParam(value = "view", defaultValue = "trade-points") String view,
            @RequestParam(value = "format", defaultValue = "xlsx") String format,
            @RequestParam(value = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(value = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(value = "inn", required = false) String inn,
            @RequestParam(value = "sort", required = false) String sort,
            @RequestParam(value = "dir", required = false) String dir,
            @RequestParam(value = "supervisorId", required = false) Long supervisorId) {
        Instant[] p = period(from, to);
        boolean byPoint = !"legal-entities".equals(view);
        if (byPoint && !"trade-points".equals(view)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "view: trade-points или legal-entities");
        }
        List<Map<String, Object>> rows = guarded(() -> byPoint
                ? rating.byTradePoint(p[0], p[1], inn, sort, dir, supervisorId)
                : rating.byLegalEntity(p[0], p[1], inn, sort, dir));
        List<String[]> columns = byPoint ? TtRatingExport.TRADE_POINT_COLUMNS : TtRatingExport.LEGAL_ENTITY_COLUMNS;
        String base = byPoint ? "ofd-summary-tt" : "ofd-summary-legal";
        ZoneId zone = ZoneId.of("Europe/Samara");
        String label = LABEL.format(p[0].atZone(zone)) + " – " + LABEL.format(p[1].atZone(zone)) + " (Самара)";
        if ("csv".equalsIgnoreCase(format)) {
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + base + ".csv\"")
                    .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                    .body(TtRatingExport.csv(columns, rows));
        }
        if (!"xlsx".equalsIgnoreCase(format)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "format: xlsx или csv");
        }
        byte[] data = TtRatingExport.xlsx(byPoint ? "По ТТ" : "По юрлицам", columns, rows, label, rating.methodText());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + base + ".xlsx\"")
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(data);
    }

    private static <T> T guarded(java.util.function.Supplier<T> call) {
        try {
            return call.get();
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    private static Instant[] period(Instant from, Instant to) {
        Instant end = to == null ? Instant.now() : to;
        Instant start = from == null ? end.minus(30, ChronoUnit.DAYS) : from;
        return new Instant[] {start, end};
    }
}
