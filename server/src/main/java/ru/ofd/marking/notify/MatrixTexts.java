package ru.ofd.marking.notify;

import java.math.BigDecimal;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/** Тексты Matrix. Секретов здесь нет: только уже посчитанные цифры. */
public final class MatrixTexts {

    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm").withLocale(Locale.ROOT);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withLocale(Locale.ROOT);

    private MatrixTexts() {
    }

    /** name — название юрлица из ОФД; без него в тексте будет «ИНН …». */
    public record InnRow(String inn, String name, long receipts, long marked) {
        public InnRow(String inn, long receipts, long marked) {
            this(inn, null, receipts, marked);
        }

        public String label() {
            if (name != null && !name.isBlank()) return name;
            return inn == null || inn.isBlank() ? "?" : "ИНН " + inn;
        }
    }

    public record TaraHit(String when, String tradePoint, Long docNumber, BigDecimal beer, BigDecimal pet, String taraClass) {
    }

    public record Hourly(
            String periodLabel,
            long receipts,
            long marked,
            long plain,
            List<InnRow> byInn,
            long petOver,
            long beerOver,
            BigDecimal petOverLiters,
            BigDecimal beerOverLiters,
            List<TaraHit> largest) {
    }

    public record StoreDay(
            String tradePoint,
            long receipts,
            long marked,
            long plain,
            BigDecimal beer,
            BigDecimal pet,
            long petOver,
            long beerOver,
            List<TaraHit> largest) {
    }

    public static String hourly(Hourly h) {
        StringBuilder sb = new StringBuilder();
        sb.append("ОФД · час ").append(h.periodLabel).append(" (Самара)\n\n");
        sb.append("Маркировка\n");
        double pct = h.receipts == 0 ? 0 : h.marked * 100.0 / h.receipts;
        sb.append("Чеков: ").append(h.receipts)
                .append(", с маркой: ").append(h.marked)
                .append(", без марки: ").append(h.plain)
                .append(String.format(Locale.ROOT, ", доля %.1f%%", pct))
                .append('\n');
        if (h.byInn != null && !h.byInn.isEmpty()) {
            sb.append("По юрлицам:\n");
            for (InnRow row : h.byInn) {
                long plain = row.receipts - row.marked;
                sb.append("- ").append(row.label())
                        .append(": ").append(row.receipts).append(" чеков, с маркой ")
                        .append(row.marked).append(", без ").append(plain).append('\n');
            }
        }
        sb.append("\nТара\n");
        sb.append("Лишняя тара (pet_over): ").append(h.petOver).append(" чек., ")
                .append(liters(h.petOverLiters)).append(" л\n");
        sb.append("Пива больше тары (beer_over): ").append(h.beerOver).append(" чек., ")
                .append(liters(h.beerOverLiters)).append(" л\n");
        appendHits(sb, h.largest);
        return sb.toString().stripTrailing();
    }

    public static String immediate(String when, String tradePoint, Long docNumber, String taraClass,
                                   BigDecimal beer, BigDecimal pet, String positions) {
        StringBuilder sb = new StringBuilder();
        sb.append("ОФД · крупное расхождение тары\n");
        sb.append(when == null ? "" : when);
        if (tradePoint != null && !tradePoint.isBlank()) {
            sb.append(", ").append(tradePoint);
        }
        if (docNumber != null) {
            sb.append(", ФД ").append(docNumber);
        }
        sb.append('\n');
        sb.append("Класс: ").append(classRu(taraClass)).append(" (").append(taraClass).append(")\n");
        sb.append("Пиво ").append(liters(beer)).append(" л, ёмкость ПЭТ ").append(liters(pet))
                .append(" л, расхождение ").append(liters(beer == null || pet == null ? null : pet.subtract(beer).abs()))
                .append(" л\n");
        if (positions != null && !positions.isBlank()) {
            sb.append(positions);
        }
        return sb.toString().stripTrailing();
    }

    public static String endOfDay(String dayLabel, List<StoreDay> stores) {
        StringBuilder sb = new StringBuilder();
        sb.append("ОФД · итог дня ").append(dayLabel).append(" (Самара)\n");
        if (stores == null || stores.isEmpty()) {
            sb.append("Чеков за день нет.");
            return sb.toString();
        }
        for (StoreDay s : stores) {
            BigDecimal saldo = (s.pet == null ? BigDecimal.ZERO : s.pet)
                    .subtract(s.beer == null ? BigDecimal.ZERO : s.beer);
            double pct = s.receipts == 0 ? 0 : s.marked * 100.0 / s.receipts;
            sb.append("\n").append(s.tradePoint).append('\n');
            sb.append("Чеков: ").append(s.receipts)
                    .append(", с маркой: ").append(s.marked)
                    .append(", без марки: ").append(s.plain)
                    .append(String.format(Locale.ROOT, ", доля %.1f%%", pct)).append('\n');
            sb.append("Разлив ").append(liters(s.beer)).append(" л, ПЭТ ").append(liters(s.pet))
                    .append(" л, сальдо ").append(liters(saldo)).append(" л\n");
            sb.append("pet_over: ").append(s.petOver).append(", beer_over: ").append(s.beerOver).append('\n');
            appendHits(sb, s.largest);
        }
        return sb.toString().stripTrailing();
    }

    public static String formatWhen(java.time.Instant instant, ZoneId zone) {
        if (instant == null) {
            return "";
        }
        return DAY.format(instant.atZone(zone));
    }

    public static String formatHm(java.time.Instant instant, ZoneId zone) {
        if (instant == null) {
            return "";
        }
        return HM.format(instant.atZone(zone));
    }

    private static void appendHits(StringBuilder sb, List<TaraHit> hits) {
        if (hits == null || hits.isEmpty()) {
            return;
        }
        sb.append("Крупнейшие:\n");
        for (TaraHit hit : hits) {
            sb.append("- ").append(hit.when == null ? "" : hit.when)
                    .append(' ').append(hit.tradePoint == null ? "" : hit.tradePoint)
                    .append(", ФД ").append(hit.docNumber == null ? "?" : hit.docNumber)
                    .append(", пиво ").append(liters(hit.beer)).append(" л, ПЭТ ").append(liters(hit.pet))
                    .append(" л, ").append(hit.taraClass).append('\n');
        }
    }

    private static String classRu(String taraClass) {
        if ("pet_over".equals(taraClass)) {
            return "лишняя тара";
        }
        if ("beer_over".equals(taraClass)) {
            return "пива больше тары";
        }
        return taraClass == null ? "?" : taraClass;
    }

    static String liters(BigDecimal v) {
        if (v == null) {
            return "0";
        }
        return v.stripTrailingZeros().toPlainString();
    }
}
