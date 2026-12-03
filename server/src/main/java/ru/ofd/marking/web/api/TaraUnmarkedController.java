package ru.ofd.marking.web.api;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.ofd.marking.service.UnmarkedMarkableService;

/** Топ позиций, проданных без марки, но подлежащих маркировке. */
@RestController
@RequestMapping("/api")
public class TaraUnmarkedController {

    private final UnmarkedMarkableService unmarked;

    public TaraUnmarkedController(UnmarkedMarkableService unmarked) {
        this.unmarked = unmarked;
    }

    @GetMapping("/tara/unmarked-top")
    public Map<String, Object> top(
            @RequestParam(value = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(value = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(value = "inn", required = false) String inn,
            @RequestParam(value = "tradePointId", required = false) Long tradePointId,
            @RequestParam(value = "reason", required = false) String reason,
            @RequestParam(value = "sort", required = false) String sort,
            @RequestParam(value = "limit", defaultValue = "20") int limit) {
        Instant end = to == null ? Instant.now() : to;
        Instant start = from == null ? end.minus(30, ChronoUnit.DAYS) : from;
        return unmarked.top(start, end, inn, tradePointId, reason, sort, limit);
    }
}
