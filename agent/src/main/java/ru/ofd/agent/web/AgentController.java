package ru.ofd.agent.web;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.ofd.agent.collect.AdaptiveCollectSchedule;
import ru.ofd.agent.collect.CollectorService;
import ru.ofd.agent.store.AgentStore;
import ru.ofd.marking.contract.AgentApi;
import ru.ofd.marking.contract.OfdTime;
import ru.ofd.marking.contract.AgentFnsErrorDto;
import ru.ofd.marking.contract.AgentKktDto;
import ru.ofd.marking.contract.FnsErrorPageDto;
import ru.ofd.marking.contract.AgentReceiptDto;
import ru.ofd.marking.contract.AgentStatusDto;
import ru.ofd.marking.contract.CollectResultDto;
import ru.ofd.marking.contract.ReceiptPageDto;

/** HTTP API агента для центрального приложения (контракт — {@link AgentApi}). */
@RestController
public class AgentController {

    private final CollectorService collector;
    private final AgentStore store;
    private final AdaptiveCollectSchedule schedule;

    public AgentController(CollectorService collector, AgentStore store, AdaptiveCollectSchedule schedule) {
        this.collector = collector;
        this.store = store;
        this.schedule = schedule;
    }

    @GetMapping(AgentApi.HEALTH)
    public Map<String, Object> health() {
        AgentStatusDto st = collector.status();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", "UP");
        m.put("api", AgentApi.VERSION);
        m.put("version", CollectorService.VERSION);
        m.put("timeModel", OfdTime.TIME_MODEL);
        m.put("collecting", st.collecting());
        m.put("lastRunStatus", st.lastRunStatus());
        m.put("lastRunError", st.lastCollectError());
        m.put("lastRunFinishedAt", st.lastCollectFinishedAt());
        m.put("nextRunAt", st.nextRunAt());
        m.put("collectCron", schedule.effectiveCron());
        m.put("collectSlowed", schedule.isSlowed());
        return m;
    }

    @GetMapping(AgentApi.STATUS)
    public AgentStatusDto status() {
        return collector.status();
    }

    @GetMapping(AgentApi.KKTS)
    public List<AgentKktDto> kkts() {
        return store.kkts();
    }

    @GetMapping(AgentApi.RECEIPTS)
    public ReceiptPageDto receipts(@RequestParam(defaultValue = "0") long after,
                                   @RequestParam(defaultValue = "" + AgentApi.DEFAULT_PAGE_SIZE) int limit) {
        int size = Math.max(1, Math.min(limit, AgentApi.MAX_PAGE_SIZE));
        long maxSeq = store.maxSeq();
        // Берём на 1 больше, чтобы честно определить hasMore.
        List<AgentReceiptDto> rows = store.receiptsAfter(Math.max(0, after), size + 1);
        boolean hasMore = rows.size() > size;
        List<AgentReceiptDto> page = hasMore ? rows.subList(0, size) : rows;
        long next = page.isEmpty() ? Math.max(0, after) : page.get(page.size() - 1).seq();
        return new ReceiptPageDto(store.instanceId(), page, next, hasMore, maxSeq);
    }

    @GetMapping(AgentApi.FNS_ERRORS)
    public FnsErrorPageDto fnsErrors(@RequestParam(defaultValue = "0") long after,
                                     @RequestParam(defaultValue = "" + AgentApi.DEFAULT_PAGE_SIZE) int limit) {
        int size = Math.max(1, Math.min(limit, AgentApi.MAX_PAGE_SIZE));
        long maxSeq = store.maxFnsErrorSeq();
        List<AgentFnsErrorDto> rows = store.fnsErrorsAfter(Math.max(0, after), size + 1);
        boolean hasMore = rows.size() > size;
        List<AgentFnsErrorDto> page = hasMore ? rows.subList(0, size) : rows;
        long next = page.isEmpty() ? Math.max(0, after) : page.get(page.size() - 1).seq();
        return new FnsErrorPageDto(store.instanceId(), page, next, hasMore, maxSeq);
    }

    @PostMapping(AgentApi.COLLECT)
    public CollectResultDto collect() {
        boolean started = collector.startAsync();
        return new CollectResultDto(started, true, started ? "Сбор запущен" : "Сбор уже идёт");
    }
}
