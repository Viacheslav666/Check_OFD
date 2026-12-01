package ru.ofd.marking.domain.repo;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.ofd.marking.domain.entity.AppSecret;

public interface AppSecretRepository extends JpaRepository<AppSecret, String> {
}
