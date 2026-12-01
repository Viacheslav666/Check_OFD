package ru.ofd.marking.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

class AgentRegistrationsTest {

    final ObjectMapper mapper = new ObjectMapper();

    private AgentRegistrationDto ok() {
        return new AgentRegistrationDto(AgentRegistrationDto.FORMAT, 1, "5b1e7c3a-9d42-4f0e-8a61-2c3d4e5f6a7b",
                "RDP-SAMARA-01", "RDP-SAMARA-01", List.of("192.168.31.40", "rdp-samara.local"), 18500, false,
                "demo-token-0123456789abcdef", null, List.of(new AgentOrgDto("635001808204", "ООО «Северный ветер»")),
                "2.2.0", "v1", List.of("192.168.31.196"), "2026-12-01T21:29:03+04:00");
    }

    @Test
    void validFilePasses() {
        assertThat(AgentRegistrations.validate(ok())).isEmpty();
    }

    @Test
    void invalidFieldsAreReportedInRussian() {
        AgentRegistrationDto r = new AgentRegistrationDto(AgentRegistrationDto.FORMAT, 9, "", "", null,
                List.of("http://x y"), 70000, false, "short", null, List.of(new AgentOrgDto("12", null)), null, null,
                null, null);
        assertThat(AgentRegistrations.validate(r)).anyMatch(e -> e.contains("версия"))
                .anyMatch(e -> e.contains("ID агента")).anyMatch(e -> e.contains("Имя агента"))
                .anyMatch(e -> e.contains("Неверный адрес")).anyMatch(e -> e.contains("Порт"))
                .anyMatch(e -> e.contains("Токен")).anyMatch(e -> e.contains("ИНН"));
        assertThat(AgentRegistrations.validate(null)).hasSize(1);
    }

    @Test
    void ofdKeyIsDetectedAtAnyDepth() throws Exception {
        assertThat(AgentRegistrations.containsOfdKey(mapper.valueToTree(ok()))).isFalse();
        assertThat(AgentRegistrations.containsOfdKey(mapper.readTree("{\"a\":{\"b\":[{\"api-key\":\"x\"}]}}"))).isTrue();
        assertThat(AgentRegistrations.containsOfdKey(mapper.readTree("{\"AuthToken\":\"x\"}"))).isTrue();
        assertThat(AgentRegistrations.containsOfdKey(mapper.readTree("{\"ApiKey\":\"x\"}"))).isTrue();
    }

    @Test
    void namesFallBackToInn() {
        assertThat(AgentOrgDto.label("635001808204", null)).isEqualTo("ИНН 635001808204");
        assertThat(AgentOrgDto.label("635001808204", "ООО «Северный ветер»")).isEqualTo("ООО «Северный ветер»");
        assertThat(AgentOrgDto.joinNames(List.of(new AgentOrgDto("1", "А"), new AgentOrgDto("6316000000", null))))
                .isEqualTo("А, ИНН 6316000000");
    }
}
