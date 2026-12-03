package ru.ofd.marking.web.api;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

/**
 * Понятный текст ошибки для ЛК: у ResponseStatusException (наши проверки: «Файл регистрации не прошёл проверку…»,
 * «Агент с таким именем уже есть») поле message отдаётся клиенту. Прочие ошибки — как раньше, без деталей.
 */
@RestControllerAdvice
public class ApiErrorAdvice {

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> status(ResponseStatusException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", Instant.now());
        body.put("status", e.getStatusCode().value());
        body.put("error", e.getStatusCode().toString());
        body.put("message", e.getReason() == null ? "" : e.getReason());
        return ResponseEntity.status(e.getStatusCode()).body(body);
    }
}
