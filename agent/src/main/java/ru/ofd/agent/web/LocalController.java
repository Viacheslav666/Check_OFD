package ru.ofd.agent.web;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import ru.ofd.agent.collect.AdaptiveCollectSchedule;
import ru.ofd.agent.collect.CollectorService;
import ru.ofd.agent.config.AgentProperties;
import ru.ofd.agent.config.OfdProperties;
import ru.ofd.agent.security.AllowlistHolder;
import ru.ofd.marking.contract.AgentOrgDto;
import ru.ofd.marking.contract.AgentStatusDto;

/**
 * Локальное API для значка в трее и окна настроек (только 127.0.0.1, см. AgentSecurityFilter).
 * Без секретов: ни ключа ОФД, ни токена агента здесь нет.
 */
@RestController
public class LocalController {

    public static final String STATUS = "/local/v1/status";

    private final CollectorService collector;
    private final OfdProperties ofd;
    private final AgentProperties agent;
    private final AllowlistHolder allowlist;
    private final AdaptiveCollectSchedule schedule;
    private final int port;

    public LocalController(CollectorService collector, OfdProperties ofd, AgentProperties agent, AllowlistHolder allowlist,
                           AdaptiveCollectSchedule schedule, @Value("${server.port:18500}") int port) {
        this.collector = collector;
        this.ofd = ofd;
        this.agent = agent;
        this.allowlist = allowlist;
        this.schedule = schedule;
        this.port = port;
    }

    @GetMapping(STATUS)
    public Map<String, Object> status() {
        AgentStatusDto st = collector.status();
        List<AgentOrgDto> orgs = st.orgsOrInns();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("agentId", st.agentId());
        m.put("agentName", st.agentName());
        m.put("version", st.version());
        m.put("mode", st.mode());
        m.put("apiKeyConfigured", st.apiKeyConfigured());
        m.put("orgs", orgs);
        m.put("orgsText", AgentOrgDto.joinNames(orgs));
        m.put("kktCount", st.kktCount());
        m.put("receiptsStored", st.receiptsStored());
        m.put("collecting", st.collecting());
        m.put("lastCollectSuccessAt", st.lastCollectSuccessAt());
        m.put("lastCollectFinishedAt", st.lastCollectFinishedAt());
        m.put("lastCollectError", st.lastCollectError());
        m.put("lastRunStatus", st.lastRunStatus());
        m.put("collectedUpTo", st.collectedUpTo());
        m.put("port", port);
        m.put("allowedIps", allowlist.entries());
        m.put("cron", schedule.effectiveCron());
        m.put("configuredCron", ofd.getScheduler().getCron());
        m.put("collectSlowed", schedule.isSlowed());
        m.put("nextRunAt", st.nextRunAt());
        m.put("schedulerEnabled", ofd.getScheduler().isEnabled());
        m.put("serverTime", Instant.now());
        return m;
    }
}
