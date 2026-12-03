package ru.ofd.marking.contract;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import ru.ofd.marking.ofd.dto.OfdKktDto;

/**
 * ККТ в разрезе организации (ИНН), как её вернул ОФД агенту.
 *
 * @param orgName название юрлица из ОФД (может быть null у старых агентов)
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AgentKktDto(String inn, OfdKktDto kkt, String orgName) {
    public AgentKktDto(String inn, OfdKktDto kkt) {
        this(inn, kkt, null);
    }
}
