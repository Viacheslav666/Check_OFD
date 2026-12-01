package ru.ofd.marking.contract;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * Файл регистрации агента (agent-registration.json): всё, что нужно центру, чтобы добавить агента
 * («Добавить агента из файла»). Создаётся установщиком и кнопкой «Сохранить файл регистрации».
 *
 * <p>Ключа API ОФД в файле НЕТ и быть не должно: он остаётся только в agent.yml на машине клиента.
 * Токен агента в файле есть — это общий секрет агента и центра, файл передают только по защищённому каналу.
 *
 * @param format        всегда {@link #FORMAT}
 * @param formatVersion {@link #FORMAT_VERSION}
 * @param agentId       постоянный ID агента (GUID из agent.id), по нему центр узнаёт повторную регистрацию
 * @param agentName     отображаемое имя (agent.name), например «РДП Самара»
 * @param hostName      имя компьютера
 * @param addresses     IPv4-адреса машины агента (первым — основной); центр пробует их по очереди
 * @param port          порт HTTP API агента
 * @param useTls        true — https
 * @param token         X-Agent-Token
 * @param tlsCertSha256 отпечаток сертификата агента (если включён TLS), иначе null
 * @param orgs          юрлица: ИНН и название из ОФД
 * @param allowedIps    белый список IP агента (чтобы центр сразу видел, пустят ли его)
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AgentRegistrationDto(
        String format,
        Integer formatVersion,
        String agentId,
        String agentName,
        String hostName,
        List<String> addresses,
        Integer port,
        Boolean useTls,
        String token,
        String tlsCertSha256,
        List<AgentOrgDto> orgs,
        String agentVersion,
        String apiVersion,
        List<String> allowedIps,
        String createdAt) {

    public static final String FORMAT = "check-ofd-agent-registration";
    public static final int FORMAT_VERSION = 1;
    public static final String FILE_NAME = "agent-registration.json";
}
