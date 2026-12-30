package ru.ofd.agent.ofd;

import java.time.Instant;
import java.util.List;
import ru.ofd.marking.ofd.dto.OfdKktDto;
import ru.ofd.marking.ofd.dto.OfdKktErrorSummaryDto;
import ru.ofd.marking.ofd.dto.OfdReceiptDto;
import ru.ofd.marking.ofd.dto.OfdReceiptErrorDto;

public interface OfdApiClient {
    List<OfdKktDto> listKkts(String inn);
    List<OfdReceiptDto> receiptsInfo(String inn, String rnm, Instant from, Instant to);

    /** Раздел 5.1 API ОФД.ру: кассы с ошибками ФНС за период (до 24 ч, по дате возникновения ошибки). */
    default List<OfdKktErrorSummaryDto> kktsErrors(Instant from, Instant to) {
        return List.of();
    }

    /** Раздел 5.2 API ОФД.ру: чеки с ошибками ФНС по РНМ за период (до 24 ч, по дате пробития чека). */
    default List<OfdReceiptErrorDto> receiptErrors(String rnm, Instant from, Instant to) {
        return List.of();
    }
}
