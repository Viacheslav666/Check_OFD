package ru.ofd.marking.web.api;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import ru.ofd.marking.security.SecretStore;
import ru.ofd.marking.service.SettingsService;
import ru.ofd.marking.supervisors.EsmFileParser;
import ru.ofd.marking.supervisors.EsmImportService;
import ru.ofd.marking.supervisors.Supervisor;
import ru.ofd.marking.supervisors.SupervisorNotifier;
import ru.ofd.marking.supervisors.SupervisorService;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.function.Supplier;

/**
 * Супервайзеры, закрепление ТТ и импорт точек монитора ЕСМ.
 * <pre>
 * GET    /api/supervisors                      список (+ число точек)
 * POST   /api/supervisors                      {name, matrixUserId, active}
 * PUT    /api/supervisors/{id}                 то же, частично
 * DELETE /api/supervisors/{id}                 точки уходят в общий чат
 * POST   /api/supervisors/{id}/test-dm         пробное личное сообщение (только по кнопке)
 * GET/PUT /api/supervisors/settings            маршрутизация: routingEnabled, detailsToCommon, fallbackToCommon, problemPercent, dmPerHour
 * GET    /api/trade-points/assignments         ТТ центра + супервайзер + точка ЕСМ (?supervisorId=, 0 — без супервайзера)
 * POST   /api/trade-points/assign              {tradePointIds:[..], supervisorId|null}
 * GET    /api/trade-points/esm-import          статус и настройки импорта
 * PUT    /api/trade-points/esm-import/settings {enabled, url, login, password, intervalMinutes, applySupervisors}
 * POST   /api/trade-points/esm-import          файл (multipart «file») или JSON-массив точек
 * POST   /api/trade-points/esm-import/run      прочитать монитор ЕСМ сейчас
 * GET    /api/trade-points/esm-points          точки монитора (?unmatched=true)
 * POST   /api/trade-points/esm-points/{id}/link {tradePointId|null}
 * </pre>
 */
@RestController
@RequestMapping("/api")
public class SupervisorController {

    private final SupervisorService supervisors;
    private final EsmImportService imports;
    private final SupervisorNotifier notifier;
    private final SettingsService settings;
    private final SecretStore secrets;

    public SupervisorController(SupervisorService supervisors, EsmImportService imports, SupervisorNotifier notifier,
                                SettingsService settings, SecretStore secrets) {
        this.supervisors = supervisors;
        this.imports = imports;
        this.notifier = notifier;
        this.settings = settings;
        this.secrets = secrets;
    }

    @GetMapping("/supervisors")
    public List<Map<String, Object>> list() {
        return supervisors.list();
    }

    @PostMapping("/supervisors")
    public Map<String, Object> create(@RequestBody Map<String, Object> body) {
        return guarded(() -> supervisors.create(str(body.get("name")), str(body.get("matrixUserId")), bool(body.get("active"))));
    }

    @PutMapping("/supervisors/{id}")
    public Map<String, Object> update(@PathVariable("id") long id, @RequestBody Map<String, Object> body) {
        return guarded(() -> supervisors.update(id, str(body.get("name")), str(body.get("matrixUserId")), bool(body.get("active"))));
    }

    @DeleteMapping("/supervisors/{id}")
    public Map<String, Object> delete(@PathVariable("id") long id) {
        guarded(() -> {
            supervisors.delete(id);
            return null;
        });
        return Map.of("deleted", id);
    }

    @PostMapping("/supervisors/{id}/test-dm")
    public Map<String, Object> testDm(@PathVariable("id") long id) {
        Supervisor s = supervisors.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Супервайзер не найден"));
        if (!settings.flag("matrix_enabled", false) || !secrets.present(SecretStore.MATRIX_TOKEN)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Matrix выключен или не задан токен бота");
        }
        SupervisorNotifier.DmResult r = notifier.dm(s, "TEST", "test-" + System.currentTimeMillis(),
                "Проверка: сюда будут приходить уведомления центра ОФД по вашим торговым точкам.");
        return Map.of("result", r.name(), "ok", r == SupervisorNotifier.DmResult.SENT);
    }

    @GetMapping("/supervisors/settings")
    public Map<String, Object> routing() {
        return supervisors.routingSettings();
    }

