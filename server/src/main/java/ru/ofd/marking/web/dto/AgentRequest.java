package ru.ofd.marking.web.dto;

/**
 * Создание/изменение агента в ЛК.
 * Пустые token и rdpPassword при изменении не затирают сохранённые значения.
 * {@code clearRdpPassword=true} стирает пароль RDP.
 */
public record AgentRequest(String name, String host, Integer port, Boolean useTls, String token, Boolean enabled,
                           String comment, String rdpHost, String rdpLogin, String rdpPassword,
                           Boolean clearRdpPassword) {
    public AgentRequest(String name, String host, Integer port, Boolean useTls, String token, Boolean enabled,
                        String comment) {
        this(name, host, port, useTls, token, enabled, comment, null, null, null, null);
    }
}
