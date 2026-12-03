package ru.ofd.marking.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.ofd.marking.domain.repo.ReceiptItemRepository;
import ru.ofd.marking.domain.repo.ReceiptTaraRepository;
import ru.ofd.marking.domain.tara.NameNorm;
import ru.ofd.marking.domain.tara.OperationKinds;
import ru.ofd.marking.domain.tara.PetNames;
import ru.ofd.marking.domain.tara.VolumeCatalog;
import ru.ofd.marking.domain.tara.VolumeRule;
import ru.ofd.marking.domain.entity.PetVolumeRule;
import ru.ofd.marking.domain.repo.PetVolumeRuleRepository;
import ru.ofd.marking.notify.MatrixTexts;

@Service
public class TaraReportService {

    /** Псевдокласс фильтра: чек с ПЭТ и без пива (подмножество pet_over). */
    public static final String PET_NO_BEER = "pet_no_beer";

    private static final DateTimeFormatter PERIOD = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withLocale(Locale.ROOT);

    private final ReceiptTaraRepository taraRepository;
    private final ReceiptItemRepository items;
    private final PetVolumeRuleRepository volumeRules;
    private final SettingsService settings;
    private final ObjectProvider<TradePointRatingService> rating;

    private final OrgNameRegistry orgNames;

    public TaraReportService(ReceiptTaraRepository taraRepository, ReceiptItemRepository items,
                             PetVolumeRuleRepository volumeRules, SettingsService settings,
                             ObjectProvider<TradePointRatingService> rating, OrgNameRegistry orgNames) {
        this.orgNames = orgNames;
        this.taraRepository = taraRepository;
        this.items = items;
        this.volumeRules = volumeRules;
        this.settings = settings;
        this.rating = rating;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> summary(Instant from, Instant to, String inn, Long tradePointId) {
        Totals t = totals(from, to, inn, tradePointId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("receipts", t.receipts);
        body.put("marked", t.marked);
        body.put("plain", t.receipts - t.marked);
        body.put("ok", t.ok);
        body.put("petOver", t.petOver);
        body.put("beerOver", t.beerOver);
        body.put("unknownVolume", t.unknown);
        body.put("petNoBeer", t.petNoBeer);
        body.put("petOverLiters", t.petOverLiters);
        body.put("beerOverLiters", t.beerOverLiters);
        return body;
    }

    /** Страница списка расхождений и общее число строк под фильтром (для пагинации). */
    public record ReceiptsPage(List<Map<String, Object>> items, long total, int page, int size) {
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> receipts(Instant from, Instant to, String inn, Long tradePointId,
                                              String taraClass, int page, int size) {
        return receiptsPage(from, to, inn, tradePointId, taraClass, page, size).items();
    }

    @Transactional(readOnly = true)
    public ReceiptsPage receiptsPage(Instant from, Instant to, String inn, Long tradePointId,
                                     String taraClass, int page, int size) {
        return receiptsPage(from, to, inn, tradePointId, taraClass, page, size, ReceiptColumnFilter.NONE, null);
    }

    /** Same as above plus column filters (AND); total counts rows after the column filters. */
    @Transactional(readOnly = true)
    public ReceiptsPage receiptsPage(Instant from, Instant to, String inn, Long tradePointId,
                                     String taraClass, int page, int size, ReceiptColumnFilter columns) {
        return receiptsPage(from, to, inn, tradePointId, taraClass, page, size, columns, null);
    }

    /** @param itemNorm if set, only receipts that contain this unmarked item (NameNorm). */
    @Transactional(readOnly = true)
    public ReceiptsPage receiptsPage(Instant from, Instant to, String inn, Long tradePointId,
                                     String taraClass, int page, int size, ReceiptColumnFilter columns,
                                     String itemNorm) {
        ReceiptColumnFilter cf = columns == null ? ReceiptColumnFilter.NONE : columns;
        String norm = ru.ofd.marking.domain.tara.NameNorm.normalize(itemNorm);
        boolean byItem = !norm.isEmpty();
        List<Map<String, Object>> all = new ArrayList<>();
        for (Row row : rows(from, to, inn, tradePointId, taraClass, norm)) {
            // «none» скрываем в списке расхождений, но показываем в выборках all_receipts / marked / plain
            // и в отборе чеков по конкретной немаркированной позиции.
            if ("none".equals(row.taraClass) && !includeClassNone(taraClass) && !byItem) {
                continue;
            }
            Map<String, Object> m = row.toMap();
            m.put("orgName", orgNames.label(row.inn));
            if (cf.matches(m)) {
                all.add(m);
            }
        }
        all.sort(Comparator.comparing((Map<String, Object> m) -> (Instant) m.get("docDateTime")).reversed());
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, size);
        int fromIdx = safePage * safeSize;
        if (fromIdx >= all.size()) {
            return new ReceiptsPage(List.of(), all.size(), safePage, safeSize);
        }
        return new ReceiptsPage(new ArrayList<>(all.subList(fromIdx, Math.min(all.size(), fromIdx + safeSize))),
                all.size(), safePage, safeSize);
    }

    /**
     * Почасовая сводка за календарный день Europe/Samara (или matrix_zone): 24 строки (0–23) и итог.
     * doc_date_time в БД — timestamptz реального момента; границы суток и номер часа считаются в этом поясе.
     * В каждой строке чеки с маркировкой и без, классы тары и отдельно «ПЭТ без пива».
     */
    @Transactional(readOnly = true)
    public Map<String, Object> hourly(LocalDate date, String inn) {
        // doc_date_time — timestamptz реального момента; сутки и часы сводки — Europe/Samara
        // (настройки matrix_zone), а не поля UTC. Иначе утренние чеки (00:00–03:59 Самара)
        // попадают в предыдущие сутки UTC, а дневные сдвигаются на −4 часа.
        ZoneId zone = zone();
        ZonedDateTime start = date.atStartOfDay(zone);
        Instant from = start.toInstant();
        Instant to = start.plusDays(1).toInstant();
        Totals[] buckets = new Totals[24];
        for (int h = 0; h < 24; h++) {
            buckets[h] = new Totals();
        }
        Totals day = new Totals();
        for (Row row : rows(from, to, inn, null, null)) {
            int hour = row.when.atZone(zone).getHour();
            buckets[hour].add(row);
            day.add(row);
        }
        List<Map<String, Object>> hours = new ArrayList<>();
        for (int h = 0; h < 24; h++) {
            Map<String, Object> m = buckets[h].toMap();
            m.put("hour", h);
            m.put("from", start.plusHours(h).toInstant());
            m.put("to", start.plusHours(h + 1L).toInstant());
            hours.add(m);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("date", date.toString());
        body.put("zone", zone.getId());
        body.put("inn", inn == null || inn.isBlank() ? null : inn);
        body.put("hours", hours);
        body.put("totals", day.toMap());
        return body;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> byTradePoint(Instant from, Instant to, String inn) {
        Map<Long, Map<String, Object>> acc = new LinkedHashMap<>();
        for (Row row : rows(from, to, inn, null, null)) {
            if ("none".equals(row.taraClass) && row.beer.signum() == 0 && row.pet.signum() == 0) {
                continue;
            }
            Map<String, Object> cell = acc.computeIfAbsent(row.tradePointId, id -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("tradePointId", id);
                m.put("displayName", row.tradePoint);
                m.put("beerLiters", BigDecimal.ZERO);
                m.put("petCapacityLiters", BigDecimal.ZERO);
                m.put("ok", 0L);
                m.put("petOver", 0L);
                m.put("beerOver", 0L);
                return m;
            });
            cell.put("beerLiters", ((BigDecimal) cell.get("beerLiters")).add(row.beer));
            cell.put("petCapacityLiters", ((BigDecimal) cell.get("petCapacityLiters")).add(row.pet));
            String key = switch (row.taraClass) {
                case "ok" -> "ok";
                case "pet_over" -> "petOver";
                case "beer_over" -> "beerOver";
                default -> null;
            };
            if (key != null) {
                cell.put(key, ((Long) cell.get(key)) + 1);
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> cell : acc.values()) {
            BigDecimal beer = (BigDecimal) cell.get("beerLiters");
            BigDecimal pet = (BigDecimal) cell.get("petCapacityLiters");
            cell.put("saldoLiters", pet.subtract(beer));
            out.add(cell);
        }
        out.sort(Comparator.comparing(m -> String.valueOf(m.get("displayName"))));
        return out;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> unknown() {
        VolumeCatalog catalog = catalog();
        Map<String, long[]> counts = new LinkedHashMap<>();
        Map<String, String[]> meta = new LinkedHashMap<>();
        for (Object[] row : items.petPrices()) {
            String inn = row[0] == null ? "" : row[0].toString();
            String name = row[1] == null ? "" : row[1].toString();
            Long price = row[2] == null ? null : ((Number) row[2]).longValue();
            long n = ((Number) row[3]).longValue();
            String norm = NameNorm.normalize(name);
            if (!PetNames.isPet(norm) || price == null) {
                continue;
            }
            if (catalog.litersPerBottle(inn, norm, price) != null) {
                continue;
            }
            String key = inn + "|" + norm + "|" + price;
            counts.computeIfAbsent(key, k -> new long[1])[0] += n;
            meta.putIfAbsent(key, new String[] {inn, norm, String.valueOf(price)});
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (var e : counts.entrySet()) {
            String[] m = meta.get(e.getKey());
            long raw = Long.parseLong(m[2]);
            BigDecimal rubles = BigDecimal.valueOf(raw).movePointLeft(raw % 100 == 0 ? 2 : 0);
            if (raw > 100 && raw % 100 == 0) {
                rubles = BigDecimal.valueOf(raw).movePointLeft(2);
            } else if (raw >= 1000) {
                rubles = BigDecimal.valueOf(raw).movePointLeft(2);
            } else {
                rubles = BigDecimal.valueOf(raw);
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("inn", m[0]);
            row.put("orgName", orgNames.label(m[0]));
            row.put("name", m[1]);
            row.put("priceRubles", rubles.setScale(2, RoundingMode.HALF_UP));
            row.put("receipts", e.getValue()[0]);
            out.add(row);
        }
        out.sort(Comparator.comparing((Map<String, Object> m) -> ((Number) m.get("receipts")).longValue()).reversed());
        return out;
    }

    @Transactional(readOnly = true)
    public String hourlyText(Instant from, Instant to) {
        ZoneId zone = zone();
        Totals t = totals(from, to, null, null);
        List<MatrixTexts.InnRow> inns = new ArrayList<>();
        // Пересчёт маркировки по юрлицам на тех же строках, что и тара, плюс чеки без тары не теряем:
        // totals считает маркировку по строкам тары. Для дайджеста этого достаточно после классификации.
        Map<String, long[]> byInn = new LinkedHashMap<>();
        for (Row row : rows(from, to, null, null, null)) {
            long[] c = byInn.computeIfAbsent(row.inn == null ? "" : row.inn, k -> new long[2]);
            c[0]++;
            if (row.marked) {
                c[1]++;
            }
        }
        for (var e : byInn.entrySet()) {
            inns.add(new MatrixTexts.InnRow(e.getKey(), orgNames.name(e.getKey()), e.getValue()[0], e.getValue()[1]));
        }
        List<MatrixTexts.TaraHit> largest = largest(from, to, null, 5);
        String label = PERIOD.format(from.atZone(zone)) + "–" + PERIOD.format(to.atZone(zone));
        return MatrixTexts.hourly(new MatrixTexts.Hourly(label, t.receipts, t.marked, t.receipts - t.marked, inns,
                t.petOver, t.beerOver, t.petOverLiters, t.beerOverLiters, largest));
    }

    @Transactional(readOnly = true)
    public String endOfDayText(Instant from, Instant to) {
        ZoneId zone = zone();
        Map<Long, List<Row>> byPoint = new LinkedHashMap<>();
        for (Row row : rows(from, to, null, null, null)) {
            byPoint.computeIfAbsent(row.tradePointId, k -> new ArrayList<>()).add(row);
        }
        List<MatrixTexts.StoreDay> stores = new ArrayList<>();
        for (List<Row> group : byPoint.values()) {
            long receipts = group.size();
            long marked = group.stream().filter(r -> r.marked).count();
            BigDecimal beer = group.stream().map(r -> r.beer).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal pet = group.stream().map(r -> r.pet).reduce(BigDecimal.ZERO, BigDecimal::add);
            long petOver = group.stream().filter(r -> "pet_over".equals(r.taraClass)).count();
            long beerOver = group.stream().filter(r -> "beer_over".equals(r.taraClass)).count();
            List<MatrixTexts.TaraHit> hits = group.stream()
                    .filter(r -> "pet_over".equals(r.taraClass) || "beer_over".equals(r.taraClass))
                    .sorted(Comparator.comparing((Row r) -> r.pet.subtract(r.beer).abs()).reversed())
                    .limit(5)
                    .map(r -> new MatrixTexts.TaraHit(MatrixTexts.formatHm(r.when, zone), r.tradePoint, r.docNumber,
                            r.beer, r.pet, r.taraClass))
                    .toList();
            stores.add(new MatrixTexts.StoreDay(group.get(0).tradePoint, receipts, marked, receipts - marked,
                    beer, pet, petOver, beerOver, hits));
        }
        stores.sort(Comparator.comparing(MatrixTexts.StoreDay::tradePoint));
        String day = from.atZone(zone).toLocalDate().toString();
        String text = MatrixTexts.endOfDay(day, stores);
        TradePointRatingService ratingService = rating.getIfAvailable();
        String ratingBlock = ratingService == null ? "" : ratingService.matrixBlock(from, to);
        return ratingBlock.isBlank() ? text : text + "\n\n" + ratingBlock;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> largeGaps(Instant from, Instant to, BigDecimal threshold) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Row row : rows(from, to, null, null, null)) {
            BigDecimal delta;
            if ("pet_over".equals(row.taraClass)) {
                delta = row.pet.subtract(row.beer);
            } else if ("beer_over".equals(row.taraClass)) {
                delta = row.beer.subtract(row.pet);
            } else {
                continue;
            }
            if (threshold != null && delta.compareTo(threshold) >= 0) {
                Map<String, Object> map = row.toMap();
                map.put("deltaLiters", delta);
                out.add(map);
            }
        }
        out.sort(Comparator.comparing((Map<String, Object> m) -> (BigDecimal) m.get("deltaLiters")).reversed());
        return out;
    }

    public List<MatrixTexts.TaraHit> largest(Instant from, Instant to, String inn, int limit) {
        ZoneId zone = zone();
        return rows(from, to, inn, null, null).stream()
                .filter(r -> "pet_over".equals(r.taraClass) || "beer_over".equals(r.taraClass))
                .sorted(Comparator.comparing((Row r) -> r.pet.subtract(r.beer).abs()).reversed())
                .limit(limit)
                .map(r -> new MatrixTexts.TaraHit(MatrixTexts.formatHm(r.when, zone), r.tradePoint, r.docNumber,
                        r.beer, r.pet, r.taraClass))
                .toList();
    }

    private Totals totals(Instant from, Instant to, String inn, Long tradePointId) {
        Totals t = new Totals();
        for (Row row : rows(from, to, inn, tradePointId, null)) {
            t.add(row);
        }
        return t;
    }

    /**
     * class=all_receipts — все чеки периода; marked / plain — с маркировкой и без
     * (включая чеки без расхождения тары). Остальные значения — как раньше.
     */
    static boolean includeClassNone(String taraClass) {
        return "all_receipts".equals(taraClass) || "marked".equals(taraClass) || "plain".equals(taraClass);
    }

    static boolean classMatches(Row row, String taraClass) {
        if (taraClass == null || taraClass.isBlank() || "all_receipts".equals(taraClass)) {
            return true;
        }
        if ("marked".equals(taraClass)) {
            return row.marked;
        }
        if ("plain".equals(taraClass)) {
            return !row.marked;
        }
        if (PET_NO_BEER.equals(taraClass)) {
            return row.petNoBeer();
        }
        return taraClass.equals(row.taraClass);
    }

    private List<Row> rows(Instant from, Instant to, String inn, Long tradePointId, String taraClass) {
        return rows(from, to, inn, tradePointId, taraClass, "");
    }

    private List<Row> rows(Instant from, Instant to, String inn, Long tradePointId, String taraClass, String itemNorm) {
        boolean returns = settings.flag("tara_include_returns", false);
        List<Row> out = new ArrayList<>();
        List<Object[]> rawRows = (itemNorm != null && !itemNorm.isBlank())
                ? taraRepository.windowUnmarkedItem(from, to, itemNorm)
                : taraRepository.window(from, to);
        for (Object[] raw : rawRows) {
            Row row = Row.of(raw);
            if (inn != null && !inn.isBlank() && !inn.equals(row.inn)) {
                continue;
            }
            if (tradePointId != null && !tradePointId.equals(row.tradePointId)) {
                continue;
            }
            if (!classMatches(row, taraClass)) {
                continue;
            }
            if (!OperationKinds.inTaraDigest(row.operation, returns)) {
                continue;
            }
            out.add(row);
        }
        return out;
    }

    private VolumeCatalog catalog() {
        List<VolumeRule> rules = new ArrayList<>();
        for (PetVolumeRule rule : volumeRules.findAll()) {
            rules.add(new VolumeRule(rule.getInn(), rule.getNameNorm(), rule.getPriceRubles(), rule.getLiters(), rule.isActive()));
        }
        return new VolumeCatalog(rules);
    }

    private ZoneId zone() {
        try {
            return ZoneId.of(settings.get("matrix_zone", "Europe/Samara"));
        } catch (Exception e) {
            return ZoneId.of("Europe/Samara");
        }
    }

    public ZoneId zoneId() {
        return zone();
    }

    private static final class Totals {
        long receipts;
        long marked;
        long ok;
        long petOver;
        long beerOver;
        long unknown;
        long petNoBeer;
        BigDecimal petOverLiters = BigDecimal.ZERO;
        BigDecimal beerOverLiters = BigDecimal.ZERO;

        void add(Row row) {
            receipts++;
            if (row.marked) {
                marked++;
            }
            if (row.petNoBeer()) {
                petNoBeer++;
            }
            switch (row.taraClass) {
                case "ok" -> ok++;
                case "pet_over" -> {
                    petOver++;
                    petOverLiters = petOverLiters.add(row.pet.subtract(row.beer).max(BigDecimal.ZERO));
                }
                case "beer_over" -> {
                    beerOver++;
                    beerOverLiters = beerOverLiters.add(row.beer.subtract(row.pet).max(BigDecimal.ZERO));
                }
                case "unknown_volume" -> unknown++;
                default -> {
                }
            }
        }

        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("receipts", receipts);
            m.put("marked", marked);
            m.put("plain", receipts - marked);
            m.put("ok", ok);
            m.put("petOver", petOver);
            m.put("beerOver", beerOver);
            m.put("petNoBeer", petNoBeer);
            m.put("unknownVolume", unknown);
            m.put("petOverLiters", petOverLiters);
            m.put("beerOverLiters", beerOverLiters);
            return m;
        }
    }

    private static final class Row {
        final Long id;
        final Instant when;
        final String tradePoint;
        final Long docNumber;
        final String inn;
        final BigDecimal beer;
        final BigDecimal pet;
        final String taraClass;
        final boolean marked;
        final String operation;
        final Long tradePointId;

        private Row(Long id, Instant when, String tradePoint, Long docNumber, String inn, BigDecimal beer,
                    BigDecimal pet, String taraClass, boolean marked, String operation, Long tradePointId) {
            this.id = id;
            this.when = when;
            this.tradePoint = tradePoint;
            this.docNumber = docNumber;
            this.inn = inn;
            this.beer = beer;
            this.pet = pet;
            this.taraClass = taraClass;
            this.marked = marked;
            this.operation = operation;
            this.tradePointId = tradePointId;
        }

        static Row of(Object[] raw) {
            return new Row(
                    raw[0] == null ? null : ((Number) raw[0]).longValue(),
                    (Instant) raw[1],
                    raw[2] == null ? "" : raw[2].toString(),
                    raw[3] == null ? null : ((Number) raw[3]).longValue(),
                    raw[4] == null ? null : raw[4].toString(),
                    decimal(raw[5]),
                    decimal(raw[6]),
                    raw[7] == null ? "none" : raw[7].toString(),
                    truth(raw[8]),
                    raw[9] == null ? null : raw[9].toString(),
                    raw[10] == null ? null : ((Number) raw[10]).longValue());
        }

        private static BigDecimal decimal(Object value) {
            if (value == null) {
                return BigDecimal.ZERO;
            }
            if (value instanceof BigDecimal d) {
                return d;
            }
            return new BigDecimal(value.toString());
        }

        private static boolean truth(Object value) {
            if (value instanceof Boolean b) {
                return b;
            }
            if (value instanceof Number n) {
                return n.intValue() != 0;
            }
            return false;
        }

        /** ПЭТ продан, а пива (разлива) в чеке нет совсем. */
        boolean petNoBeer() {
            return pet.signum() > 0 && beer.signum() == 0;
        }

        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("receiptId", id);
            m.put("docDateTime", when);
            m.put("tradePoint", tradePoint);
            m.put("tradePointId", tradePointId);
            m.put("docNumber", docNumber);
            m.put("inn", inn);
            m.put("beerLiters", beer);
            m.put("petCapacityLiters", pet);
            m.put("saldoLiters", pet.subtract(beer));
            m.put("taraClass", taraClass);
            m.put("hasMarkedGoods", marked);
            m.put("petWithoutBeer", petNoBeer());
            return m;
        }
    }
}
