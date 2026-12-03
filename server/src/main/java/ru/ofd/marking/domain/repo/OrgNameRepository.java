package ru.ofd.marking.domain.repo;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.ofd.marking.domain.entity.OrgName;

public interface OrgNameRepository extends JpaRepository<OrgName, String> {
}
