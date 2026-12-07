package ru.ofd.agent.orgs;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import ru.ofd.agent.config.OfdProperties;
import ru.ofd.agent.store.AgentStore;
import ru.ofd.marking.contract.AgentOrgDto;
import ru.ofd.marking.ofd.OfdKeyChecker;
import ru.ofd.marking.ofd.dto.OfdKktDto;

/**
 * Названия юрлиц вместо ИНН: ручное название из agent.yml (ofd.org-names) → кэш из ОФД (тег 1048 из чеков)
 * → «ИНН …», если названия ещё нет. Кэш хранится в локальной БД агента (таблица agent_org).
 */
@Service
public class OrgNameService {
    private static final Logger log = LoggerFactory.getLogger(OrgNameService.class);
    /** Не дёргать ОФД за названием одного ИНН чаще, чем раз в 6 часов. */
    static final Duration LOOKUP_COOLDOWN = Duration.ofHours(6);

    private final AgentStore store;
    private final OfdProperties props;
    private final Map<String, String> cache = new ConcurrentHashMap<>();
    private final Map<String, Instant> lastLookup = new ConcurrentHashMap<>();
    private final AtomicBoolean lookupRunning = new AtomicBoolean();

    public OrgNameService(AgentStore store, OfdProperties props) {
        this.store = store;
        this.props = props;
        cache.putAll(store.orgNames());
    }

    /** Название юрлица или null. */
    public String name(String inn) {
        if (inn == null) return null;
        String manual = props.getOrgNames() == null ? null : props.getOrgNames().get(inn);
        if (manual != null && !manual.isBlank()) return manual.trim();
        return cache.get(inn);
    }

    /** Для человека: название, а без него — «ИНН …». */
    public String label(String inn) {
        return AgentOrgDto.label(inn, name(inn));
    }

    /** Юрлица из конфигурации агента с названиями. */
    public List<AgentOrgDto> orgs() {
        return props.getInns().stream().map(i -> new AgentOrgDto(i, name(i))).toList();
    }

    /** Запомнить название, пришедшее из ОФД (например, поле User чека). */
    public void remember(String inn, String name, String source) {
        if (inn == null || name == null || name.isBlank()) return;
        String n = name.trim();
        if (n.equals(cache.get(inn))) return;
        cache.put(inn, n);
        try {
            if (store.saveOrgName(inn, n, source)) log.info("Юрлицо ИНН {}: название из ОФД — «{}»", inn, n);
        } catch (Exception e) {
            log.warn("Не удалось сохранить название юрлица ИНН {}: {}", inn, e.getMessage());
        }
    }

    public boolean hasName(String inn) {
        return name(inn) != null;
    }

    /**
     * Для ИНН без названия спросить ОФД (последний чек одной из касс). Только в режиме live, не чаще раза в 6 часов на ИНН.
     */
    public void lookupMissing(Map<String, List<OfdKktDto>> kktsByInn) {
        if (props.getMode() != OfdProperties.Mode.live) return;
        if (!lookupRunning.compareAndSet(false, true)) return;
        try {
            Instant now = Instant.now();
            OfdKeyChecker checker = null;
            for (Map.Entry<String, List<OfdKktDto>> e : kktsByInn.entrySet()) {
                if (Thread.currentThread().isInterrupted()) break;
                String inn = e.getKey();
                if (hasName(inn) || e.getValue().isEmpty()) continue;
                Instant last = lastLookup.get(inn);
                if (last != null && Duration.between(last, now).compareTo(LOOKUP_COOLDOWN) < 0) continue;
                lastLookup.put(inn, now);
                if (checker == null) {
                    checker = new OfdKeyChecker(props.getBaseUrl(), Math.max(props.getRateLimitMs(), 1),
                            Duration.ofSeconds(Math.max(1, props.getConnectTimeoutSeconds())),
                            Duration.ofSeconds(Math.max(1, props.getReadTimeoutSeconds())));
                }
                checker.findName(props.getApiKey(), inn, e.getValue()).ifPresent(n -> remember(inn, n, "ofd-lookup"));
            }
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
            log.warn("Не удалось узнать названия юрлиц в ОФД: {}", ex.getMessage());
        } finally {
            lookupRunning.set(false);
        }
    }
}
