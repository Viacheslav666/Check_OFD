package ru.ofd.marking.supervisors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ru.ofd.marking.config.CentralProperties;
import ru.ofd.marking.service.SettingsService;

import java.time.Duration;
import java.time.Instant;

/** Периодический импорт точек монитора ЕСМ (по умолчанию выключен; интервал — esm_import_interval_minutes). */
@Component
public class EsmImportScheduler {

    private static final Logger log = LoggerFactory.getLogger(EsmImportScheduler.class);

    private final EsmImportService imports;
    private final SettingsService settings;
    private final CentralProperties props;

    public EsmImportScheduler(EsmImportService imports, SettingsService settings, CentralProperties props) {
        this.imports = imports;
        this.settings = settings;
        this.props = props;
    }

    @Scheduled(fixedDelay = 300_000, initialDelay = 120_000)
    public void tick() {
        if (!props.isPollEnabled() || !settings.flag(EsmImportService.ENABLED, false)) {
            return;
        }
        String last = settings.get(EsmImportService.LAST_AT, "");
        if (!last.isBlank()) {
            try {
                if (Duration.between(Instant.parse(last), Instant.now()).toMinutes() < imports.interval()) {
                    return;
                }
            } catch (Exception ignored) {
                // битая отметка — импортируем
            }
        }
        try {
            imports.pullFromMonitor();
        } catch (Exception e) {
            log.warn("Монитор ЕСМ: импорт точек не удался: {}", e.getMessage());
        }
    }
}
