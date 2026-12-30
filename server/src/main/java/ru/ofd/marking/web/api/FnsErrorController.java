package ru.ofd.marking.web.api;

import java.time.LocalDate;
import java.util.Map;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.ofd.marking.service.FnsErrorService;

/**
 * Вкладка «ККТ с ошибками»: кассы и чеки с ошибками приёма ФНС.
 * GET /api/fns-errors?days=7&amp;code=405&amp;inn=...
 */
@RestController
@RequestMapping("/api/fns-errors")
public class FnsErrorController {

    private final FnsErrorService service;

    public FnsErrorController(FnsErrorService service) {
        this.service = service;
    }

    @GetMapping
    public Map<String, Object> list(
            @RequestParam(name = "days", required = false) Integer days,
            @RequestParam(name = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(name = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(name = "code", required = false) String code,
            @RequestParam(name = "inn", required = false) String inn) {
        return service.list(days, from, to, code, inn);
    }
}
