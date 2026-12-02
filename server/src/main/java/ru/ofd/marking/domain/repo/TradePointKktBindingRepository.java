package ru.ofd.marking.domain.repo;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.ofd.marking.domain.entity.TradePointKktBinding;

public interface TradePointKktBindingRepository extends JpaRepository<TradePointKktBinding, String> {
    List<TradePointKktBinding> findByTradePointId(Long tradePointId);
}