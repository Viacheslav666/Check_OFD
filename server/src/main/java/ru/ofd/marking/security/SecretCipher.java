package ru.ofd.marking.security;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * AES-256-GCM. Формат хранения: {@code v1:} + Base64(iv[12] || ciphertext+tag).
 * Ключ приходит снаружи (переменная окружения или файл службы) и в репозиторий не входит.
 */
public final class SecretCipher {

    private static final int IV_LEN = 12;
    private static final int TAG_BITS = 128;
    private final byte[] key;
    private final SecureRandom random = new SecureRandom();

    public SecretCipher(byte[] key) {
        if (key == null || key.length != 32) {
            throw new IllegalArgumentException("Ключ шифрования секретов должен быть 32 байта");
        }
        this.key = key.clone();
    }

    public String encrypt(String plaintext) {
        if (plaintext == null) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_LEN];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
            byte[] enc = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] packed = new byte[iv.length + enc.length];
            System.arraycopy(iv, 0, packed, 0, iv.length);
            System.arraycopy(enc, 0, packed, iv.length, enc.length);
            return "v1:" + Base64.getEncoder().encodeToString(packed);
        } catch (Exception e) {
            throw new IllegalStateException("Не удалось зашифровать секрет");
        }
    }

    public String decrypt(String stored) {
        if (stored == null || stored.isBlank()) {
            return null;
        }
        if (!stored.startsWith("v1:")) {
            throw new IllegalStateException("Неизвестный формат секрета");
        }
        try {
            byte[] packed = Base64.getDecoder().decode(stored.substring(3));
            if (packed.length < IV_LEN + 2) {
                throw new IllegalStateException("Секрет повреждён");
            }
            byte[] iv = new byte[IV_LEN];
            System.arraycopy(packed, 0, iv, 0, IV_LEN);
            byte[] enc = new byte[packed.length - IV_LEN];
            System.arraycopy(packed, IV_LEN, enc, 0, enc.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(enc), StandardCharsets.UTF_8);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Не удалось расшифровать секрет");
        }
    }
}
