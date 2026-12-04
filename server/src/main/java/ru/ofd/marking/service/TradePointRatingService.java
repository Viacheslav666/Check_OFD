package ru.ofd.marking.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.ofd.marking.domain.ProductGroup;
import ru.ofd.marking.domain.rating.TtRating;
import ru.ofd.marking.domain.repo.RatingQueryRepository;
import ru.ofd.marking.domain.repo.TradePointRepository;
import ru.ofd.marking.domain.tara.OperationKinds;
import ru.ofd.marking.supervisors.Supervisor;
import ru.ofd.marking.supervisors.SupervisorService;

/**
 * Сводка «По юрлицам / По ТТ» с рейтингом точек. Как считается рейтинг — см. {@link TtRating}.
 * Учитываются те же чеки, что и в часовой сводке Matrix: продажи (возвраты и расходы — только если включена
 * настройка {@code tara_include_returns}).
 */
@Service
@Transactional(readOnly = true)
public class TradePointRatingService {

    public static final String MARKED_GROUPS_SETTING = "tt_rating_marked_groups";
    public static final String MATRIX_TOP_SETTING = "matrix_tt_rating_top";

    private final RatingQueryRepository queries;
    private final TradePointRepository tradePoints;
    private final SettingsService settings;
    private final LegalEntityNames names;
    private final ObjectProvider<SupervisorService> supervisors;

    public TradePointRatingService(RatingQueryRepository queries, TradePointRepository tradePoints,
                                   SettingsService settings, LegalEntityNames names,
                                   ObjectProvider<SupervisorService> supervisors) {
        this.queries = queries;
        this.tradePoints = tradePoints;
        this.settings = settings;
        this.names = names;
        this.supervisors = supervisors;
    }

    public List<Map<String, Object>> byTradePoint(Instant from, Instant to, String inn, String sort, String dir) {
        return byTradePoint(from, to, inn, sort, dir, null);
    }

    /**
     * Рейтинг по ТТ. В каждой строке — супервайзер точки ({@code supervisorId}, {@code supervisorName}).
     * supervisorId: null — все точки, 0 — точки без супервайзера, иначе — точки этого супервайзера.
     */
    public List<Map<String, Object>> byTradePoint(Instant from, Instant to, String inn, String sort, String dir,
                                                  Long supervisorId) {
        Map<Long, TtRating.TradePointInfo> points = new HashMap<>();
        tradePoints.findAll().forEach(tp -> points.put(tp.getId(),
                new TtRating.TradePointInfo(tp.getId(), tp.getDisplayName(), tp.getAddress(), tp.getPlace())));
        Map<String, String> orgs = names.snapshot();
        List<TtRating.Row> rows = TtRating.byTradePoint(facts(from, to, inn), points, markedGroups(),
                i -> LegalEntityNames.label(orgs, i));
        List<Map<String, Object>> out = maps(TtRating.sort(rows, sort, dir));
        SupervisorService sup = supervisors.getIfAvailable();
        Map<Long, Supervisor> byPoint = sup == null ? Map.of() : sup.supervisorsByPoint();
        java.util.Set<Long> hiddenIds = new java.util.HashSet<>();
        tradePoints.findByHiddenTrue().forEach(h -> hiddenIds.add(h.getId()));
        List<Map<String, Object>> filtered = new ArrayList<>();
        for (Map<String, Object> m : out) {
            Object tp = m.get("tradePointId");
            if (tp != null && hiddenIds.contains(((Number) tp).longValue())) {
                continue;
            }
            Supervisor s = tp == null ? null : byPoint.get(((Number) tp).longValue());
            m.put("supervisorId", s == null ? null : s.id());
            m.put("supervisorName", s == null ? "" : s.name());
            if (supervisorId == null
                    || (supervisorId == 0 && s == null)
                    || (s != null && s.id().equals(supervisorId))) {
                filtered.add(m);
            }
        }
        return filtered;
    }

    /** Проблемная точка: доля без марки не ниже порога или есть чеки с расхождением тары. */
    public static boolean isProblem(Map<String, Object> row, double thresholdPercent) {
        Object pct = row.get("unmarkedPercent");
        boolean unmarked = pct instanceof Number n && n.doubleValue() >= thresholdPercent && n.doubleValue() > 0;
        long tara = num(row.get("petOver")) + num(row.get("beerOver"));
        return unmarked || tara > 0;
    }

