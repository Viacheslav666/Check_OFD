package ru.ofd.marking.service;

import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.ofd.marking.domain.TradePointKey;
import ru.ofd.marking.domain.entity.Kkt;
import ru.ofd.marking.domain.entity.TradePoint;
import ru.ofd.marking.domain.repo.KktRepository;
import ru.ofd.marking.domain.repo.TradePointRepository;
import ru.ofd.marking.ofd.dto.OfdKktDto;

@Service
public class TradePointService {

    private final TradePointRepository tradePointRepository;
    private final KktRepository kktRepository;
    private final ru.ofd.marking.domain.repo.TradePointKktBindingRepository bindings;
    private final PlaceholderReceiptRebindService placeholderRebind;

    public TradePointService(TradePointRepository tradePointRepository, KktRepository kktRepository,
                             ru.ofd.marking.domain.repo.TradePointKktBindingRepository bindings,
                             PlaceholderReceiptRebindService placeholderRebind) {
        this.tradePointRepository = tradePointRepository;
        this.kktRepository = kktRepository;
        this.bindings = bindings;
        this.placeholderRebind = placeholderRebind;
    }

    @Transactional(readOnly = true)
    public java.util.Optional<Kkt> findKkt(String regNumber) {
        return kktRepository.findByRegNumber(regNumber);
    }

    @Transactional
    public Kkt upsertKkt(OfdKktDto dto, Long agentId, String inn) {
        String address = dto.getFiscalAddress() == null ? "" : dto.getFiscalAddress();
        String place = dto.getFiscalPlace() == null ? "" : dto.getFiscalPlace();
        String hash = TradePointKey.hash(address, place);
        TradePoint tp = tradePointRepository.findByKeyHash(hash).orElseGet(() -> {
            TradePoint n = new TradePoint();
            n.setKeyHash(hash);
            n.setAddress(address);
            n.setPlace(place);
            n.setDisplayName(TradePointKey.displayName(address, place));
            return tradePointRepository.save(n);
        });

        Kkt kkt = kktRepository.findByRegNumber(dto.getKktRegId()).orElseGet(Kkt::new);
        kkt.setOfdId(dto.getId());
        kkt.setRegNumber(dto.getKktRegId());
        kkt.setName(dto.getKktName());
        kkt.setSerialNumber(dto.getSerialNumber());
        kkt.setFnNumber(dto.getFnNumber());
        kkt.setLkPath(dto.getPath());
        kkt.setAutoTradePointId(tp.getId());
        // ручная привязка ЗН ККТ к другой точке сильнее адреса из чека
        TradePoint target = tp;
        String serial = dto.getSerialNumber();
        if (serial != null && !serial.isBlank()) {
            TradePoint bound = bindings.findById(serial.trim())
                    .flatMap(b -> tradePointRepository.findById(b.getTradePointId())).orElse(null);
            if (bound != null) {
                target = bound;
            }
        }
        kkt.setTradePoint(target);
        kkt.setLastSeenAt(Instant.now());
        kkt.setAgentId(agentId);
        if (inn != null) {
            kkt.setInn(inn);
        }
        Kkt saved = kktRepository.save(kkt);
        if (!PlaceholderReceiptRebindService.isPlaceholder(target) && saved.getRegNumber() != null
                && target.getId() != null) {
            placeholderRebind.rebindForKkt(saved.getRegNumber(), target.getId());
        }
        return saved;
    }
}
