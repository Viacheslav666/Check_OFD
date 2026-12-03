package ru.ofd.marking.security;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.EnumSet;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.ofd.marking.config.CentralProperties;
import ru.ofd.marking.domain.entity.AppSecret;
import ru.ofd.marking.domain.repo.AppSecretRepository;

/** Пароли и токены только в шифре. Значение в лог не попадает. */
@Service
public class SecretStore {

    public static final String MATRIX_TOKEN = "matrix_token";
    public static final String KAFKA_PASSWORD = "kafka_sasl_password";

    private static final Logger log = LoggerFactory.getLogger(SecretStore.class);

    private final AppSecretRepository repo;
    private final SecretCipher cipher;

    public SecretStore(AppSecretRepository repo, CentralProperties props) {
        this.repo = repo;
        this.cipher = new SecretCipher(loadKey(props));
    }

    @Transactional
    public void put(String key, String plaintext) {
        if (plaintext == null) {
            return;
        }
        AppSecret row = repo.findById(key).orElseGet(AppSecret::new);
        row.setKey(key);
        row.setCipherText(cipher.encrypt(plaintext));
        row.setUpdatedAt(Instant.now());
        repo.save(row);
    }

    @Transactional(readOnly = true)
    public String get(String key) {
        return repo.findById(key).map(s -> cipher.decrypt(s.getCipherText())).orElse(null);
    }

    @Transactional(readOnly = true)
    public boolean present(String key) {
        return repo.existsById(key);
    }

    @Transactional
    public void clear(String key) {
        repo.deleteById(key);
    }

    public String encrypt(String plaintext) {
        return cipher.encrypt(plaintext);
    }

    static byte[] loadKey(CentralProperties props) {
        String configured = props.getSecretsKey();
        if (configured != null && !configured.isBlank()) {
            byte[] decoded = Base64.getDecoder().decode(configured.trim());
            if (decoded.length != 32) {
                throw new IllegalStateException("CENTER_SECRETS_KEY должен быть Base64 от 32 байт");
            }
            return decoded;
        }
        try {
            Path file = Path.of(props.getSecretsKeyFile());
            if (Files.exists(file)) {
                byte[] raw = Files.readAllBytes(file);
                if (raw.length != 32) {
                    throw new IllegalStateException("Файл ключа секретов повреждён");
                }
                return raw;
            }
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            byte[] generated = new byte[32];
            new SecureRandom().nextBytes(generated);
            Files.write(file, generated);
            try {
                Set<PosixFilePermission> owner = EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE);
                Files.setPosixFilePermissions(file, owner);
            } catch (UnsupportedOperationException ignored) {
                // Windows-том без POSIX
            }
            log.info("Создан файл ключа шифрования секретов (содержимое не логируется)");
            return generated;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Не удалось подготовить ключ шифрования секретов");
        }
    }
}
