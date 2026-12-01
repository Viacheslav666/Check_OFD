package ru.ofd.marking.contract;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.Collection;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Юрлицо (организация или ИП), которое обслуживает агент.
 * Человеку показываем {@link #displayName()} — название из ОФД (тег 1048), ИНН только как запасной вариант.
 *
 * @param name название из ОФД; null — ещё неизвестно
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AgentOrgDto(String inn, String name) {

    /** Название юрлица, а если его ещё нет — «ИНН 1234567890». */
    @JsonIgnore
    public String displayName() {
        return label(inn, name);
    }

    public static String label(String inn, String name) {
        if (name != null && !name.isBlank()) return name.trim();
        return inn == null || inn.isBlank() ? "(юрлицо не указано)" : "ИНН " + inn;
    }

    /** Названия через запятую (для подсказок, таблиц, логов). */
    public static String joinNames(Collection<AgentOrgDto> orgs) {
        if (orgs == null || orgs.isEmpty()) return "";
        return orgs.stream().map(AgentOrgDto::displayName).collect(Collectors.joining(", "));
    }

    public static List<AgentOrgDto> ofInns(Collection<String> inns) {
        return inns == null ? List.of() : inns.stream().map(i -> new AgentOrgDto(i, null)).toList();
    }
}
