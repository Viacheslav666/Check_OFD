package ru.ofd.marking.domain.repo;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.ofd.marking.domain.entity.DraftNameRule;

public interface DraftNameRuleRepository extends JpaRepository<DraftNameRule, Long> {
    List<DraftNameRule> findAllByOrderByPriorityAscIdAsc();
}
