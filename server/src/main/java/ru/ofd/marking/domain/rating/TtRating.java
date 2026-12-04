package ru.ofd.marking.domain.rating;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import ru.ofd.marking.domain.ProductGroup;

/**
 * Рейтинг торговых точек (и та же сводка в разрезе юрлиц) по уже существующим метрикам центра.
 *
 * <p>Новых правил маркировки здесь нет, только агрегирование того, что центр уже хранит:
 * <ul>
 *   <li>чек «с маркой» — {@code receipt.has_marked_goods} (как на «Дашборде ТТ» и в часовой сводке);</li>
 *   <li>позиция «с маркой» — {@code receipt_item.is_marked} (тег 1163 / признак 1212 = 31, 33, см. MarkingDetector);</li>
 *   <li>группа товара — {@code receipt_item.product_group} (классификатор номенклатуры, как в «Группах» и «Матрице»);</li>
 *   <li>тара — классы {@code pet_over} / {@code beer_over} из {@code receipt_tara} (как во вкладке «Тара и разлив»).</li>
 * </ul>
 *
 * <p><b>Показатель рейтинга</b> — доля чеков без единой марки среди всех чеков точки за период:
 * {@code unmarkedPercent = чеков с has_marked_goods = false / всех чеков точки × 100}.
 * В знаменатель входят чеки прихода (продажи); возвраты и расходы отбрасываются тем же правилом, что в сводке тары
 * ({@code OperationKinds.inTaraDigest}, настройка {@code tara_include_returns}).
 * Маркируемые группы ({@code tt_rating_marked_groups}, по умолчанию {@link #DEFAULT_MARKED_GROUPS}) остаются
 * в сводке как детализация и на место / «Долю без марки, %» не влияют.
 * Чем выше доля — тем хуже точка. Точки без чеков за период в рейтинг не попадают
 * (место пустое) и стоят в конце списка при любом направлении сортировки.
 *
 * <p>Порядок «сначала худшие»: доля без марки ↓, затем число чеков без марки ↓, затем чеков с проблемной тарой ↓,
 * затем название ТТ. «Сначала лучшие» — тот же ключ в обратном порядке. Место (rank) всегда считается по
 * порядку «сначала худшие», так что №1 — худшая точка, независимо от выбранной сортировки таблицы.
 */
public final class TtRating {

    public static final List<ProductGroup> DEFAULT_MARKED_GROUPS = List.of(
            ProductGroup.BEER, ProductGroup.TOBACCO, ProductGroup.NICOTINE,
            ProductGroup.WATER, ProductGroup.DAIRY, ProductGroup.JUICE);

    /** Столбцы, по которым разрешена сортировка (ключи строк {@link Row#toMap()}). */
    public static final List<String> SORT_KEYS = List.of(
            "rank", "tradePoint", "orgName", "receipts", "markedReceipts", "plainReceipts", "markedReceiptsPercent",
            "markedGroupReceipts", "unmarkedGroupReceipts",
            "markedGroupItems", "markedGroupItemsMarked", "unmarkedItems", "unmarkedPercent", "beerItems",
            "beerUnmarked", "petOver", "beerOver", "revenueRub", "tradePoints");

    public record TradePointInfo(Long id, String displayName, String address, String place) {
    }

    public record ReceiptFact(Long tradePointId, String inn, long receipts, long markedReceipts, long sumKopecks) {
    }

    public record ItemFact(Long tradePointId, String inn, ProductGroup group, long items, long markedItems) {
    }

    /** Чеки с товаром маркируемых групп (знаменатель) и из них без единой марки (числитель). Группы уже отобраны в запросе. */
    public record MarkableReceiptFact(Long tradePointId, String inn, long receipts, long unmarkedReceipts) {
    }

    public record TaraFact(Long tradePointId, String inn, String taraClass, long receipts) {
    }

    public record KktFact(Long tradePointId, String regNumber) {
    }

    public record Facts(List<ReceiptFact> receipts, List<ItemFact> items, List<TaraFact> tara, List<KktFact> kkts,
                        List<MarkableReceiptFact> markableReceipts) {
    }

    private TtRating() {
    }

    /** Строки по ТТ, отсортированные «сначала худшие», с проставленным местом. */
    public static List<Row> byTradePoint(Facts facts, Map<Long, TradePointInfo> points,
                                         Collection<ProductGroup> markedGroups, Function<String, String> orgName) {
        Map<Long, Row> acc = new LinkedHashMap<>();
        Function<Long, Row> row = id -> acc.computeIfAbsent(id, k -> {
            TradePointInfo tp = points.get(k);
            Row r = new Row();
            r.tradePointId = k;
            r.tradePoint = tp == null ? "?" : nz(tp.displayName());
            r.address = tp == null ? "" : nz(tp.address());
            r.place = tp == null ? "" : nz(tp.place());
            return r;
        });
        accumulate(facts, markedGroups, k -> row.apply(k.tradePointId()));
        for (KktFact k : facts.kkts()) {
            Row r = acc.get(k.tradePointId());
            if (r != null && k.regNumber() != null && !k.regNumber().isBlank()) {
                r.kkts.add(k.regNumber());
            }
        }
        for (Row r : acc.values()) {
            r.tradePoints = 1;
            r.resolveOrg(orgName);
        }
        return ranked(acc.values());
    }