    public List<Map<String, Object>> byLegalEntity(Instant from, Instant to, String inn, String sort, String dir) {
        Map<String, String> orgs = names.snapshot();
        List<TtRating.Row> rows = TtRating.byLegalEntity(facts(from, to, inn), markedGroups(),
                i -> LegalEntityNames.label(orgs, i));
        return maps(TtRating.sort(rows, sort, dir));
    }

    /** Описание метода для API и шапки выгрузки. */
    public Map<String, Object> method() {
        Map<String, Object> m = new LinkedHashMap<>();
        List<ProductGroup> groups = markedGroups();
        m.put("markedGroups", groups.stream().map(Enum::name).toList());
        m.put("markedGroupsRu", groups.stream().map(ProductGroup::getTitleRu).toList());
        m.put("includeReturns", settings.flag("tara_include_returns", false));
        m.put("formula", "Доля без марки = чеков с товаром маркируемых групп, в которых нет ни одной марки "
                + "/ всех чеков с товаром этих групп × 100. Нет ни одной марки — в чеке нет позиций с кодом маркировки "
                + "(has_marked_goods = false). Место 1 — худшая точка (самая высокая доля). При равенстве: больше чеков "
                + "без марки, затем больше чеков с проблемной тарой. Точки без чеков с товаром маркируемых групп без места, в конце.");
        return m;
    }

    public String methodText() {
        List<ProductGroup> groups = markedGroups();
        return "Маркируемые группы: " + String.join(", ", groups.stream().map(ProductGroup::getTitleRu).toList())
                + ". " + method().get("formula");
    }

    /**
     * Блок «Рейтинг ТТ» для дневной сводки Matrix в общий чат: N худших точек. Пусто, если N = 0 или данных нет.
     * Если включена маршрутизация по супервайзерам и не включено «дублировать в общий чат», точки с активным
     * супервайзером в общий список не попадают — вместо них строка «у кого сколько проблемных точек».
     */
    public String matrixBlock(Instant from, Instant to) {
        int top = settings.integer(MATRIX_TOP_SETTING, 10);
        if (top <= 0) {
            return "";
        }
        SupervisorService sup = supervisors.getIfAvailable();
        boolean split = sup != null && sup.routingEnabled() && !sup.detailsToCommon();
        List<Map<String, Object>> all = byTradePoint(from, to, null, null, null);
        Map<Long, Supervisor> byPoint = split ? sup.supervisorsByPoint() : Map.of();
        List<Map<String, Object>> rows = all.stream()
                .filter(r -> r.get("rank") != null)
                .filter(r -> !split || !hasActive(byPoint, r))
                .limit(top)
                .toList();
        StringBuilder sb = new StringBuilder();
        if (!rows.isEmpty()) {
            sb.append(split ? "Рейтинг ТТ без супервайзера (худшие " : "Рейтинг ТТ (худшие ").append(rows.size())
                    .append(", доля чеков без марки в чеках с маркируемыми группами)\n");
            for (Map<String, Object> r : rows) {
                sb.append(ratingLine(r)).append('\n');
            }
        }
        if (split) {
            double threshold = sup.problemPercent();
            Map<String, Integer> perSupervisor = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (Map<String, Object> r : all) {
                if (hasActive(byPoint, r) && isProblem(r, threshold)) {
                    perSupervisor.merge(byPoint.get(((Number) r.get("tradePointId")).longValue()).name(), 1, Integer::sum);
                }
            }
            if (!perSupervisor.isEmpty()) {
                sb.append("Проблемные ТТ отправлены супервайзерам в личку: ");
                List<String> parts = new ArrayList<>();
                perSupervisor.forEach((name, n) -> parts.add(name + " — " + n));
                sb.append(String.join(", ", parts)).append('\n');
            }
        }
        return sb.toString().stripTrailing();
    }

