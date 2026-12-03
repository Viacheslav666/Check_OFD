package ru.ofd.marking.domain.repo;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.ofd.marking.domain.entity.PetVolumeRule;

public interface PetVolumeRuleRepository extends JpaRepository<PetVolumeRule, Long> {
    List<PetVolumeRule> findAllByOrderByInnAscNameNormAscPriceRublesAsc();
}
