package ru.ofd.marking.domain.repo;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.ofd.marking.domain.entity.StorePoint;

public interface StorePointRepository extends JpaRepository<StorePoint, Long> {
    Optional<StorePoint> findByLabelKey(String labelKey);
}
