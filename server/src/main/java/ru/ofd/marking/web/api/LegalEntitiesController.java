package ru.ofd.marking.web.api;

import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ru.ofd.marking.service.LegalEntitiesService;

/**
 * Справочник юрлиц для фильтров вкладки ОФД.
 * <pre>
 * GET /api/legal-entities  [{inn, name, label}]  label = «Название (ИНН)» или ИНН
 * </pre>
 */
@RestController
@RequestMapping("/api/legal-entities")
public class LegalEntitiesController {

    private final LegalEntitiesService service;

    public LegalEntitiesController(LegalEntitiesService service) {
        this.service = service;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return service.list();
    }
}