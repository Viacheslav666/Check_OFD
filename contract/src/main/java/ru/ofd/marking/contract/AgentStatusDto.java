package ru.ofd.marking.contract;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;
import java.util.List;

/**
 * Состояние агента. Ключ API ОФД в ответ никогда не попадает (только признак {@code apiKeyConfigured}).
 *
 * @param agentId    постоянный ID агента (agent.id в agent.yml, задаётся установщиком)
 * @param orgs       юрлица агента: ИНН и название из ОФД
 * @param instanceId уникальный ID локальной БД агента; меняется, если БД агента пересоздана —
 *                   центр тогда сбрасывает курсор и перечитывает чеки (дубли отсекаются).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AgentStatusDto(
        String agentName,
        String instanceId,
        String version,
        String mode,
        boolean apiKeyConfigured,
        List<String> inns,
        int kktCount,
        long receiptsStored,
        long maxSeq,
        boolean collecting,
        Instant lastCollectStartedAt,
        Instant lastCollectFinishedAt,
        Instant lastCollectSuccessAt,
        String lastCollectError,
        long lastCollectInserted,
        Instant collectedUpTo,
        Instant serverTime,
        Long ofdLagMedianSeconds,
        Long ofdLagP95Seconds,
        String agentId,
        List<AgentOrgDto> orgs,
        /** IDLE, RUNNING, SUCCESS, FAILED, ABORTED или RATE_LIMITED. */
        String lastRunStatus,
        /** Ближайший запуск сбора: cron или досрочный повтор после сети. */
        Instant nextRunAt,
        /**
         * {@link OfdTime#TIME_MODEL} у агента, который отдаёт время чека со смещением.
         * У release/pilot-2.3 (2.2.0) поля нет: в чеке наивные строки ОФД.
         */
        String timeModel) {

    /** Совместимость: старый набор полей (статус запуска и время следующего сбора неизвестны). */
    public AgentStatusDto(String agentName, String instanceId, String version, String mode, boolean apiKeyConfigured,
                          List<String> inns, int kktCount, long receiptsStored, long maxSeq, boolean collecting,
                          Instant lastCollectStartedAt, Instant lastCollectFinishedAt, Instant lastCollectSuccessAt,
                          String lastCollectError, long lastCollectInserted, Instant collectedUpTo, Instant serverTime,
                          Long ofdLagMedianSeconds, Long ofdLagP95Seconds, String agentId, List<AgentOrgDto> orgs) {
        this(agentName, instanceId, version, mode, apiKeyConfigured, inns, kktCount, receiptsStored, maxSeq, collecting,
                lastCollectStartedAt, lastCollectFinishedAt, lastCollectSuccessAt, lastCollectError, lastCollectInserted,
                collectedUpTo, serverTime, ofdLagMedianSeconds, ofdLagP95Seconds, agentId, orgs, null, null, null);
    }

    /** Совместимость: старый набор полей (agentId и названия юрлиц неизвестны). */
    public AgentStatusDto(String agentName, String instanceId, String version, String mode, boolean apiKeyConfigured,
                          List<String> inns, int kktCount, long receiptsStored, long maxSeq, boolean collecting,
                          Instant lastCollectStartedAt, Instant lastCollectFinishedAt, Instant lastCollectSuccessAt,
                          String lastCollectError, long lastCollectInserted, Instant collectedUpTo, Instant serverTime,
                          Long ofdLagMedianSeconds, Long ofdLagP95Seconds) {
        this(agentName, instanceId, version, mode, apiKeyConfigured, inns, kktCount, receiptsStored, maxSeq, collecting,
                lastCollectStartedAt, lastCollectFinishedAt, lastCollectSuccessAt, lastCollectError, lastCollectInserted,
                collectedUpTo, serverTime, ofdLagMedianSeconds, ofdLagP95Seconds, null, null, null, null, null);
    }

    /** Юрлица с названиями; у старых агентов — только ИНН. */
    public List<AgentOrgDto> orgsOrInns() {
        if (orgs != null && !orgs.isEmpty()) return orgs;
        return AgentOrgDto.ofInns(inns);
    }
}