    @PutMapping("/supervisors/settings")
    public Map<String, Object> updateRouting(@RequestBody Map<String, Object> body) {
        guarded(() -> {
            supervisors.updateRoutingSettings(body);
            return null;
        });
        return supervisors.routingSettings();
    }

    @GetMapping("/trade-points/assignments")
    public List<Map<String, Object>> assignments(@RequestParam(value = "supervisorId", required = false) Long supervisorId,
                                                 @RequestParam(value = "unassigned", required = false) Boolean unassigned,
                                                 @RequestParam(value = "includeHidden", required = false) Boolean includeHidden) {
        return supervisors.tradePoints(supervisorId, unassigned, Boolean.TRUE.equals(includeHidden));
    }

    @PostMapping("/trade-points/assign")
    public Map<String, Object> assign(@RequestBody Map<String, Object> body) {
        List<Long> ids = new ArrayList<>();
        Object raw = body.get("tradePointIds");
        if (raw instanceof List<?> list) {
            for (Object o : list) {
                ids.add(o == null ? null : Long.valueOf(String.valueOf(o)));
            }
        }
        Object sup = body.get("supervisorId");
        Long supervisorId = sup == null || String.valueOf(sup).isBlank() ? null : Long.valueOf(String.valueOf(sup));
        int n = guarded(() -> supervisors.assign(ids, supervisorId));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("changed", n);
        m.put("supervisorId", supervisorId);
        return m;
    }

    @GetMapping("/trade-points/esm-import")
    public Map<String, Object> importStatus() {
        return imports.status();
    }

    @PutMapping("/trade-points/esm-import/settings")
    public Map<String, Object> importSettings(@RequestBody Map<String, Object> body) {
        guarded(() -> {
            imports.updateSettings(body);
            return null;
        });
        return imports.status();
    }

    @PostMapping(value = "/trade-points/esm-import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> importFile(@RequestParam("file") MultipartFile file,
                                          @RequestParam(value = "full", defaultValue = "false") boolean full) {
        return guarded(() -> {
            try {
                return imports.importRows(EsmFileParser.parse(file.getOriginalFilename(), file.getBytes()), full).toMap();
            } catch (java.io.IOException e) {
                throw new IllegalArgumentException("Не удалось прочитать файл");
            }
        });
    }

    @PostMapping(value = "/trade-points/esm-import", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> importJson(@RequestBody byte[] body,
                                          @RequestParam(value = "full", defaultValue = "false") boolean full) {
        return guarded(() -> imports.importRows(imports.parseJson(body), full).toMap());
    }

    @PostMapping("/trade-points/esm-import/run")
    public Map<String, Object> run() {
        return guarded(() -> {
            try {
                return imports.pullFromMonitor().toMap();
            } catch (IllegalStateException e) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, e.getMessage());
            }
        });
    }

    @GetMapping("/trade-points/esm-points")
    public List<Map<String, Object>> esmPoints(@RequestParam(value = "unmatched", required = false) Boolean unmatched) {
        return imports.esmPoints(unmatched);
    }

    @PostMapping("/trade-points/esm-points/{id}/link")
    public Map<String, Object> link(@PathVariable("id") long id, @RequestBody Map<String, Object> body) {
        Object tp = body.get("tradePointId");
        Long tradePointId = tp == null || String.valueOf(tp).isBlank() ? null : Long.valueOf(String.valueOf(tp));
        return guarded(() -> imports.link(id, tradePointId));
    }

    private static <T> T guarded(Supplier<T> call) {
        try {
            return call.get();
        } catch (NoSuchElementException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    /** Причина ошибки в теле ответа: клиент и вкладка ОФД монитора показывают её пользователю. */
    @org.springframework.web.bind.annotation.ExceptionHandler(ResponseStatusException.class)
    public org.springframework.http.ResponseEntity<Map<String, Object>> error(ResponseStatusException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", e.getStatusCode().value());
        body.put("message", e.getReason() == null ? "" : e.getReason());
        return org.springframework.http.ResponseEntity.status(e.getStatusCode()).body(body);
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static Boolean bool(Object o) {
        return o == null ? null : Boolean.parseBoolean(String.valueOf(o));
    }
}
