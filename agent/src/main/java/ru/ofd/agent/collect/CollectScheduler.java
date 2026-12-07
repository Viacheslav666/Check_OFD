package ru.ofd.agent.collect;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.Trigger;
import org.springframework.scheduling.TriggerContext;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;
import ru.ofd.agent.config.OfdProperties;
import ru.ofd.agent.orgs.OrgNameService;
import ru.ofd.marking.contract.AgentOrgDto;

/**
 * Сбор по расписанию ofd.scheduler.cron. Расписание перечитывается перед каждым запуском, поэтому новый интервал
 * из окна настроек (agent.yml) и переход 15↔30 минут из-за HTTP 429 применяются без перезапуска службы.
 * Тик только стартует сбор и сразу освобождает поток планировщика: зависший запуск не отменяет следующие тики.
 */
@Component
public class CollectScheduler implements SchedulingConfigurer {
    private static final Logger log = LoggerFactory.getLogger(CollectScheduler.class);

    private final CollectorService collector;
    private final OfdProperties props;
    private final OrgNameService orgNames;
    private final AdaptiveCollectSchedule schedule;

    public CollectScheduler(CollectorService collector, OfdProperties props, OrgNameService orgNames,
                            AdaptiveCollectSchedule schedule) {
        this.collector = collector;
        this.props = props;
        this.orgNames = orgNames;
        this.schedule = schedule;
        schedule.setRetryAction(() -> {
            if (props.getScheduler().isEnabled()) {
                log.info("Повторный сбор после сбоя сети");
                collector.startAsync();
            }
        });
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        if (props.isSyncOnStartup()) {
            log.info("Первый сбор после старта (режим {}, юрлица: {})", props.getMode(), AgentOrgDto.joinNames(orgNames.orgs()));
            collector.startAsync();
        }
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addTriggerTask(this::scheduled, new DynamicCronTrigger(schedule));
    }

    public void scheduled() {
        if (!props.getScheduler().isEnabled()) return;
        if (!collector.startAsync()) {
            log.info("Сбор ещё выполняется — этот тик расписания не запустил второй сбор");
        }
    }

    /** Cron-триггер, который каждый раз берёт текущее выражение: обычное или замедленное из-за HTTP 429. */
    static final class DynamicCronTrigger implements Trigger {
        private final AdaptiveCollectSchedule schedule;

        DynamicCronTrigger(AdaptiveCollectSchedule schedule) {
            this.schedule = schedule;
        }

        @Override
        public Instant nextExecution(TriggerContext ctx) {
            Instant base = ctx.lastCompletion() != null ? ctx.lastCompletion() : Instant.now();
            return next(schedule.effectiveCron(), base);
        }

        static Instant next(String cron, Instant after) {
            CronExpression expr;
            try {
                expr = CronExpression.parse(cron);
            } catch (IllegalArgumentException e) {
                expr = CronExpression.parse("0 */15 * * * *");
            }
            ZonedDateTime n = expr.next(after.atZone(ZoneId.systemDefault()));
            return n == null ? null : n.toInstant();
        }
    }
}
