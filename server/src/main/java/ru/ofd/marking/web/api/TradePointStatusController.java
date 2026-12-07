package ru.ofd.marking.web.api;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import ru.ofd.marking.service.SilentPointsService;
import ru.ofd.marking.service.TradePointStatusService;

/**
 * Молчащие точки и статусы «закрыта / на ремонте».
 * <pre>
 * GET    /api/trade-points/silent              ?hours=12&amp;lookbackDays=30&amp;inn=
 * GET    /api/trade-points/statuses            ?includeEnded=false
 * POST   /api/trade-points/statuses            {tradePointId, status, dateFrom, dateTo?, comment?, updatedBy?, replace?}
 * GET    /api/trade-points/statuses/{id}
 * PUT    /api/trade-points/statuses/{id}       те же поля, частично
 * POST   /api/trade-points/statuses/{id}/end   {dateTo?, updatedBy?} — снять статус
 * DELETE /api/trade-points/statuses/{id}
 * </pre>
 */
@RestController
@RequestMapping("/api/trade-points")
public class TradePointStatusController {

    private final SilentPointsService silent;
    private final TradePointStatusService statuses;

    public TradePointStatusController(SilentPointsService silent, TradePointStatusService statuses) {
        this.silent = silent;
        this.statuses = statuses;
    }

    @GetMapping("/silent")
    public Map<String, Object> silent(@RequestParam(name = "hours", required = false) Integer hours,
                                      @RequestParam(name = "lookbackDays", required = false) Integer lookbackDays,
                                      @RequestParam(name = "inn", required = false) String inn) {
        return silent.list(hours, lookbackDays, inn);
    }

    @GetMapping("/statuses")
    public List<Map<String, Object>> statuses(@RequestParam(name = "includeEnded", defaultValue = "false") boolean includeEnded) {
        return statuses.list(includeEnded);
    }

    @PostMapping("/statuses")
    public ResponseEntity<Map<String, Object>> create(@RequestBody Map<String, Object> body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(statuses.create(body));
    }

    @GetMapping("/statuses/{id:\\d+}")
    public Map<String, Object> get(@PathVariable long id) {
        return statuses.get(id);
    }

    @PutMapping("/statuses/{id:\\d+}")
    public Map<String, Object> update(@PathVariable long id, @RequestBody Map<String, Object> body) {
        return statuses.update(id, body);
    }

    @PostMapping("/statuses/{id:\\d+}/end")
    public Map<String, Object> end(@PathVariable long id, @RequestBody(required = false) Map<String, Object> body) {
        return statuses.end(id, body == null ? Map.of() : body);
    }

    @DeleteMapping("/statuses/{id:\\d+}")
    public Map<String, Object> delete(@PathVariable long id) {
        statuses.delete(id);
        return Map.of("status", 200, "message", "Статус удалён");
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> error(ResponseStatusException e) {
        return body(e.getStatusCode().value(), e.getReason() == null ? "" : e.getReason());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> illegal(IllegalArgumentException e) {
        return body(400, e.getMessage());
    }

    private static ResponseEntity<Map<String, Object>> body(int status, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", status);
        m.put("message", message);
        return ResponseEntity.status(status).body(m);
    }
}