    /** Та же сводка, свёрнутая по юрлицам (ИНН), с названием юрлица вместо ИНН. */
    public static List<Row> byLegalEntity(Facts facts, Collection<ProductGroup> markedGroups,
                                          Function<String, String> orgName) {
        Map<String, Row> acc = new LinkedHashMap<>();
        Map<String, Set<Long>> points = new LinkedHashMap<>();
        accumulate(facts, markedGroups, key -> {
            String inn = nz(key.inn());
            points.computeIfAbsent(inn, k -> new LinkedHashSet<>()).add(key.tradePointId());
            return acc.computeIfAbsent(inn, k -> new Row());
        });
        for (var e : acc.entrySet()) {
            Row r = e.getValue();
            r.inns.add(e.getKey());
            r.tradePoints = points.getOrDefault(e.getKey(), Set.of()).size();
            r.resolveOrg(orgName);
            r.tradePoint = r.orgName;
        }
        return ranked(acc.values());
    }

    /** Ключ строки для группировки: ТТ + ИНН из факта. */
    private record Key(Long tradePointId, String inn) {
    }

    private static void accumulate(Facts facts, Collection<ProductGroup> markedGroups, Function<Key, Row> rowFor) {
        Set<ProductGroup> marked = Set.copyOf(markedGroups);
        for (ReceiptFact f : facts.receipts()) {
            Row r = rowFor.apply(new Key(f.tradePointId(), f.inn()));
            r.inns.add(nz(f.inn()));
            r.receipts += f.receipts();
            r.markedReceipts += f.markedReceipts();
            r.sumKopecks += f.sumKopecks();
        }
        for (ItemFact f : facts.items()) {
            Row r = rowFor.apply(new Key(f.tradePointId(), f.inn()));
            r.inns.add(nz(f.inn()));
            if (f.group() != null && marked.contains(f.group())) {
                r.markedGroupItems += f.items();
                r.markedGroupItemsMarked += f.markedItems();
            }
            if (f.group() == ProductGroup.BEER) {
                r.beerItems += f.items();
                r.beerUnmarked += f.items() - f.markedItems();
            }
        }
        if (facts.markableReceipts() != null) {
            for (MarkableReceiptFact f : facts.markableReceipts()) {
                Row r = rowFor.apply(new Key(f.tradePointId(), f.inn()));
                r.inns.add(nz(f.inn()));
                r.markedGroupReceipts += f.receipts();
                r.unmarkedGroupReceipts += f.unmarkedReceipts();
            }
        }
        for (TaraFact f : facts.tara()) {
            Row r = rowFor.apply(new Key(f.tradePointId(), f.inn()));
            r.inns.add(nz(f.inn()));
            if ("pet_over".equals(f.taraClass())) {
                r.petOver += f.receipts();
            } else if ("beer_over".equals(f.taraClass())) {
                r.beerOver += f.receipts();
            }
        }
    }

    private static List<Row> ranked(Collection<Row> rows) {
        List<Row> out = new ArrayList<>(rows);
        out.sort(WORST_FIRST);
        int rank = 0;
        for (Row r : out) {
            r.rank = r.rated() ? ++rank : null;
        }
        return out;
    }

    /** «Сначала худшие»; точки без чеков за период — в конце. */
    public static final Comparator<Row> WORST_FIRST = Comparator
            .comparing((Row r) -> r.rated() ? 0 : 1)
            .thenComparing(Comparator.comparingDouble((Row r) -> r.rated() ? r.unmarkedPercent() : 0).reversed())
            .thenComparing(Comparator.comparingLong((Row r) -> r.plainReceipts()).reversed())
            .thenComparing(Comparator.comparingLong((Row r) -> r.petOver + r.beerOver).reversed())
            .thenComparing(r -> r.tradePoint == null ? "" : r.tradePoint.toLowerCase(Locale.ROOT));

