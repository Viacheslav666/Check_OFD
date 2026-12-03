package ru.ofd.marking.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.ofd.marking.domain.entity.Agent;
import ru.ofd.marking.domain.repo.AgentRepository;

/**
 * Список юрлиц для фильтров: значение всегда ИНН, подпись — «Название (ИНН)»,
 * а если названия нет — только ИНН. Названия не выдумываются.
 *
 * <p>Источники названия, по убыванию приоритета: справочник {@code org_name}
 * (тег ОФД 1048 из чеков и названия, которые прислал агент), ручные настройки
 * {@code org_name_&lt;ИНН&gt;}, имена из статуса агента, справочник известных юрлиц центра.
 * ИНН для списка собираются из чеков, касс, агентов и справочника названий.
 */
@Service
public class LegalEntitiesService {

    private final OrgNameRegistry orgNames;
    private final LegalEntityNames directory;
    private final AgentRepository agents;
    private final JdbcTemplate jdbc;

    public LegalEntitiesService(OrgNameRegistry orgNames, LegalEntityNames directory,
                                AgentRepository agents, JdbcTemplate jdbc) {
        this.orgNames = orgNames;
        this.directory = directory;
        this.agents = agents;
        this.jdbc = jdbc;
    }

    /** Подпись для выпадающего списка: «ИП Яковлев (631227730400)» или «631227730400». */
    public static String optionLabel(String inn, String name) {
        if (inn == null || inn.isBlank()) {
            return "";
        }
        if (name == null || name.isBlank() || name.equals("ИНН " + inn)) {
            return inn;
        }
        String n = name.trim();
        return n.endsWith("(" + inn + ")") ? n : n + " (" + inn + ")";
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> list() {
        Map<String, String> names = directory.snapshot();
        for (var e : names.entrySet()) {
            String stored = orgNames.name(e.getKey());
            if (stored != null && !stored.isBlank()) {
                names.put(e.getKey(), stored);
            }
        }
        // названия из ОФД, которых ещё нет в снимке справочника
        // (снимок уже содержит известные ИНН; org_name может быть шире)
        TreeSet<String> inns = inns();
        for (String inn : inns) {
            String stored = orgNames.name(inn);
            if (stored != null && !stored.isBlank()) {
                names.put(inn, stored);
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (String inn : inns) {
            String name = names.get(inn);
            if (name != null && (name.isBlank() || name.equals("ИНН " + inn))) {
                name = null;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("inn", inn);
            row.put("name", name);
            row.put("label", optionLabel(inn, name));
            out.add(row);
        }
        out.sort((a, b) -> String.valueOf(a.get("label")).compareToIgnoreCase(String.valueOf(b.get("label"))));
        return out;
    }

    private TreeSet<String> inns() {
        TreeSet<String> inns = new TreeSet<>();
        addInns(inns, "SELECT DISTINCT user_inn FROM receipt WHERE user_inn IS NOT NULL AND user_inn <> ''");
        addInns(inns, "SELECT DISTINCT inn FROM kkt WHERE inn IS NOT NULL AND inn <> ''");
        addInns(inns, "SELECT inn FROM org_name");
        for (Agent agent : agents.findAll()) {
            collectAgentInns(agent.getLastStatusJson(), inns);
        }
        return inns;
    }

    private void addInns(TreeSet<String> inns, String sql) {
        try {
            jdbc.queryForList(sql, String.class).forEach(v -> {
                if (v != null && !v.isBlank()) {
                    inns.add(v.trim());
                }
            });
        } catch (Exception ignored) {
            // таблица ещё не создана в узком тестовом контексте — список просто короче
        }
    }

    static void collectAgentInns(String json, TreeSet<String> inns) {
        if (json == null || json.isBlank()) {
            return;
        }
        try {
            var root = new com.fasterxml.jackson.databind.ObjectMapper().readTree(json);
            if (root.path("inns").isArray()) {
                root.path("inns").forEach(n -> {
                    if (n.isTextual() && !n.asText().isBlank()) {
                        inns.add(n.asText().trim());
                    }
                });
            }
            if (root.path("orgs").isArray()) {
                root.path("orgs").forEach(n -> {
                    String inn = n.path("inn").asText("");
                    if (!inn.isBlank()) {
                        inns.add(inn.trim());
                    }
                });
            }
        } catch (Exception ignored) {
            // битый статус агента
        }
    }
}