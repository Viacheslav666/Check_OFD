package ru.ofd.marking.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.ofd.marking.domain.entity.Agent;
import ru.ofd.marking.domain.repo.AgentRepository;

/**
 * Название юрлица по ИНН — чтобы в сводке показывать название, а не ИНН.
 *
 * <p>Порядок источников:
 * <ol>
 *   <li>настройка {@code org_name_<ИНН>} (ручная правка в «Настройках» центра);</li>
 *   <li>статус агента ({@code agent.last_status_json}, поле {@code orgs: [{inn, name}]}) — название из ОФД,
 *       которое присылают агенты новой версии;</li>
 *   <li>известные юрлица пилота из ТЗ v2.1 (сводка ОФД 20–23.11.2026);</li>
 *   <li>иначе — «ИНН 1234567890».</li>
 * </ol>
 */
@Service
public class LegalEntityNames {

    public static final String SETTING_PREFIX = "org_name_";

    /** Юрлица, как их называет заказчик в сводке ОФД (ТЗ v2.1, раздел «Известные юрлица»). */
    static final Map<String, String> KNOWN = Map.of(
            "631926778162", "ИП Гарчев",
            "026207391234", "ИП Галяткин",
            "635001808204", "ИП Малахов",
            "631919436954", "ИП Колчин",
            "631227730400", "ИП Яковлев",
            "631815489140", "ИП Малиновский");

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final SettingsService settings;
    private final AgentRepository agents;

    public LegalEntityNames(SettingsService settings, AgentRepository agents) {
        this.settings = settings;
        this.agents = agents;
    }

    /** Снимок «ИНН → название» на один запрос (чтобы не читать настройки и агентов на каждую строку). */
    @Transactional(readOnly = true)
    public Map<String, String> snapshot() {
        Map<String, String> out = new HashMap<>(KNOWN);
        for (Agent agent : agents.findAll()) {
            fromStatus(agent.getLastStatusJson(), out);
        }
        for (var e : settings.all().entrySet()) {
            if (e.getKey() != null && e.getKey().startsWith(SETTING_PREFIX) && e.getValue() != null
                    && !e.getValue().isBlank()) {
                out.put(e.getKey().substring(SETTING_PREFIX.length()), e.getValue().trim());
            }
        }
        return out;
    }

    public static String label(Map<String, String> names, String inn) {
        if (inn == null || inn.isBlank()) {
            return "(юрлицо не указано)";
        }
        String name = names.get(inn);
        return name == null || name.isBlank() ? "ИНН " + inn : name;
    }

    static void fromStatus(String json, Map<String, String> out) {
        if (json == null || json.isBlank()) {
            return;
        }
        try {
            JsonNode orgs = MAPPER.readTree(json).path("orgs");
            if (!orgs.isArray()) {
                return;
            }
            for (JsonNode org : orgs) {
                String inn = org.path("inn").asText("");
                String name = org.path("name").asText("");
                if (!inn.isBlank() && !name.isBlank()) {
                    out.put(inn, name.trim());
                }
            }
        } catch (Exception ignored) {
            // битый статус агента не должен ломать сводку
        }
    }
}
