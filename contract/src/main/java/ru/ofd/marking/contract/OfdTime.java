package ru.ofd.marking.contract;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import ru.ofd.marking.ofd.dto.OfdReceiptDto;

/**
 * Время чека ОФД.ру.
 *
 * <p>{@code DocDateTime} — местное время кассы без зоны, для этой сети Europe/Samara (UTC+4).
 * {@code CDateUtc} в ответах ОФД тоже без зоны и на деле является московским временем (UTC+3):
 * строка отстаёт от {@code DocDateTime} примерно на 57–59 минут, то есть реальный лаг около минуты.
 * Строка с явным смещением или суффиксом {@code Z} — уже абсолютный момент, её не сдвигают второй раз.
 *
 * <p>Агент release/pilot-2.3 (версия 2.2.0) кладёт в JSON чека исходные строки ОФД, без {@code Z}.
 * Агент {@link #ZONED_AGENT_VERSION} переписывает их в смещение ({@code +04:00} / {@code +03:00}).
 * Если старый агент всё же прислал «стенные часы с приписанным Z», такой момент читается как местное
 * время в заданной зоне, а не как UTC. Неизвестная версия так не трактуется: иначе новый агент без
 * поля версии был бы сдвинут повторно.
 */
public final class OfdTime {

    public static final ZoneId KKT_ZONE = ZoneId.of("Europe/Samara");
    public static final ZoneId CDATE_ZONE = ZoneId.of("Europe/Moscow");

    /** Первая версия агента, которая отдаёт центру момент со смещением, а не наивную строку ОФД. */
    public static final String ZONED_AGENT_VERSION = "2.4.0";
    /** Маркер в статусе и в странице чеков. Старые агенты его не присылают. */
    public static final String TIME_MODEL = "kkt-local-v1";

    private static final DateTimeFormatter OFFSET = DateTimeFormatter.ISO_OFFSET_DATE_TIME;
    private static final Pattern VERSION = Pattern.compile("^(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?");

    private OfdTime() {
    }

    public static ZoneId zone(String override, String fallback, ZoneId hardDefault) {
        String id = override != null && !override.isBlank() ? override : fallback;
        if (id == null || id.isBlank()) {
            return hardDefault;
        }
        try {
            return ZoneId.of(id.trim());
        } catch (DateTimeException e) {
            return hardDefault;
        }
    }

    /**
     * Наивная строка читается в {@code naiveZone}. Явное смещение и {@code Z} сохраняются как есть.
     * Пустая строка и неразобранный текст — {@code null}.
     */
    public static Instant parse(String value, ZoneId naiveZone) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String v = value.trim();
        ZoneId zone = naiveZone == null ? KKT_ZONE : naiveZone;
        try {
            if (v.endsWith("Z") || v.endsWith("z")) {
                return Instant.parse(v);
            }
            if (hasOffset(v)) {
                return OffsetDateTime.parse(v).toInstant();
            }
            return LocalDateTime.parse(v).atZone(zone).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /**
     * Разбор времени, которое агент прислал центру. У известного старого агента суффикс {@code Z}
     * означает прежнюю ошибку «местные часы помечены как UTC».
     */
    public static Instant parseReported(String value, ZoneId naiveZone, String agentVersion, String timeModel) {
        Instant parsed = parse(value, naiveZone);
        if (parsed == null || value == null) {
            return parsed;
        }
        if (knownOldAgent(agentVersion, timeModel) && isUtcSuffixOnly(value.trim())) {
            return reinterpretUtcWall(parsed, naiveZone);
        }
        return parsed;
    }

    /**
     * Момент, который раньше записали как UTC-часы местной строки (к границе сбора или к колонке H2).
     * Для Самары это сдвиг на −4 часа.
     */
    public static Instant reinterpretUtcWall(Instant utcLabelled, ZoneId zone) {
        if (utcLabelled == null) {
            return null;
        }
        ZoneId z = zone == null ? KKT_ZONE : zone;
        return LocalDateTime.ofInstant(utcLabelled, ZoneOffset.UTC).atZone(z).toInstant();
    }

    /** Переписать наивные поля чека в смещение зоны. Уже абсолютная строка не сдвигается второй раз. */
    public static void normalize(OfdReceiptDto dto, ZoneId kktZone, ZoneId cdateZone) {
        if (dto == null) {
            return;
        }
        Instant doc = parse(dto.getDocDateTime(), kktZone);
        Instant cdate = parse(dto.getCDateUtc(), cdateZone);
        if (doc != null) {
            dto.setDocDateTime(formatOffset(doc, kktZone));
        }
        if (cdate != null) {
            dto.setCDateUtc(formatOffset(cdate, cdateZone));
        }
    }

    public static String formatOffset(Instant instant, ZoneId zone) {
        ZoneId z = zone == null ? KKT_ZONE : zone;
        return OFFSET.format(instant.atZone(z).truncatedTo(ChronoUnit.SECONDS));
    }

    /** Стена запроса receipts-info: ОФД читает dateFrom/dateTo как местные часы кассы, без зоны. */
    public static String formatQuery(Instant instant, ZoneId zone) {
        ZoneId z = zone == null ? KKT_ZONE : zone;
        return DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss").format(instant.atZone(z));
    }

    public static boolean knownOldAgent(String version, String timeModel) {
        if (TIME_MODEL.equals(timeModel)) {
            return false;
        }
        int[] parts = versionParts(version);
        int[] since = versionParts(ZONED_AGENT_VERSION);
        if (parts == null || since == null) {
            return false;
        }
        return compare(parts, since) < 0;
    }

    public static boolean zonedAgent(String version, String timeModel) {
        if (TIME_MODEL.equals(timeModel)) {
            return true;
        }
        int[] parts = versionParts(version);
        int[] since = versionParts(ZONED_AGENT_VERSION);
        return parts != null && since != null && compare(parts, since) >= 0;
    }

    static boolean hasOffset(String v) {
        int t = v.indexOf('T');
        if (t < 0) {
            return false;
        }
        return v.indexOf('+', t) > 0 || v.lastIndexOf('-') > t;
    }

    private static boolean isUtcSuffixOnly(String v) {
        return v.endsWith("Z") || v.endsWith("z");
    }

    private static int[] versionParts(String version) {
        if (version == null || version.isBlank()) {
            return null;
        }
        Matcher m = VERSION.matcher(version.trim());
        if (!m.find()) {
            return null;
        }
        return new int[] {
                Integer.parseInt(m.group(1)),
                m.group(2) == null ? 0 : Integer.parseInt(m.group(2)),
                m.group(3) == null ? 0 : Integer.parseInt(m.group(3))
        };
    }

    private static int compare(int[] a, int[] b) {
        for (int i = 0; i < 3; i++) {
            if (a[i] != b[i]) {
                return Integer.compare(a[i], b[i]);
            }
        }
        return 0;
    }
}
