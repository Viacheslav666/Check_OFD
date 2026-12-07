package ru.ofd.marking.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import ru.ofd.marking.contract.OfdLag;
import ru.ofd.marking.notify.MatrixTexts;

class SecretCipherTest {

    @Test
    void roundTripDoesNotStorePlaintext() {
        byte[] key = "test-key-test-key-test-key-test!".getBytes(StandardCharsets.UTF_8);
        SecretCipher cipher = new SecretCipher(key);
        String plain = "not-a-real-rdp-password";
        String stored = cipher.encrypt(plain);
        assertThat(stored).startsWith("v1:").doesNotContain(plain);
        assertThat(cipher.decrypt(stored)).isEqualTo(plain);
        assertThat(cipher.encrypt(plain)).isNotEqualTo(stored);
    }

    @Test
    void redactorStripsToken() {
        String token = "syt_sample_not_real_token";
        assertThat(SecretRedactor.redact("fail " + token, token)).doesNotContain(token).contains("***");
    }

    @Test
    void lagUsesSamaraForNaiveDocumentTime() {
        // 16:42 Самара и 15:42:30 Москва — один и тот же момент плюс 30 с.
        Long lag = OfdLag.seconds("2026-11-24T15:42:30", "2026-11-24T16:42:00");
        assertThat(lag).isEqualTo(30L);
        assertThat(OfdLag.seconds("2026-12-07T11:30:00", "2026-12-07T12:29:00")).isEqualTo(60L);
        assertThat(OfdLag.seconds("2026-12-07T12:28:00", "2026-12-07T12:29:00")).isEqualTo(3540L);
        assertThat(OfdLag.median(java.util.List.of(10L, 30L, 40L, 100L))).isEqualTo(35L);
        assertThat(OfdLag.p95(java.util.List.of(1L, 2L, 3L, 4L, 100L))).isEqualTo(100L);
    }

    @Test
    void digestMentionsMarkingAndFd31782WithoutSecrets() {
        String text = MatrixTexts.hourly(new MatrixTexts.Hourly(
                "2026-11-24 16:00–17:00",
                10, 4, 6,
                java.util.List.of(new MatrixTexts.InnRow("631227730400", 10, 4)),
                1, 0, new BigDecimal("240"), BigDecimal.ZERO,
                java.util.List.of(new MatrixTexts.TaraHit("16:42", "Сергиевск, Ленина 95", 31782L,
                        BigDecimal.ZERO, new BigDecimal("240"), "pet_over"))));
        assertThat(text).contains("с маркой: 4").contains("без марки: 6").contains("pet_over").contains("31782").contains("240");
        assertThat(text).doesNotContain("syt_").doesNotContain("AuthToken");
        String alert = MatrixTexts.immediate("2026-11-24 16:42", "Сергиевск, Ленина 95", 31782L,
                "pet_over", BigDecimal.ZERO, new BigDecimal("240"), "пэт бут × 80");
        assertThat(alert).contains("крупное расхождение").contains("240").contains("31782");
        assertThat(new BigDecimal("240")).isEqualByComparingTo("240");
    }
}
