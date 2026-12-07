package ru.ofd.marking.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.ofd.marking.agents.AgentAdminService;
import ru.ofd.marking.domain.entity.Agent;
import ru.ofd.marking.domain.entity.Kkt;
import ru.ofd.marking.domain.entity.TradePoint;
import ru.ofd.marking.domain.entity.TradePointStatus;
import ru.ofd.marking.domain.entity.TradePointStatus.Kind;
import ru.ofd.marking.domain.repo.AgentRepository;
import ru.ofd.marking.domain.repo.KktRepository;
import ru.ofd.marking.domain.repo.TradePointRepository;
import ru.ofd.marking.web.dto.AgentView;

/**
 * Точки, с которых дольше порога не было чеков в ОФД.
 * Порог считается по времени последнего чека ({@code doc_date_time});
 * время поступления в центр ({@code created_at}) и состояние агента
 * помогают отличить «молчит точка» от «молчит агент».
 */
@Service
public class SilentPointsService {

    public static final int DEFAULT_HOURS = 12;
    public static final int DEFAULT_LOOKBACK_DAYS = 30;
    static final ZoneId SAMARA = ZoneId.of("Europe/Samara");
    static final List<Kind> PAUSED = List.of(Kind.CLOSED, Kind.REPAIR);

    private final JdbcTemplate jdbc;
    private final TradePointRepository points;
    private final KktRepository kkts;
    private final AgentRepository agents;
    private final AgentAdminService agentAdmin;
    private final LegalEntityNames names;
    private final TradePointStatusService statuses;