    /** Строка рейтинга для сообщений Matrix. */
    public static String ratingLine(Map<String, Object> r) {
        StringBuilder sb = new StringBuilder();
        sb.append(r.get("rank")).append(". ").append(r.get("tradePoint"))
                .append(" — ").append(r.get("orgName"))
                .append(": ").append(r.get("unmarkedPercent") == null ? "—"
                        : String.format(Locale.ROOT, "%.1f%%", ((Number) r.get("unmarkedPercent")).doubleValue()))
                .append(" (без марки ").append(r.get("unmarkedGroupReceipts")).append(" из ")
                .append(r.get("markedGroupReceipts"))
                .append(" чек., всего чеков ").append(r.get("receipts"));
        long tara = num(r.get("petOver")) + num(r.get("beerOver"));
        if (tara > 0) {
            sb.append(", тара не сходится в ").append(tara).append(" чек.");
        }
        return sb.append(')').toString();
    }

    private static boolean hasActive(Map<Long, Supervisor> byPoint, Map<String, Object> r) {
        Object tp = r.get("tradePointId");
        Supervisor s = tp == null ? null : byPoint.get(((Number) tp).longValue());
        return s != null && s.active();
    }

    public List<ProductGroup> markedGroups() {
        String raw = settings.get(MARKED_GROUPS_SETTING, "");
        if (raw.isBlank()) {
            return TtRating.DEFAULT_MARKED_GROUPS;
        }
        List<ProductGroup> out = new ArrayList<>();
        for (String part : raw.split("[,;\\s]+")) {
            if (part.isBlank()) {
                continue;
            }
            try {
                ProductGroup g = ProductGroup.valueOf(part.trim().toUpperCase(Locale.ROOT));
                if (!out.contains(g)) {
                    out.add(g);
                }
            } catch (IllegalArgumentException ignored) {
                // неизвестная группа в настройке — пропускаем
            }
        }
        return out.isEmpty() ? TtRating.DEFAULT_MARKED_GROUPS : out;
    }

    TtRating.Facts facts(Instant from, Instant to, String inn) {
        boolean returns = settings.flag("tara_include_returns", false);
        String innFilter = inn == null || inn.isBlank() ? null : inn.trim();
        List<TtRating.ReceiptFact> receipts = new ArrayList<>();
        for (Object[] r : queries.receipts(from, to)) {
            if (keep(r[1], r[2], innFilter, returns)) {
                receipts.add(new TtRating.ReceiptFact(id(r[0]), str(r[1]), num(r[3]), num(r[4]), num(r[5])));
            }
        }
        List<TtRating.ItemFact> items = new ArrayList<>();
        for (Object[] r : queries.items(from, to)) {
            if (keep(r[1], r[2], innFilter, returns)) {
                items.add(new TtRating.ItemFact(id(r[0]), str(r[1]), (ProductGroup) r[3], num(r[4]), num(r[5])));
            }
        }
        List<TtRating.TaraFact> tara = new ArrayList<>();
        for (Object[] r : queries.taraProblems(from, to)) {
            if (keep(r[1], r[2], innFilter, returns)) {
                tara.add(new TtRating.TaraFact(id(r[0]), str(r[1]), str(r[3]), num(r[4])));
            }
        }
        List<TtRating.MarkableReceiptFact> markableReceipts = new ArrayList<>();
        List<ProductGroup> groups = markedGroups();
        if (!groups.isEmpty()) {
            for (Object[] r : queries.markableReceipts(from, to, groups)) {
                if (keep(r[1], r[2], innFilter, returns)) {
                    markableReceipts.add(new TtRating.MarkableReceiptFact(id(r[0]), str(r[1]), num(r[3]), num(r[4])));
                }
            }
        }
        List<TtRating.KktFact> kkts = new ArrayList<>();
        for (Object[] r : queries.kkts(from, to)) {
            kkts.add(new TtRating.KktFact(id(r[0]), str(r[1])));
        }
        return new TtRating.Facts(receipts, items, tara, kkts, markableReceipts);
    }

    private static boolean keep(Object inn, Object operation, String innFilter, boolean returns) {
        if (innFilter != null && !innFilter.equals(str(inn))) {
            return false;
        }
        return OperationKinds.inTaraDigest(str(operation), returns);
    }

    private static List<Map<String, Object>> maps(List<TtRating.Row> rows) {
        return rows.stream().map(TtRating.Row::toMap).toList();
    }

    private static Long id(Object o) {
        return o == null ? null : ((Number) o).longValue();
    }

    private static long num(Object o) {
        return o == null ? 0 : ((Number) o).longValue();
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }
}
