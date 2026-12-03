package ru.ofd.marking.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.ofd.marking.domain.markable.MarkableNameRules;
import ru.ofd.marking.domain.markable.MarkableNameRules.Reason;
import ru.ofd.marking.domain.tara.NameNorm;

/**
 * Топ позиций, проданных без марки, но которые должны быть маркированы:
 * по словарю наименования и/или по истории продаж этой позиции с кодом маркировки.
 */
@Service
public class UnmarkedMarkableService {

    static final List<Integer> LIMITS = List.of(10, 20, 50, 100);
    static final List<String> SORTS = List.of("items", "receipts", "sum", "quantity", "liters");

    private final JdbcTemplate jdbc;

    public UnmarkedMarkableService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> top(Instant from, Instant to, String inn, Long tradePointId,
                                   String reason, String sort, int limit) {
        int safeLimit = LIMITS.contains(Integer.valueOf(limit)) ? limit : 20;
        String safeSort = (sort != null && SORTS.contains(sort)) ? sort : "items";
        Reason want = Reason.parse(reason);
        String innFilter = (inn == null || inn.isBlank()) ? null : inn.trim();

        List<Agg> aggs = loadAggregates(from, to, innFilter, tradePointId);
        Set<String> markedNames = loadMarkedNames();
        Set<String> markedByInn = innFilter == null ? Set.of() : loadMarkedNamesForInn(innFilter);

        Map<String, Row> merged = new HashMap<>();
        for (Agg a : aggs) {
            if (a.norm == null || a.norm.isBlank() || MarkableNameRules.excluded(a.norm)) {
                continue;
            }
            boolean byName = MarkableNameRules.byName(a.norm);
            boolean byHistory = markedNames.contains(a.norm) || markedByInn.contains(a.norm);
            if (!byName && !byHistory) {
                continue;
            }
            Reason got = Reason.of(byName, byHistory);
            if (want != null && want != got) {
                continue;
            }
            Row row = merged.computeIfAbsent(a.norm, k -> new Row(a.norm, byName, byHistory, got));
            row.add(a);
        }

        List<Row> rows = new ArrayList<>(merged.values());
        rows.sort(comparator(safeSort).thenComparing(r -> r.norm));
        if (rows.size() > safeLimit) {
            rows = new ArrayList<>(rows.subList(0, safeLimit));
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("from", from);
        body.put("to", to);
        body.put("inn", innFilter == null ? "" : innFilter);
        body.put("tradePointId", tradePointId);
        body.put("reason", want == null ? "any" : want.code());
        body.put("sort", safeSort);
        body.put("limit", safeLimit);
        body.put("totalNames", merged.size());
        List<Map<String, Object>> out = new ArrayList<>();
        for (Row row : rows) {
            out.add(row.toMap());
        }
        body.put("rows", out);
        return body;
    }

    private List<Agg> loadAggregates(Instant from, Instant to, String inn, Long tradePointId) {
        StringBuilder sql = new StringBuilder("""
                select i.name_norm, i.name, count(*) as items, count(distinct i.receipt_id) as receipts,
                       coalesce(sum(i.total_kopecks), 0) as sum_kopecks, sum(i.quantity) as qty
                  from receipt_item i
                  join receipt r on r.id = i.receipt_id
                  join trade_point tp on tp.id = r.trade_point_id
                 where i.is_marked = false
                   and i.name_norm is not null
                   and r.doc_date_time >= ? and r.doc_date_time < ?
                   and (tp.hidden is null or tp.hidden = false)
                   and (r.operation_type is null
                        or (lower(r.operation_type) not like '%return%'
                            and lower(r.operation_type) not like '%возврат%'
                            and r.operation_type <> '2'
                            and r.operation_type <> '4'))
                """);
        java.util.ArrayList<Object> args = new java.util.ArrayList<>();
        args.add(ts(from));
        args.add(ts(to));
        if (inn != null && !inn.isBlank()) {
            sql.append(" and r.user_inn = ?");
            args.add(inn);
        }
        if (tradePointId != null) {
            sql.append(" and r.trade_point_id = ?");
            args.add(tradePointId);
        }
        sql.append(" group by i.name_norm, i.name");
        return jdbc.query(sql.toString(), (rs, n) -> new Agg(
                rs.getString("name_norm"),
                rs.getString("name"),
                rs.getLong("items"),
                rs.getLong("receipts"),
                rs.getLong("sum_kopecks"),
                rs.getBigDecimal("qty")
        ), args.toArray());
    }

    private Set<String> loadMarkedNames() {
        List<String> names = jdbc.queryForList(
                "select distinct name_norm from receipt_item where is_marked = true and name_norm is not null",
                String.class);
        return new HashSet<>(names);
    }

    private Set<String> loadMarkedNamesForInn(String inn) {
        List<String> names = jdbc.queryForList(
                """
                select distinct i.name_norm
                  from receipt_item i
                  join receipt r on r.id = i.receipt_id
                 where i.is_marked = true and i.name_norm is not null and r.user_inn = ?
                """,
                String.class, inn);
        return new HashSet<>(names);
    }

    private static Object ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Comparator<Row> comparator(String sort) {
        Comparator<Row> cmp = switch (sort) {
            case "receipts" -> Comparator.comparingLong((Row r) -> r.receipts);
            case "sum" -> Comparator.comparingLong((Row r) -> r.sumKopecks);
            case "quantity" -> Comparator.comparing((Row r) -> nz(r.quantity));
            case "liters" -> Comparator.comparing((Row r) -> nz(r.liters));
            default -> Comparator.comparingLong((Row r) -> r.items);
        };
        return cmp.reversed();
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static final class Agg {
        final String norm;
        final String name;
        final long items;
        final long receipts;
        final long sumKopecks;
        final BigDecimal quantity;

        Agg(String norm, String name, long items, long receipts, long sumKopecks, BigDecimal quantity) {
            this.norm = norm;
            this.name = name;
            this.items = items;
            this.receipts = receipts;
            this.sumKopecks = sumKopecks;
            this.quantity = quantity;
        }
    }

    private static final class Row {
        final String norm;
        final boolean byName;
        final boolean byHistory;
        final Reason reason;
        String name;
        long nameItems;
        long items;
        long receipts;
        long sumKopecks;
        BigDecimal quantity = BigDecimal.ZERO;
        BigDecimal liters;

        Row(String norm, boolean byName, boolean byHistory, Reason reason) {
            this.norm = norm;
            this.byName = byName;
            this.byHistory = byHistory;
            this.reason = reason;
        }

        void add(Agg a) {
            items += a.items;
            receipts += a.receipts;
            sumKopecks += a.sumKopecks;
            if (a.quantity != null) {
                quantity = quantity.add(a.quantity);
            }
            if (name == null || a.items > nameItems) {
                name = a.name;
                nameItems = a.items;
            }
            BigDecimal parsed = litersFrom(a.name, a.quantity);
            if (parsed != null) {
                liters = liters == null ? parsed : liters.add(parsed);
            }
        }

        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", name);
            m.put("nameNorm", norm);
            m.put("reason", reason.code());
            m.put("reasonTitle", reason.titleRu());
            m.put("byName", byName);
            m.put("byHistory", byHistory);
            m.put("items", items);
            m.put("receipts", receipts);
            m.put("sumKopecks", sumKopecks);
            m.put("sumRubles", BigDecimal.valueOf(sumKopecks).movePointLeft(2).setScale(2, RoundingMode.HALF_UP));
            m.put("quantity", quantity);
            m.put("liters", liters);
            return m;
        }
    }

    private static final java.util.regex.Pattern LITERS = java.util.regex.Pattern.compile(
            "(?<![0-9])([0-9]+[.,][0-9]+|[0-9]+)\\s*л\\b",
            java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);

    /** Объём из названия («0,5л»), умноженный на количество штук, если он есть. */
    static BigDecimal litersFrom(String name, BigDecimal quantity) {
        if (name == null) {
            return null;
        }
        var matcher = LITERS.matcher(NameNorm.normalize(name));
        if (!matcher.find()) {
            return null;
        }
        BigDecimal one = new BigDecimal(matcher.group(1).replace(',', '.'));
        if (quantity != null && quantity.signum() > 0) {
            return one.multiply(quantity);
        }
        return one;
    }
}
