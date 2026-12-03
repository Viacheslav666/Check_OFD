package ru.ofd.marking.web.api;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.NoSuchElementException;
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
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import ru.ofd.marking.service.TradePointAdminService;

/**
 * Ручное управление торговыми точками.
 * <pre>
 * GET    /api/trade-points/{id}           точка (в той же форме, что и /api/trade-points/assignments)
 * POST   /api/trade-points                {name, address, inn, serials[], supervisorId} → 201
 * PUT    /api/trade-points/{id}           те же поля, частично; serials — полный новый список
 * DELETE /api/trade-points/{id}           ручная — удалить (409, если есть чеки); из чеков — скрыть
 * POST   /api/trade-points/{id}/hide      скрыть (из списка и рейтинга; чеки остаются)
 * POST   /api/trade-points/{id}/restore   вернуть скрытую
 * </pre>
 * Список со скрытыми: GET /api/trade-points/assignments?includeHidden=true.
 */
@RestController
@RequestMapping("/api/trade-points")
public class TradePointAdminController {

    private final TradePointAdminService service;

    public TradePointAdminController(TradePointAdminService service) {
        this.service = service;
    }

    @GetMapping("/{id:\\d+}")
    public Map<String, Object> get(@PathVariable long id) {
        return service.get(id);
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> create(@RequestBody Map<String, Object> body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(body));
    }

    @PutMapping("/{id:\\d+}")
    public Map<String, Object> update(@PathVariable long id, @RequestBody Map<String, Object> body) {
        return service.update(id, body);
    }

    @DeleteMapping("/{id:\\d+}")
    public Map<String, Object> delete(@PathVariable long id) {
        return service.delete(id);
    }

    @PostMapping("/{id:\\d+}/hide")
    public Map<String, Object> hide(@PathVariable long id) {
        return service.hide(id);
    }

    @PostMapping("/{id:\\d+}/restore")
    public Map<String, Object> restore(@PathVariable long id) {
        return service.restore(id);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> error(ResponseStatusException e) {
        return body(e.getStatusCode().value(), e.getReason() == null ? "" : e.getReason());
    }

    @ExceptionHandler(NoSuchElementException.class)
    public ResponseEntity<Map<String, Object>> notFound(NoSuchElementException e) {
        return body(404, e.getMessage());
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