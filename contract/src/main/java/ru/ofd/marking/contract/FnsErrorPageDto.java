package ru.ofd.marking.contract;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

/** Страница инкрементальной выдачи ошибок ФНС (GET /agent/v1/fns-errors). */
@JsonIgnoreProperties(ignoreUnknown = true)
public record FnsErrorPageDto(
        String instanceId,
        List<AgentFnsErrorDto> items,
        long nextCursor,
        boolean hasMore,
        long maxSeq
) {}
