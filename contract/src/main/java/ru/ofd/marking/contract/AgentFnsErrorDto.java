package ru.ofd.marking.contract;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;

/** Запись об ошибке ФНС, собранная агентом из ОФД.ру и передаваемая центру. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AgentFnsErrorDto(
        long seq,
        String dedupKey,
        String inn,
        String kktRegNumber,
        String znNumber,
        String fnNumber,
        Long docNumber,
        Instant docDateTime,
        Instant ofdDateTime,
        String errorCode,
        String errorName,
        String errorDescription,
        String errorSolution,
        int errorCount,
        String address,
        Instant collectedAt
) {}
