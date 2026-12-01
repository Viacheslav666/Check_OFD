package ru.ofd.agentui;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class YamlPatcherTest {

    @Test
    void quoteEscapesSingleQuotes() {
        assertThat(YamlPatcher.quote("a'b")).isEqualTo("'a''b'");
    }

    @Test
    void replacesNestedValueOnly() {
        String y = "agent:\n  name: x\nofd:\n  name: y\n  scheduler:\n    cron: '0 */15 * * * *'\n";
        String out = YamlPatcher.set(y, "ofd.name", "'z'");
        assertThat(out).contains("agent:\n  name: x\n").contains("ofd:\n  name: 'z'\n");
        out = YamlPatcher.set(out, "ofd.scheduler.cron", "'0 */5 * * * *'");
        assertThat(out).contains("    cron: '0 */5 * * * *'");
    }

    @Test
    void addsMissingSectionAndKey() {
        String out = YamlPatcher.set("server:\n  port: 1\n", "ofd.scheduler.enabled", "true");
        assertThat(out).contains("ofd:\n").contains("  scheduler:\n").contains("    enabled: true");
        assertThat(out).startsWith("server:\n  port: 1\n");
    }
}
