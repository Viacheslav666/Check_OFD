package ru.ofd.marking.contract;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;
import ru.ofd.marking.ofd.dto.OfdReceiptDto;

/**
 * Чек, сохранённый агентом.
 *
 * @param seq монотонный номер записи в БД агента — курсор инкрементальной синхронизации
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AgentReceiptDto(long seq, String inn, String kktRegNumber, Instant collectedAt, OfdReceiptDto receipt,
                               Long ofdLagSeconds, String agentVersion, String timeModel) {
    public AgentReceiptDto(long seq, String inn, String kktRegNumber, Instant collectedAt, OfdReceiptDto receipt,
                           Long ofdLagSeconds) {
        this(seq, inn, kktRegNumber, collectedAt, receipt, ofdLagSeconds, null, null);
    }

    public AgentReceiptDto(long seq, String inn, String kktRegNumber, Instant collectedAt, OfdReceiptDto receipt) {
        this(seq, inn, kktRegNumber, collectedAt, receipt, null, null, null);
    }
}
