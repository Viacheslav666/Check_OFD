package ru.ofd.agentui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ru.ofd.marking.contract.AgentRegistrationDto;
import ru.ofd.marking.contract.AgentRegistrations;
import ru.ofd.marking.ofd.OfdKeyChecker;

class StatusAndRegistrationTest {

    final ObjectMapper mapper = new ObjectMapper();
    final Instant now = Instant.parse("2026-12-01T17:30:00Z");

    private JsonNode json(String s) throws Exception {
        return mapper.readTree(s);
    }

    @Test
    void greenWhenLastSyncIsRecent() throws Exception {
        var s = LocalStatusClient.interpret(json("{\"orgsText\":\"ООО «Северный ветер»\",\"cron\":\"0 */15 * * * *\","
                + "\"lastCollectSuccessAt\":\"2026-12-01T17:20:00Z\"}"), now);
        assertThat(s.health()).isEqualTo(LocalStatusClient.Health.OK);
        String tip = LocalStatusClient.tooltip(s);
        assertThat(tip).startsWith("Агент ОФД: Работает\nООО «Северный ветер»\nСинхронизация: ").doesNotContain("ИНН");
        assertThat(tip.length()).isLessThanOrEqualTo(127);
    }

    @Test
    void redOnErrorGreyWhenStaleOrNoData() throws Exception {
        assertThat(LocalStatusClient.interpret(json("{\"lastCollectError\":\"ОФД не принял ключ\"}"), now).health())
                .isEqualTo(LocalStatusClient.Health.ERROR);
        assertThat(LocalStatusClient.interpret(json("{\"collecting\":true}"), now).headline())
                .contains("первый сбор");
        assertThat(LocalStatusClient.interpret(json("{\"cron\":\"0 */15 * * * *\","
                + "\"lastCollectSuccessAt\":\"2026-12-01T16:00:00Z\"}"), now).health())
                .isEqualTo(LocalStatusClient.Health.UNKNOWN);
    }

    @Test
    void tooltipIsCappedFor127Chars() throws Exception {
        String longNames = "ООО «" + "Очень длинное название ".repeat(10) + "»";
        var s = LocalStatusClient.interpret(json("{\"orgsText\":" + mapper.writeValueAsString(longNames)
                + ",\"lastCollectSuccessAt\":\"2026-12-01T17:20:00Z\"}"), now);
        assertThat(LocalStatusClient.tooltip(s)).hasSize(127).endsWith("…");
    }

    private AgentConfig cfg(Path dir) {
        AgentConfig c = new AgentConfig(dir);
        c.agentId = "5b1e7c3a-9d42-4f0e-8a61-2c3d4e5f6a7b";
        c.agentName = "RDP-SAMARA-01";
        c.token = "demo-token-0123456789abcdef";
        c.apiKey = "SECRET-OFD-KEY-0000";
        c.inns = List.of("635001808204", "6316000000");
        c.allowedIps = List.of("192.168.31.196");
        return c;
    }

    @Test
    void registrationFileHasNamesTokenButNeverOfdKey(@TempDir Path dir) throws Exception {
        AgentRegistrationDto r = RegistrationBuilder.build(cfg(dir), Map.of("635001808204", "ООО «Северный ветер»"),
                List.of("172.17.0.1", "10.0.0.5", "192.168.31.40"), "RDP-SAMARA-01", "2.2.0");
        assertThat(r.addresses()).first().isEqualTo("192.168.31.40");
        assertThat(r.orgs().get(0).name()).isEqualTo("ООО «Северный ветер»");
        assertThat(r.orgs().get(1).name()).isNull();
        assertThat(AgentRegistrations.validate(r)).isEmpty();

        Path f = dir.resolve("out/agent-registration.json");
        RegistrationBuilder.write(r, f);
        String text = Files.readString(f, StandardCharsets.UTF_8);
        assertThat(text).contains("check-ofd-agent-registration").contains("demo-token-0123456789abcdef")
                .contains("ООО «Северный ветер»").doesNotContain("SECRET-OFD-KEY").doesNotContain("apiKey").doesNotContain("api-key");
        assertThat(AgentRegistrations.containsOfdKey(mapper.readTree(text.replace("\uFEFF", "")))).isFalse();
    }

    @Test
    void registrationWithoutTokenFailsAndMissingIdIsStable(@TempDir Path dir) {
        AgentConfig c = cfg(dir);
        c.agentId = "";
        AgentRegistrationDto a = RegistrationBuilder.build(c, Map.of(), List.of("10.0.0.5"), "PC1", null);
        AgentRegistrationDto b = RegistrationBuilder.build(c, Map.of(), List.of("10.0.0.5"), "PC1", null);
        assertThat(a.agentId()).isNotBlank().isEqualTo(b.agentId());
        assertThat(AgentRegistrations.validate(a)).isEmpty();
        c.token = "";
        assertThatThrownBy(() -> RegistrationBuilder.build(c, Map.of(), List.of("10.0.0.5"), "PC1", null))
                .hasMessageContaining("токена");
    }

    @Test
    void checkFileRoundTrip() {
        var res = new OfdKeyChecker.Result(true, null, List.of(
                new OfdKeyChecker.Org("635001808204", "ООО «Северный ветер»", 2),
                new OfdKeyChecker.Org("6316000000", null, 1)));
        String text = UiMain.formatCheck(res);
        assertThat(text).startsWith("ok=1\r\n").contains("org=635001808204\tООО «Северный ветер»\t2");
        assertThat(UiMain.parseCheckNames("\uFEFF" + text)).containsExactly(Map.entry("635001808204", "ООО «Северный ветер»"));
    }
}
