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
 * из окна настроек (agent.yml) применяется без перезапуска службы.
 */
@Component
public class CollectScheduler implements SchedulingConfigurer {
    private static final Logger log = LoggerFactory.getLogger(CollectScheduler.class);

    private final CollectorService collector;
    private final OfdProperties props;
    private final OrgNameService orgNames;

    public CollectScheduler(CollectorService collector, OfdProperties props, OrgNameService orgNames) {
        this.collector = collector;
        this.props = props;
        this.orgNames = orgNames;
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
        registrar.addTriggerTask(this::scheduled, new DynamicCronTrigger(props));
    }

    public void scheduled() {
        if (props.getScheduler().isEnabled()) {
            collector.collect();
        }
    }

    /** Cron-триггер, который каждый раз берёт текущее выражение из настроек. */
    static final class DynamicCronTrigger implements Trigger {
        private final OfdProperties props;

        DynamicCronTrigger(OfdProperties props) {
            this.props = props;
        }

        @Override
        public Instant nextExecution(TriggerContext ctx) {
            Instant base = ctx.lastCompletion() != null ? ctx.lastCompletion() : Instant.now();
            return next(props.getScheduler().getCron(), base);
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
