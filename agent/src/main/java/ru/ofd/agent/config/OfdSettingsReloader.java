package ru.ofd.agent.config;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;
import ru.ofd.agent.security.AllowlistReloader;

/**
 * Горячее применение настроек ОФД из agent.yml (окно «Настройки агента» сохраняет файл — служба подхватывает
 * изменения за ~10 с без перезапуска): ofd.api-key, ofd.inn, ofd.scheduler.*, таймауты и паузы 429, ofd.org-names.
 * Значения с плейсхолдерами ${...} пропускаются (их задаёт окружение). Ключ ОФД в лог не пишется.
 */
@Component
public class OfdSettingsReloader implements Consumer<Map<?, ?>> {
    private static final Logger log = LoggerFactory.getLogger(OfdSettingsReloader.class);

    private final OfdProperties props;

    public OfdSettingsReloader(OfdProperties props, AllowlistReloader reloader) {
        this.props = props;
        reloader.addListener(this);
    }

    @Override
    public void accept(Map<?, ?> root) {
        Object ofdNode = root.get("ofd");
        if (!(ofdNode instanceof Map<?, ?> ofd)) return;
        String key = str(get(ofd, "api-key", "apiKey"));
        if (usable(key) && !key.equals(props.getApiKey())) {
            props.setApiKey(key);
            log.info("Ключ API ОФД обновлён из agent.yml (применён без перезапуска)");
        }
        String inn = str(ofd.get("inn"));
        if (usable(inn) && !inn.equals(props.getInn())) {
            for (String i : inn.split("[,;\\s]+")) {
                if (!i.isBlank() && !i.trim().matches("^\\d{10}(\\d{2})?$")) {
                    log.error("ИНН в agent.yml неверный ('{}'), список юрлиц не изменён", i.trim());
                    return;
                }
            }
            String before = props.getInns().toString();
            props.setInn(inn);
            log.info("Список юрлиц обновлён из agent.yml: {} -> {}", before, props.getInns());
        }
        Object sched = ofd.get("scheduler");
        if (sched instanceof Map<?, ?> sm) {
            String cron = str(sm.get("cron"));
            if (usable(cron) && !cron.equals(props.getScheduler().getCron())) {
                if (CronExpression.isValidExpression(cron)) {
                    log.info("Расписание сбора обновлено: «{}» -> «{}»", props.getScheduler().getCron(), cron);
                    props.getScheduler().setCron(cron);
                } else {
                    log.error("Расписание в agent.yml неверное ('{}'), оставляю «{}»", cron, props.getScheduler().getCron());
                }
            }
            Object en = sm.get("enabled");
            if (en != null && usable(en.toString())) {
                boolean b = Boolean.parseBoolean(en.toString());
                if (b != props.getScheduler().isEnabled()) {
                    props.getScheduler().setEnabled(b);
                    log.info("Сбор по расписанию {}", b ? "включён" : "выключен");
                }
            }
            String slow = str(get(sm, "slow-cron", "slowCron"));
            if (usable(slow) && !slow.equals(props.getScheduler().getSlowCron())) {
                if (CronExpression.isValidExpression(slow)) {
                    log.info("Замедленное расписание обновлено: «{}» -> «{}»", props.getScheduler().getSlowCron(), slow);
                    props.getScheduler().setSlowCron(slow);
                } else {
                    log.error("Замедленное расписание в agent.yml неверное ('{}'), оставляю «{}»",
                            slow, props.getScheduler().getSlowCron());
                }
            }
            Integer runs = intOrNull(get(sm, "consecutive-429-runs", "consecutive429Runs"));
            if (runs != null && runs > 0 && runs != props.getScheduler().getConsecutive429Runs()) {
                props.getScheduler().setConsecutive429Runs(runs);
                log.info("Порог запусков с HTTP 429 для замедления сбора: {}", runs);
            }
            Integer clean = intOrNull(get(sm, "clean-runs-to-restore", "cleanRunsToRestore"));
            if (clean != null && clean > 0 && clean != props.getScheduler().getCleanRunsToRestore()) {
                props.getScheduler().setCleanRunsToRestore(clean);
                log.info("Запусков без HTTP 429 для возврата интервала: {}", clean);
            }
        }
        applyPositive(get(ofd, "connect-timeout-seconds", "connectTimeoutSeconds"), props.getConnectTimeoutSeconds(),
                props::setConnectTimeoutSeconds, "Таймаут соединения с ОФД");
        applyPositive(get(ofd, "read-timeout-seconds", "readTimeoutSeconds"), props.getReadTimeoutSeconds(),
                props::setReadTimeoutSeconds, "Таймаут ответа ОФД");
        applyPositive(get(ofd, "retry-after-cap-seconds", "retryAfterCapSeconds"), props.getRetryAfterCapSeconds(),
                props::setRetryAfterCapSeconds, "Потолок Retry-After");
        applyPositive(get(ofd, "max-run-seconds", "maxRunSeconds"), props.getMaxRunSeconds(),
                props::setMaxRunSeconds, "Предел длительности сбора");
        Integer networkRetry = intOrNull(get(ofd, "network-retry-seconds", "networkRetrySeconds"));
        if (networkRetry != null && networkRetry >= 0 && networkRetry != props.getNetworkRetrySeconds()) {
            props.setNetworkRetrySeconds(networkRetry);
            log.info("Повтор после сетевой ошибки: {} с", networkRetry);
        }
        String backoff = backoffText(get(ofd, "rate-limit-backoff-seconds", "rateLimitBackoffSeconds"));
        if (usable(backoff) && !backoff.equals(props.getRateLimitBackoffSeconds())) {
            props.setRateLimitBackoffSeconds(backoff);
            log.info("Паузы при HTTP 429 без Retry-After: {} с", backoff);
        }
        Object names = get(ofd, "org-names", "orgNames");
        if (names instanceof Map<?, ?> nm) {
            Map<String, String> m = new LinkedHashMap<>();
            nm.forEach((k, v) -> {
                if (k != null && v != null && !v.toString().isBlank()) m.put(k.toString(), v.toString().trim());
            });
            if (!Objects.equals(m, props.getOrgNames())) {
                props.setOrgNames(m);
                log.info("Ручные названия юрлиц обновлены ({} шт.)", m.size());
            }
        }
    }

    private static Object get(Map<?, ?> m, String a, String b) {
        return m.containsKey(a) ? m.get(a) : m.get(b);
    }

    private static String str(Object o) {
        return o == null ? null : o.toString().trim();
    }

    private static boolean usable(String v) {
        return v != null && !v.isEmpty() && !v.contains("${");
    }

    private static Integer intOrNull(Object o) {
        if (o == null) return null;
        String s = o.toString().trim();
        if (!usable(s)) return null;
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String backoffText(Object o) {
        if (o instanceof List<?> list) {
            StringBuilder b = new StringBuilder();
            for (Object item : list) {
                if (item == null) continue;
                if (!b.isEmpty()) b.append(',');
                b.append(item.toString().trim());
            }
            return b.toString();
        }
        return str(o);
    }

    private static void applyPositive(Object raw, int current, IntConsumer set, String label) {
        Integer n = intOrNull(raw);
        if (n != null && n > 0 && n != current) {
            set.accept(n);
            log.info("{}: {} с", label, n);
        }
    }
}
