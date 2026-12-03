package ru.ofd.agentui;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AgentConfigTest {

    static final String YML = "\uFEFF# Конфигурация агента ОФД\n"
            + "server:\n"
            + "  port: 18500\n"
            + "agent:\n"
            + "  id: '5b1e7c3a-9d42-4f0e-8a61-2c3d4e5f6a7b'\n"
            + "  name: 'RDP-SAMARA-01'\n"
            + "  # Общий секрет с центральным приложением\n"
            + "  token: 'demo-token-0123456789abcdef'\n"
            + "  allowed-ips: '192.168.31.196' # IP центра\n"
            + "ofd:\n"
            + "  mode: live\n"
            + "  api-key: 'old-key'\n"
            + "  inn: '635001808204'\n"
            + "  scheduler:\n"
            + "    enabled: true\n"
            + "    cron: '0 */15 * * * *'\n";

    @Test
    void loadsAgentYml(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("agent.yml"), YML, StandardCharsets.UTF_8);
        AgentConfig c = AgentConfig.load(dir);
        assertThat(c.agentId).isEqualTo("5b1e7c3a-9d42-4f0e-8a61-2c3d4e5f6a7b");
        assertThat(c.agentName).isEqualTo("RDP-SAMARA-01");
        assertThat(c.port).isEqualTo(18500);
        assertThat(c.allowedIps).containsExactly("192.168.31.196");
        assertThat(c.inns).containsExactly("635001808204");
        assertThat(c.apiKey).isEqualTo("old-key");
        assertThat(AgentConfig.intervalMinutes(c.cron)).isEqualTo(15);
    }

    @Test
    void tokenFallsBackToTokenFileAndPlaceholdersAreIgnored(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("agent.yml"), "agent:\n  token: ${AGENT_TOKEN:}\nofd:\n  api-key: ${OFD_API_KEY:}\n");
        Files.createDirectories(dir.resolve("data"));
        Files.writeString(dir.resolve("data/agent-token.txt"), "file-token-0123456789\r\n");
        AgentConfig c = AgentConfig.load(dir);
        assertThat(c.token).isEqualTo("file-token-0123456789");
        assertThat(c.apiKey).isEmpty();
    }

    @Test
    void patchKeepsCommentsAndOtherKeys() {
        String out = AgentConfig.patch(YML, "new-key-'x'", List.of("635001808204", "6316000000"),
                List.of("192.168.31.196", "10.10.50.0/24"), AgentConfig.cronForMinutes(10));
        assertThat(out).contains("# Конфигурация агента ОФД").contains("# Общий секрет с центральным приложением")
                .contains("token: 'demo-token-0123456789abcdef'")
                .contains("api-key: 'new-key-''x'''")
                .contains("inn: '635001808204,6316000000'")
                .contains("allowed-ips: '192.168.31.196,10.10.50.0/24'").contains("# IP центра")
                .contains("cron: '0 */10 * * * *'")
                .contains("enabled: true");
        AgentConfig c = new AgentConfig(Path.of("."));
        c.parse(out);
        assertThat(c.apiKey).isEqualTo("new-key-'x'");
        assertThat(c.inns).containsExactly("635001808204", "6316000000");
    }

    @Test
    void patchAddsMissingKeys() {
        String out = AgentConfig.patch("server:\n  port: 18500\n", "k", List.of("635001808204"), List.of("1.2.3.4"),
                "0 0 * * * *");
        AgentConfig c = new AgentConfig(Path.of("."));
        c.parse(out);
        assertThat(c.port).isEqualTo(18500);
        assertThat(c.apiKey).isEqualTo("k");
        assertThat(c.allowedIps).containsExactly("1.2.3.4");
        assertThat(c.cron).isEqualTo("0 0 * * * *");
    }

    @Test
    void cronAndInterval() {
        assertThat(AgentConfig.cronForMinutes(5)).isEqualTo("0 */5 * * * *");
        assertThat(AgentConfig.intervalMinutes("0 */30 * * * *")).isEqualTo(30);
        assertThat(AgentConfig.intervalMinutes(AgentConfig.cronForMinutes(60))).isEqualTo(60);
        assertThat(AgentConfig.intervalMinutes(AgentConfig.cronForMinutes(180))).isEqualTo(180);
        assertThat(AgentConfig.split(" a, b ;c ")).containsExactly("a", "b", "c");
    }

    @Test
    void saveWritesFileAtomically(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("agent.yml"), YML, StandardCharsets.UTF_8);
        AgentConfig c = AgentConfig.load(dir);
        c.save("k2", List.of("6316000000"), List.of("192.168.31.196"), AgentConfig.cronForMinutes(30));
        AgentConfig again = AgentConfig.load(dir);
        assertThat(again.apiKey).isEqualTo("k2");
        assertThat(again.inns).containsExactly("6316000000");
        assertThat(AgentConfig.intervalMinutes(again.cron)).isEqualTo(30);
        assertThat(Files.exists(dir.resolve("agent.yml.tmp"))).isFalse();
    }

    @Test
    void ipValidation() {
        assertThat(IpList.validate(List.of("192.168.31.196", "10.10.50.0/24", "::1"))).isNull();
        assertThat(IpList.validate(List.of())).contains("хотя бы один");
        assertThat(IpList.validate(List.of("192.168.31.300"))).contains("Неверный IP-адрес");
        assertThat(IpList.validate(List.of("10.0.0.0/33"))).contains("Неверная маска");
        assertThat(IpList.validate(List.of("центр"))).contains("Неверный IP-адрес");
    }
}
