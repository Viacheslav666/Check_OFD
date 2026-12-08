package ru.ofd.marking.service;

import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.ofd.marking.domain.entity.Kkt;
import ru.ofd.marking.domain.entity.Receipt;
import ru.ofd.marking.domain.repo.ReceiptRepository;
import ru.ofd.marking.contract.AgentOrgDto;
import ru.ofd.marking.ofd.dto.OfdReceiptDto;
import ru.ofd.marking.ofd.mapping.OfdMapper;

@Service
public class ReceiptIngestService {

    private final ReceiptRepository receiptRepository;
    private final OfdMapper mapper;
    private final TaraService taraService;
    private final OrgNameRegistry orgNames;

    public ReceiptIngestService(ReceiptRepository receiptRepository, OfdMapper mapper, TaraService taraService,
                                OrgNameRegistry orgNames) {
        this.receiptRepository = receiptRepository;
        this.mapper = mapper;
        this.taraService = taraService;
        this.orgNames = orgNames;
    }

    @Transactional
    public boolean ingest(OfdReceiptDto dto, Kkt kkt, Long agentId) {
        return ingest(dto, kkt, agentId, null, null);
    }

    /**
     * @param agentVersion версия агента; у release/pilot-2.3 это {@code 2.2.0}, поле timeModel пустое
     * @param timeModel    {@code kkt-local-v1} у агента 2.4.0, который уже проставил смещение
     */
    @Transactional
    public boolean ingest(OfdReceiptDto dto, Kkt kkt, Long agentId, String agentVersion, String timeModel) {
        String rawId = dto.getDocRawId() != null && !dto.getDocRawId().isBlank() ? dto.getDocRawId() : dto.getId();
        if (rawId == null || receiptRepository.existsByOfdRawId(rawId)) {
            return false;
        }
        // Один и тот же фискальный документ мог прийти от двух агентов с разным Id в ОФД
        if (dto.getFnNumber() != null && dto.getDocNumber() != null) {
            String inn = dto.getUserInn() != null && !dto.getUserInn().isBlank() ? dto.getUserInn() : kkt.getInn();
            if (inn != null && receiptRepository.existsByUserInnAndFnNumberAndDocNumber(
                    inn, dto.getFnNumber(), dto.getDocNumber())) {
                return false;
            }
            String rnm = dto.getKktRegNumber() != null ? dto.getKktRegNumber() : kkt.getRegNumber();
            if (rnm != null && receiptRepository.existsByKktRegNumberAndFnNumberAndDocNumber(
                    rnm, dto.getFnNumber(), dto.getDocNumber())) {
                return false;
            }
        }
        Receipt receipt = mapper.toReceipt(dto, kkt.getTradePoint(), agentVersion, timeModel);
        if (receipt.getKktRegNumber() == null) {
            receipt.setKktRegNumber(kkt.getRegNumber());
        }
        if (receipt.getUserInn() == null) {
            receipt.setUserInn(kkt.getInn());
        }
        receipt.setAgentId(agentId);
        if (receipt.getUserInn() != null && dto.getUser() != null && !dto.getUser().isBlank()) {
            orgNames.rememberAll(List.of(new AgentOrgDto(receipt.getUserInn(), dto.getUser())));
        }
        Receipt saved = receiptRepository.save(receipt);
        taraService.apply(saved, true);
        return true;
    }
}