    /**
     * Сортировка таблицы. {@code sort = unmarkedPercent} (или пусто / rank) — рейтинговый ключ:
     * {@code desc} — сначала худшие, {@code asc} — сначала лучшие. Любой другой столбец из {@link #SORT_KEYS}
     * сортируется по значению; строки без значения (например, без чеков за период) всегда в конце.
     */
    public static List<Row> sort(List<Row> rows, String sort, String dir) {
        boolean asc = "asc".equalsIgnoreCase(dir);
        String key = sort == null || sort.isBlank() ? "unmarkedPercent" : sort;
        if (!SORT_KEYS.contains(key)) {
            throw new IllegalArgumentException("Неизвестный столбец сортировки: " + key);
        }
        List<Row> out = new ArrayList<>(rows);
        if ("unmarkedPercent".equals(key) || "rank".equals(key)) {
            boolean bestFirst = "rank".equals(key) ? !asc : asc;
            Comparator<Row> c = bestFirst ? ratedLast(WORST_FIRST.reversed()) : WORST_FIRST;
            out.sort(c);
            return out;
        }
        Comparator<Object> values = (a, b) -> compareValues(a, b);
        Comparator<Row> byValue = Comparator.comparing((Row r) -> r.toMap().get(key) == null ? 1 : 0)
                .thenComparing(r -> r.toMap().get(key), asc ? values : values.reversed())
                .thenComparing(WORST_FIRST);
        out.sort(byValue);
        return out;
    }

    private static Comparator<Row> ratedLast(Comparator<Row> c) {
        return Comparator.comparing((Row r) -> r.rated() ? 0 : 1).thenComparing(c);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static int compareValues(Object a, Object b) {
        if (a == null || b == null) {
            return a == null ? (b == null ? 0 : 1) : -1;
        }
        if (a instanceof Number x && b instanceof Number y) {
            return Double.compare(x.doubleValue(), y.doubleValue());
        }
        if (a instanceof Comparable ca && a.getClass().isInstance(b)) {
            if (a instanceof String sa) {
                return sa.compareToIgnoreCase((String) b);
            }
            return ca.compareTo(b);
        }
        return String.valueOf(a).compareToIgnoreCase(String.valueOf(b));
    }

    public static final class Row {
        Integer rank;
        Long tradePointId;
        String tradePoint = "";
        String address = "";
        String place = "";
        final Set<String> kkts = new TreeSet<>();
        final Set<String> inns = new TreeSet<>();
        final Map<String, String> orgs = new TreeMap<>();
        String orgName = "";
        long tradePoints;
        long receipts;
        long markedReceipts;
        long sumKopecks;
        long markedGroupReceipts;
        long unmarkedGroupReceipts;
        long markedGroupItems;
        long markedGroupItemsMarked;
        long beerItems;
        long beerUnmarked;
        long petOver;
        long beerOver;

        void resolveOrg(Function<String, String> orgName) {
            inns.remove("");
            List<String> names = new ArrayList<>();
            for (String inn : inns) {
                String name = orgName.apply(inn);
                orgs.put(inn, name);
                names.add(name);
            }
            this.orgName = names.isEmpty() ? "(юрлицо не указано)" : String.join(", ", names);
        }

        public boolean rated() {
            return receipts > 0;
        }

        public long unmarkedItems() {
            return markedGroupItems - markedGroupItemsMarked;
        }

        public long plainReceipts() {
            return receipts - markedReceipts;
        }

        public double unmarkedPercent() {
            return receipts == 0 ? 0 : plainReceipts() * 100.0 / receipts;
        }

        public Integer rank() {
            return rank;
        }

        public String tradePoint() {
            return tradePoint;
        }

        public Long tradePointId() {
            return tradePointId;
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("rank", rank);
            m.put("tradePointId", tradePointId);
            m.put("tradePoint", tradePoint);
            m.put("address", address);
            m.put("place", place);
            m.put("kkts", String.join(", ", kkts));
            m.put("orgName", orgName);
            m.put("inns", String.join(", ", inns));
            m.put("tradePoints", tradePoints);
            m.put("receipts", receipts);
            m.put("markedReceipts", markedReceipts);
            m.put("plainReceipts", receipts - markedReceipts);
            m.put("markedReceiptsPercent", receipts == 0 ? null : round1(markedReceipts * 100.0 / receipts));
            m.put("markedGroupReceipts", markedGroupReceipts);
            m.put("unmarkedGroupReceipts", unmarkedGroupReceipts);
            m.put("markedGroupItems", markedGroupItems);
            m.put("markedGroupItemsMarked", markedGroupItemsMarked);
            m.put("unmarkedItems", unmarkedItems());
            m.put("unmarkedPercent", rated() ? round1(unmarkedPercent()) : null);
            m.put("beerItems", beerItems);
            m.put("beerUnmarked", beerUnmarked);
            m.put("petOver", petOver);
            m.put("beerOver", beerOver);
            m.put("revenueRub", BigDecimal.valueOf(sumKopecks).movePointLeft(2).setScale(2, RoundingMode.HALF_UP));
            return m;
        }

        private static Double round1(double v) {
            return BigDecimal.valueOf(v).setScale(1, RoundingMode.HALF_UP).doubleValue();
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
