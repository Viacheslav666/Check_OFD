package ru.ofd.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ru.ofd.agent.config.OfdProperties;
import ru.ofd.agent.config.OfdSettingsReloader;
import ru.ofd.agent.security.AllowlistHolder;
import ru.ofd.agent.security.AllowlistReloader;

/** Окно настроек сохраняет agent.yml — ключ, ИНН, интервал и названия применяются без перезапуска службы. */
class OfdSettingsReloaderTest {

    @TempDir Path dir;

    @Test
    void appliesKeyInnsCronAndNamesOnFileChange() throws Exception {
        Path yml = dir.resolve("agent.yml");
        write(yml, """
                agent:
                  allowed-ips: '192.168.31.196'
                ofd:
                  api-key: 'old-key-0000'
                  inn: '635001808204'
                  scheduler:
                    cron: '0 */15 * * * *'
                """, 1);
        OfdProperties props = new OfdProperties();
        props.setApiKey("old-key-0000");
        props.setInn("635001808204");
        AllowlistHolder holder = new AllowlistHolder(List.of("192.168.31.196"));
        AllowlistReloader reloader = new AllowlistReloader(holder, List.of(yml));
        new OfdSettingsReloader(props, reloader);

        write(yml, """
                agent:
                  allowed-ips: '192.168.31.196,10.0.0.5'
                ofd:
                  api-key: 'new-key-1111'
                  inn: '635001808204, 6316000000'
                  org-names:
                    '6316000000': 'АО Тест'
                  connect-timeout-seconds: 12
                  read-timeout-seconds: 45
                  retry-after-cap-seconds: 90
                  rate-limit-backoff-seconds: '4,8,16'
                  max-run-seconds: 120
                  network-retry-seconds: 60
                  scheduler:
                    enabled: true
                    cron: '0 */5 * * * *'
                    slow-cron: '0 */30 * * * *'
                    consecutive-429-runs: 4
                    clean-runs-to-restore: 5
                """, 2);
        assertThat(reloader.checkNow()).isTrue();
        assertThat(holder.entries()).contains("10.0.0.5");
        assertThat(props.getApiKey()).isEqualTo("new-key-1111");
        assertThat(props.getInns()).containsExactly("635001808204", "6316000000");
        assertThat(props.getScheduler().getCron()).isEqualTo("0 */5 * * * *");
        assertThat(props.getScheduler().isEnabled()).isTrue();
        assertThat(props.getOrgNames()).containsEntry("6316000000", "АО Тест");
        assertThat(props.getConnectTimeoutSeconds()).isEqualTo(12);
        assertThat(props.getReadTimeoutSeconds()).isEqualTo(45);
        assertThat(props.getRetryAfterCapSeconds()).isEqualTo(90);
        assertThat(props.getRateLimitBackoffSeconds()).isEqualTo("4,8,16");
        assertThat(props.getMaxRunSeconds()).isEqualTo(120);
        assertThat(props.getNetworkRetrySeconds()).isEqualTo(60);
        assertThat(props.getScheduler().getSlowCron()).isEqualTo("0 */30 * * * *");
        assertThat(props.getScheduler().getConsecutive429Runs()).isEqualTo(4);
        assertThat(props.getScheduler().getCleanRunsToRestore()).isEqualTo(5);

        // Неверные значения не применяются, прежние остаются
        write(yml, """
                ofd:
                  api-key: '${OFD_API_KEY:}'
                  inn: '12345'
                  scheduler:
                    cron: 'каждые 5 минут'
                """, 3);
        reloader.checkNow();
        assertThat(props.getApiKey()).isEqualTo("new-key-1111");
        assertThat(props.getInns()).containsExactly("635001808204", "6316000000");
        assertThat(props.getScheduler().getCron()).isEqualTo("0 */5 * * * *");
    }

    @Test
    void dynamicTriggerUsesCurrentCron() throws Exception {
        var m = Class.forName("ru.ofd.agent.collect.CollectScheduler$DynamicCronTrigger")
                .getDeclaredMethod("next", String.class, Instant.class);
        m.setAccessible(true);
        Instant base = ZonedDateTime.of(2026, 12, 1, 10, 1, 0, 0, ZoneId.systemDefault()).toInstant();
        Instant n5 = (Instant) m.invoke(null, "0 */5 * * * *", base);
        Instant n15 = (Instant) m.invoke(null, "0 */15 * * * *", base);
        Instant bad = (Instant) m.invoke(null, "мусор", base);
        assertThat(n5).isEqualTo(base.plusSeconds(4 * 60));
        assertThat(n15).isEqualTo(base.plusSeconds(14 * 60));
        assertThat(bad).isEqualTo(n15); // неверное выражение — по умолчанию каждые 15 минут
    }

    private static void write(Path p, String text, int tick) throws Exception {
        Files.writeString(p, text, StandardCharsets.UTF_8);
        Files.setLastModifiedTime(p, FileTime.from(Instant.parse("2026-01-01T00:00:00Z").plusSeconds(tick)));
    }
}