    public SilentPointsService(JdbcTemplate jdbc, TradePointRepository points, KktRepository kkts,
                               AgentRepository agents, AgentAdminService agentAdmin, LegalEntityNames names,
                               TradePointStatusService statuses) {
        this.jdbc = jdbc;
        this.points = points;
        this.kkts = kkts;
        this.agents = agents;
        this.agentAdmin = agentAdmin;
        this.names = names;
        this.statuses = statuses;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> list(Integer hours, Integer lookbackDays, String inn) {
        int h = hours == null ? DEFAULT_HOURS : hours;
        int lookback = lookbackDays == null ? DEFAULT_LOOKBACK_DAYS : lookbackDays;
        if (h < 1 || h > 720) {
            throw new IllegalArgumentException("Порог в часах: от 1 до 720");
        }
        if (lookback < 1 || lookback > 365) {
            throw new IllegalArgumentException("Период «были чеки»: от 1 до 365 дней");
        }
        String innFilter = inn == null ? "" : inn.trim();
        if (!innFilter.isEmpty() && !innFilter.matches("\\d{10}|\\d{12}")) {
            throw new IllegalArgumentException("ИНН: 10 или 12 цифр");
        }

        Instant now = Instant.now();
        LocalDate today = LocalDate.now(SAMARA);
        Instant lookbackFrom = now.minus(Duration.ofDays(lookback));
        long thresholdMinutes = (long) h * 60L;

        Map<Long, LastReceipt> last = lastReceipts();
        Map<Long, TradePoint> byId = points.findAll().stream()
                .collect(Collectors.toMap(TradePoint::getId, tp -> tp));
        Map<Long, List<Kkt>> kktByTp = new HashMap<>();
        for (Kkt k : kkts.findAll()) {
            if (k.getTradePoint() != null && k.getTradePoint().getId() != null) {
                kktByTp.computeIfAbsent(k.getTradePoint().getId(), x -> new ArrayList<>()).add(k);
            }
        }
        Map<Long, AgentView> agentViews = new HashMap<>();
        for (Agent a : agents.findAll()) {
            agentViews.put(a.getId(), agentAdmin.viewOf(a));
        }
        Map<String, String> orgNames = names.snapshot();
        Map<Long, TradePointStatus> activePaused = statuses.activeByPoint(today);

        List<Map<String, Object>> silent = new ArrayList<>();
        List<Map<String, Object>> excluded = new ArrayList<>();
        for (Map.Entry<Long, LastReceipt> e : last.entrySet()) {
            Long tpId = e.getKey();
            LastReceipt lr = e.getValue();
            TradePoint tp = byId.get(tpId);
            if (tp == null || tp.isHidden()) {
                continue;
            }
            if (lr.docDateTime == null || lr.docDateTime.isBefore(lookbackFrom)) {
                continue;
            }
            List<Kkt> pointKkts = kktByTp.getOrDefault(tpId, List.of());
            Set<String> inns = innsOf(tp, pointKkts);
            if (!innFilter.isEmpty() && !inns.contains(innFilter)) {
                continue;
            }
            long minutes = Duration.between(lr.docDateTime, now).toMinutes();
            if (minutes <= thresholdMinutes) {
                continue;
            }
            Map<String, Object> row = row(tp, pointKkts, inns, orgNames, lr, now, agentViews,
                    activePaused.get(tpId));
            if (activePaused.containsKey(tpId)) {
                excluded.add(row);
            } else {
                silent.add(row);
            }
        }
        silent.sort(byHoursDesc());
        excluded.sort(byHoursDesc());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("hours", h);
        out.put("lookbackDays", lookback);
        out.put("inn", innFilter);
        out.put("now", now.toString());
        out.put("zone", SAMARA.getId());
        out.put("silentCount", silent.size());
        out.put("silent", silent);
        out.put("excludedCount", excluded.size());
        out.put("excluded", excluded);
        return out;
    }

    private static Comparator<Map<String, Object>> byHoursDesc() {
        return Comparator
                .<Map<String, Object>>comparingDouble(r -> ((Number) r.get("hoursSinceReceipt")).doubleValue())
                .reversed()
                .thenComparing(r -> String.valueOf(r.get("tradePoint")), String.CASE_INSENSITIVE_ORDER);
    }

    private Map<String, Object> row(TradePoint tp, List<Kkt> pointKkts, Set<String> inns,
                                    Map<String, String> orgNames, LastReceipt lr, Instant now,
                                    Map<Long, AgentView> agentViews, TradePointStatus paused) {
        String primaryInn = primaryInn(tp, pointKkts, inns);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("tradePointId", tp.getId());
        m.put("tradePoint", tp.getDisplayName());
        m.put("address", tp.getAddress());
        m.put("place", tp.getPlace());
        m.put("inn", primaryInn == null ? "" : primaryInn);
        m.put("inns", String.join(", ", inns));
        m.put("orgName", inns.isEmpty()
                ? LegalEntityNames.label(orgNames, primaryInn)
                : inns.stream().map(i -> LegalEntityNames.label(orgNames, i)).collect(Collectors.joining(", ")));
        List<Map<String, Object>> kktRows = new ArrayList<>();
        TreeSet<String> kktLabels = new TreeSet<>();
        TreeSet<Long> agentIds = new TreeSet<>();
        for (Kkt k : pointKkts) {
            Map<String, Object> kr = new LinkedHashMap<>();
            kr.put("regNumber", k.getRegNumber());
            kr.put("serialNumber", k.getSerialNumber() == null ? "" : k.getSerialNumber());
            kr.put("name", k.getName() == null ? "" : k.getName());
            kktRows.add(kr);
            String label = k.getRegNumber();
            if (k.getSerialNumber() != null && !k.getSerialNumber().isBlank()) {
                label = label + " / " + k.getSerialNumber();
            }
            kktLabels.add(label);
            if (k.getAgentId() != null) {
                agentIds.add(k.getAgentId());
            }
        }
        m.put("kkts", kktRows);
        m.put("kktList", String.join(", ", kktLabels));
        m.put("lastReceiptAt", lr.docDateTime.toString());
        m.put("lastArrivalAt", lr.createdAt == null ? null : lr.createdAt.toString());
        m.put("hoursSinceReceipt", hours(lr.docDateTime, now));
        m.put("hoursSinceArrival", lr.createdAt == null ? null : hours(lr.createdAt, now));
        List<Map<String, Object>> agentRows = new ArrayList<>();
        String worst = null;
        for (Long id : agentIds) {
            AgentView v = agentViews.get(id);
            if (v == null) {
                continue;
            }
            Map<String, Object> ar = new LinkedHashMap<>();
            ar.put("id", v.id());
            ar.put("name", v.name());
            ar.put("state", v.state());
            ar.put("online", v.online());
            ar.put("lagMinutes", v.lagMinutes());
            ar.put("lastSuccessAt", v.lastSuccessAt() == null ? null : v.lastSuccessAt().toString());
            ar.put("lastError", v.lastError());
            agentRows.add(ar);
            worst = worse(worst, v.state());
        }
        m.put("agents", agentRows);
        m.put("agentState", worst == null ? "NONE" : worst);
        m.put("agentOnline", agentRows.stream().anyMatch(a -> Boolean.TRUE.equals(a.get("online"))));
        m.put("agentSummary", agentSummary(agentRows, worst));
        if (paused != null) {
            m.put("paused", true);
            m.put("pausedStatus", paused.getStatus().name());
            m.put("pausedFrom", paused.getDateFrom().toString());
            m.put("pausedTo", paused.getDateTo() == null ? null : paused.getDateTo().toString());
            m.put("pausedComment", paused.getComment() == null ? "" : paused.getComment());
            m.put("pausedId", paused.getId());
        } else {
            m.put("paused", false);
        }
        return m;
    }

    static double hours(Instant from, Instant now) {
        if (from == null || now == null) {
            return 0;
        }
        long minutes = Math.max(0, Duration.between(from, now).toMinutes());
        return BigDecimal.valueOf(minutes).divide(BigDecimal.valueOf(60), 1, RoundingMode.HALF_UP).doubleValue();
    }

    static String worse(String a, String b) {
        return rank(b) > rank(a) ? b : a;
    }

    private static int rank(String state) {
        if (state == null) {
            return 0;
        }
        return switch (state) {
            case "ERROR" -> 5;
            case "OFFLINE" -> 4;
            case "DISABLED" -> 3;
            case "NEW" -> 2;
            case "ONLINE" -> 1;
            default -> 0;
        };
    }

    static String agentSummary(List<Map<String, Object>> agents, String worst) {
        if (agents == null || agents.isEmpty()) {
            return "агент не привязан";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < agents.size(); i++) {
            if (i > 0) {
                sb.append("; ");
            }
            Map<String, Object> a = agents.get(i);
            sb.append(a.get("name")).append(": ").append(stateRu(String.valueOf(a.get("state"))));
            if (a.get("lagMinutes") instanceof Number n && n.longValue() > 0) {
                sb.append(", отставание ").append(n.longValue()).append(" мин");
            }
        }
        return sb.toString();
    }

    public static String stateRu(String state) {
        if (state == null) {
            return "нет данных";
        }
        return switch (state) {
            case "ONLINE" -> "в сети";
            case "OFFLINE" -> "не в сети";
            case "ERROR" -> "ошибка";
            case "DISABLED" -> "выключен";
            case "NEW" -> "ещё не опрашивался";
            case "NONE" -> "агент не привязан";
            default -> state;
        };
    }

    static Set<String> innsOf(TradePoint tp, List<Kkt> pointKkts) {
        TreeSet<String> inns = new TreeSet<>();
        if (tp.getInn() != null && !tp.getInn().isBlank()) {
            inns.add(tp.getInn().trim());
        }
        for (Kkt k : pointKkts) {
            if (k.getInn() != null && !k.getInn().isBlank()) {
                inns.add(k.getInn().trim());
            }
        }
        return inns;
    }

    static String primaryInn(TradePoint tp, List<Kkt> pointKkts, Set<String> inns) {
        if (tp.getInn() != null && !tp.getInn().isBlank()) {
            return tp.getInn().trim();
        }
        return inns.isEmpty() ? "" : inns.iterator().next();
    }

    private Map<Long, LastReceipt> lastReceipts() {
        String sql = """
                SELECT r.trade_point_id, r.doc_date_time, r.created_at
                FROM receipt r
                INNER JOIN (
                    SELECT trade_point_id, MAX(doc_date_time) AS max_dt
                    FROM receipt
                    GROUP BY trade_point_id
                ) m ON m.trade_point_id = r.trade_point_id AND r.doc_date_time = m.max_dt
                INNER JOIN (
                    SELECT trade_point_id, doc_date_time, MAX(created_at) AS max_arr
                    FROM receipt
                    GROUP BY trade_point_id, doc_date_time
                ) a ON a.trade_point_id = r.trade_point_id
                   AND a.doc_date_time = r.doc_date_time
                   AND a.max_arr = r.created_at
                """;
        Map<Long, LastReceipt> out = new HashMap<>();
        jdbc.query(sql, rs -> {
            long id = rs.getLong(1);
            Timestamp doc = rs.getTimestamp(2);
            Timestamp arr = rs.getTimestamp(3);
            if (doc == null) {
                return;
            }
            out.put(id, new LastReceipt(doc.toInstant(), arr == null ? null : arr.toInstant()));
        });
        return out;
    }

    record LastReceipt(Instant docDateTime, Instant createdAt) { }
}
