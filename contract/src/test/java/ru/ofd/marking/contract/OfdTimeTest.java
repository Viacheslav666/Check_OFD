package ru.ofd.marking.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import ru.ofd.marking.ofd.dto.OfdReceiptDto;

class OfdTimeTest {

    @Test
    void naiveDocumentTimeIsSamaraAndExplicitInstantIsNotShiftedAgain() {
        assertThat(OfdTime.parse("2026-12-07T12:29:00", OfdTime.KKT_ZONE))
                .isEqualTo(Instant.parse("2026-12-07T08:29:00Z"));
        assertThat(OfdTime.parse("2026-12-07T12:29:00+04:00", OfdTime.KKT_ZONE))
                .isEqualTo(Instant.parse("2026-12-07T08:29:00Z"));
        assertThat(OfdTime.parse("2026-12-07T08:29:00Z", OfdTime.KKT_ZONE))
                .isEqualTo(Instant.parse("2026-12-07T08:29:00Z"));
    }

    @Test
    void naiveCDateIsMoscow() {
        assertThat(OfdTime.parse("2026-12-07T12:28:00", OfdTime.CDATE_ZONE))
                .isEqualTo(Instant.parse("2026-12-07T09:28:00Z"));
    }

    @Test
    void productionStringGapOfAboutOneHourIsAboutOneMinuteOfLag() {
        // В данных строка CDateUtc на ~59 минут раньше DocDateTime: это UTC+3 против UTC+4 плюс минута лага.
        Long lag = OfdLag.seconds("2026-12-07T11:30:00", "2026-12-07T12:29:00");
        assertThat(lag).isEqualTo(60L);
        // Те же часы на строке — не минута: Москва на час позади Самары, поэтому 12:28 МСК позже 12:29 Самары.
        assertThat(OfdLag.seconds("2026-12-07T12:28:00", "2026-12-07T12:29:00")).isEqualTo(59 * 60L);
    }

    @Test
    void oldAgentNaiveAndFakeZMatchSamaraAndNewAgentOffsetStays() {
        String naive = "2026-12-07T12:29:00";
        Instant expected = Instant.parse("2026-12-07T08:29:00Z");
        assertThat(OfdTime.parseReported(naive, OfdTime.KKT_ZONE, "2.2.0", null)).isEqualTo(expected);
        // release/pilot-2.3 так не шлёт (в JSON исходная наивная строка), но parseDocDate приписывал Z.
        assertThat(OfdTime.parseReported(naive + "Z", OfdTime.KKT_ZONE, "2.2.0", null)).isEqualTo(expected);
        assertThat(OfdTime.parseReported("2026-12-07T08:29:00Z", OfdTime.KKT_ZONE, "2.4.0", OfdTime.TIME_MODEL))
                .isEqualTo(expected);
        assertThat(OfdTime.parseReported("2026-12-07T12:29:00+04:00", OfdTime.KKT_ZONE, "2.4.0", OfdTime.TIME_MODEL))
                .isEqualTo(expected);
        // Неизвестная версия не трактует Z как «местные часы»: иначе новый агент без поля версии сдвинется ещё раз.
        assertThat(OfdTime.parseReported("2026-12-07T08:29:00Z", OfdTime.KKT_ZONE, null, null)).isEqualTo(expected);
    }

    @Test
    void cDateFromOldAgentIsMoscowAndNewOffsetIsUnchanged() {
        Instant moscow = Instant.parse("2026-12-07T09:28:00Z");
        assertThat(OfdTime.parseReported("2026-12-07T12:28:00", OfdTime.CDATE_ZONE, "2.2.0", null)).isEqualTo(moscow);
        assertThat(OfdTime.parseReported("2026-12-07T12:28:00+03:00", OfdTime.CDATE_ZONE, "2.4.0", OfdTime.TIME_MODEL))
                .isEqualTo(moscow);
        assertThat(OfdTime.parseReported("2026-12-07T09:28:00Z", OfdTime.CDATE_ZONE, "2.4.0", OfdTime.TIME_MODEL))
                .isEqualTo(moscow);
    }

    @Test
    void normalizeIsIdempotentAndQueryWindowIsSamaraWallClock() {
        OfdReceiptDto dto = new OfdReceiptDto();
        dto.setDocDateTime("2026-12-07T12:29:00");
        dto.setCDateUtc("2026-12-07T11:30:00");
        OfdTime.normalize(dto, OfdTime.KKT_ZONE, OfdTime.CDATE_ZONE);
        assertThat(dto.getDocDateTime()).isEqualTo("2026-12-07T12:29:00+04:00");
        assertThat(dto.getCDateUtc()).isEqualTo("2026-12-07T11:30:00+03:00");
        assertThat(OfdLag.seconds(dto.getCDateUtc(), dto.getDocDateTime())).isEqualTo(60L);
        OfdTime.normalize(dto, OfdTime.KKT_ZONE, OfdTime.CDATE_ZONE);
        assertThat(dto.getDocDateTime()).isEqualTo("2026-12-07T12:29:00+04:00");
        assertThat(OfdTime.formatQuery(Instant.parse("2026-12-07T08:29:00Z"), OfdTime.KKT_ZONE))
                .isEqualTo("2026-12-07T12:29:00");
    }

    @Test
    void storedUtcWallIsReinterpretedOnceInTheKktZone() {
        Instant stored = Instant.parse("2026-12-07T16:00:00Z");
        assertThat(OfdTime.reinterpretUtcWall(stored, OfdTime.KKT_ZONE))
                .isEqualTo(Instant.parse("2026-12-07T12:00:00Z"));
        assertThat(OfdTime.zone("Europe/Moscow", "Europe/Samara", OfdTime.KKT_ZONE))
                .isEqualTo(ZoneId.of("Europe/Moscow"));
        assertThat(OfdTime.zone("Not/AZone", "Europe/Samara", OfdTime.KKT_ZONE)).isEqualTo(OfdTime.KKT_ZONE);
        assertThat(OfdTime.knownOldAgent("2.2.0", null)).isTrue();
        assertThat(OfdTime.knownOldAgent("2.4.0", null)).isFalse();
        assertThat(OfdTime.zonedAgent(null, OfdTime.TIME_MODEL)).isTrue();
        assertThat(OfdTime.knownOldAgent(null, null)).isFalse();
    }
}
