package ru.ofd.marking.supervisors;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.ofd.marking.domain.entity.Kkt;
import ru.ofd.marking.domain.entity.TradePoint;
import ru.ofd.marking.domain.repo.KktRepository;
import ru.ofd.marking.domain.repo.TradePointRepository;
import ru.ofd.marking.security.SecretRedactor;
import ru.ofd.marking.security.SecretStore;
import ru.ofd.marking.service.SettingsService;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Импорт списка точек монитора ЕСМ в центр (копия, только чтение монитора) и сопоставление с ТТ центра.
 * Порядок сопоставления: ЗН ККТ → номер ФН → адрес. Связи, поставленные вручную, импорт не трогает.
 * Если у точки в мониторе указан супервайзер с Matrix ID (раздел «Интернет»), он заводится в центре и
 * назначается точке, только если точке ещё не назначили супервайзера вручную.
 */
@Service
public class EsmImportService {

    private static final Logger log = LoggerFactory.getLogger(EsmImportService.class);

    public static final String ENABLED = "esm_import_enabled";
    public static final String URL = "esm_url";
    public static final String LOGIN = "esm_login";
    public static final String INTERVAL = "esm_import_interval_minutes";
    public static final String APPLY_SUPERVISORS = "esm_apply_supervisors";
    public static final String LAST_AT = "esm_import_last_at";
    public static final String LAST_RESULT = "esm_import_last_result";
    public static final String LAST_ERROR = "esm_import_last_error";
    public static final String PASSWORD_SECRET = "esm_monitor_password";

    private final SupervisorDao dao;
    private final SupervisorService supervisors;
    private final KktRepository kkts;
    private final TradePointRepository tradePoints;
    private final SettingsService settings;
    private final SecretStore secrets;
    private final EsmMonitorClient monitor;
    private final ObjectMapper mapper;

    public EsmImportService(SupervisorDao dao, SupervisorService supervisors, KktRepository kkts,
                            TradePointRepository tradePoints, SettingsService settings, SecretStore secrets,
                            EsmMonitorClient monitor, ObjectMapper mapper) {
        this.dao = dao;
        this.supervisors = supervisors;
        this.kkts = kkts;
        this.tradePoints = tradePoints;
        this.settings = settings;
        this.secrets = secrets;
        this.monitor = monitor;
        this.mapper = mapper;
    }

    public record Result(int total, Map<EsmPointMatcher.Method, Integer> byMethod, int supervisorsCreated,
                         int assigned, List<Map<String, Object>> unmatched) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("total", total);
            Map<String, Integer> methods = new LinkedHashMap<>();
            byMethod.forEach((k, v) -> methods.put(k.name(), v));
            m.put("byMethod", methods);
            m.put("matched", total - unmatched.size());
            m.put("supervisorsCreated", supervisorsCreated);
            m.put("assigned", assigned);
            m.put("unmatched", unmatched);
            return m;
        }
    }

    /**
     * Импорт строк. full = true — это полный список монитора: точки, которых в нём больше нет, помечаются
     * «нет в мониторе» (не удаляются).
     */
    @Transactional
    public Result importRows(List<EsmPointRow> input, boolean full) {
        if (input == null || input.isEmpty()) {
            throw new IllegalArgumentException("Список точек пуст");
        }
        Map<String, EsmPointRow> rows = new LinkedHashMap<>();
        for (EsmPointRow r : input) {
            rows.merge(r.key(), r, EsmImportService::mergeRows);
        }
        List<EsmPointMatcher.KktRef> kktRefs = new ArrayList<>();
        for (Kkt k : kkts.findAll()) {
            kktRefs.add(new EsmPointMatcher.KktRef(k.getTradePoint().getId(), k.getSerialNumber(), k.getFnNumber()));
        }
        List<EsmPointMatcher.PointRef> pointRefs = new ArrayList<>();
        for (TradePoint tp : tradePoints.findAll()) {
            pointRefs.add(new EsmPointMatcher.PointRef(tp.getId(), tp.getAddress(), tp.getPlace(), tp.getDisplayName()));
        }
        EsmPointMatcher matcher = new EsmPointMatcher(kktRefs, pointRefs);
        Map<String, Long> manual = dao.manualLinks();
        Map<Long, Object[]> assignments = dao.assignments();
        boolean applySupervisors = settings.flag(APPLY_SUPERVISORS, true);

        Map<EsmPointMatcher.Method, Integer> byMethod = new EnumMap<>(EsmPointMatcher.Method.class);
        List<Map<String, Object>> unmatched = new ArrayList<>();
        Set<String> created = new HashSet<>();
        int assigned = 0;
        for (EsmPointRow row : rows.values()) {
            EsmPointMatcher.Match match;
            if (manual.containsKey(row.key())) {
                Long tp = manual.get(row.key());
                match = new EsmPointMatcher.Match(tp, EsmPointMatcher.Method.MANUAL,
                        tp == null ? "связь снята вручную" : "связано вручную");
            } else {
                match = matcher.match(row);
                if (match.tradePointId() == null && blank(row.address()) && !blank(row.name())) {
                    EsmPointMatcher.Match byName = matcher.byAddress(row.name());
                    if (byName.tradePointId() != null) {
                        match = new EsmPointMatcher.Match(byName.tradePointId(), EsmPointMatcher.Method.ADDRESS,
                                "название как адрес, " + byName.note());
                    }
                }
            }
            byMethod.merge(match.method(), 1, Integer::sum);
            long id = dao.upsertEsmPoint(row, match.tradePointId(), match.method().name(), match.note());
            if (match.tradePointId() == null) {
                Map<String, Object> u = new LinkedHashMap<>();
                u.put("esmPointId", id);
                u.put("account", row.accountName());
                u.put("name", row.name());
                u.put("address", row.address());
                u.put("serialNumber", row.serialNumber());
                u.put("note", match.note());
                unmatched.add(u);
                continue;
            }
            if (applySupervisors && SupervisorService.looksLikeMatrixId(row.supervisorMatrixId())) {
                String mx = SupervisorService.cleanMatrixId(row.supervisorMatrixId());
                boolean existed = dao.byMatrixId(mx).isPresent();
                Supervisor s = supervisors.ensure(row.supervisorName(), mx);
                if (!existed) {
                    created.add(mx);
                }
                Object[] current = assignments.get(match.tradePointId());
                boolean manualAssigned = current != null && SupervisorService.SOURCE_MANUAL.equals(current[1]);
                if (!manualAssigned && (current == null || !s.id().equals(current[0]))) {
                    dao.assign(match.tradePointId(), s.id(), SupervisorService.SOURCE_ESM);
                    assignments.put(match.tradePointId(), new Object[] {s.id(), SupervisorService.SOURCE_ESM});
                    assigned++;
                }
            }
        }
        if (full) {
            dao.markAbsentExcept(rows.keySet());
        }
        Result result = new Result(rows.size(), byMethod, created.size(), assigned, unmatched);
        saveStatus(result, null);
        log.info("Монитор ЕСМ: импорт точек {}, сопоставлено {}, без пары {}, назначено супервайзеров {}",
                rows.size(), rows.size() - unmatched.size(), unmatched.size(), assigned);
        return result;
    }

    /** Подтянуть список из монитора ЕСМ по HTTP (только чтение) и импортировать. */
    public Result pullFromMonitor() {
        String url = settings.get(URL, "");
        String login = settings.get(LOGIN, "");
        String password = secrets.get(PASSWORD_SECRET);
        if (blank(url) || blank(login) || blank(password)) {
            throw new IllegalArgumentException("Не заданы адрес, логин или пароль монитора ЕСМ");
        }
        try {
            EsmMonitorClient.Fetched f = monitor.fetch(url, login, password);
            List<EsmPointRow> rows = withSupervisorHints(f.desks(), f.internetXlsx());
            if (rows.isEmpty()) {
                throw new IllegalStateException("Монитор ЕСМ вернул пустой список касс");
            }
            return importRows(rows, true);
        } catch (RuntimeException e) {
            saveStatus(null, SecretRedactor.redact(String.valueOf(e.getMessage()), password));
            throw e;
        } catch (Exception e) {
            String msg = "Монитор ЕСМ недоступен: " + e.getClass().getSimpleName();
            saveStatus(null, msg);
            throw new IllegalStateException(msg);
        }
    }

    /**
     * Подсказки «супервайзер + Matrix ID» из выгрузки «Интернет» монитора: точка там записана названием/адресом,
     * поэтому сопоставляется с кассой по адресу (или названию) кассы.
     */
    public static List<EsmPointRow> withSupervisorHints(List<EsmPointRow> desks, byte[] internetXlsx) {
        if (internetXlsx == null) {
            return desks;
        }
        List<EsmPointRow> hints;
        try {
            hints = EsmFileParser.parse("internet.xlsx", internetXlsx);
        } catch (IllegalArgumentException e) {
            return desks;
        }
        return withSupervisorHints(desks, hints);
    }

    /** То же для готового списка подсказок (name — точка из раздела «Интернет», supervisorName/MatrixId). */
    public static List<EsmPointRow> withSupervisorHints(List<EsmPointRow> desks, List<EsmPointRow> hints) {
        if (hints == null || hints.isEmpty()) {
            return desks;
        }
        List<EsmPointRow> out = new ArrayList<>();
        for (EsmPointRow d : desks) {
            EsmPointRow best = null;
            double bestScore = 0;
            boolean tie = false;
            for (EsmPointRow h : hints) {
                if (blank(h.supervisorMatrixId())) {
                    continue;
                }
                double s = Math.max(AddressNorm.similarity(h.name(), d.address()), AddressNorm.similarity(h.name(), d.name()));
                if (s >= EsmPointMatcher.ADDRESS_THRESHOLD) {
                    if (Math.abs(s - bestScore) < 1e-9 && best != null
                            && !best.supervisorMatrixId().equalsIgnoreCase(h.supervisorMatrixId())) {
                        tie = true;
                    } else if (s > bestScore) {
                        best = h;
                        bestScore = s;
                        tie = false;
                    }
                }
            }
            out.add(best == null || tie ? d : d.withSupervisor(best.supervisorName(), best.supervisorMatrixId()));
        }
        return out;
    }

    public List<EsmPointRow> parseJson(byte[] body) {
        try {
            var node = mapper.readTree(body);
            var list = node.isArray() ? node : node.path("rows");
            List<EsmPointRow> out = new ArrayList<>();
            for (var n : list) {
                out.add(mapper.treeToValue(n, EsmPointRow.class));
            }
            List<EsmPointRow> hints = new ArrayList<>();
            for (var n : node.path("hints")) {
                hints.add(mapper.treeToValue(n, EsmPointRow.class));
            }
            return withSupervisorHints(out, hints);
        } catch (Exception e) {
            throw new IllegalArgumentException("JSON: ожидается массив точек или {\"rows\": [...], \"hints\": [...]}");
        }
    }

    // ---------- связь вручную и настройки ----------

    @Transactional
    public Map<String, Object> link(long esmPointId, Long tradePointId) {
        dao.esmPoint(esmPointId).orElseThrow(() -> new IllegalArgumentException("Точка монитора не найдена"));
        if (tradePointId != null && !tradePoints.existsById(tradePointId)) {
            throw new IllegalArgumentException("Торговая точка не найдена");
        }
        dao.linkEsmPoint(esmPointId, tradePointId);
        return esmView(dao.esmPoint(esmPointId).orElseThrow());
    }

    public List<Map<String, Object>> esmPoints(Boolean unmatchedOnly) {
        Map<Long, String> names = new HashMap<>();
        tradePoints.findAll().forEach(tp -> names.put(tp.getId(), tp.getDisplayName()));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : dao.esmPoints()) {
            if (Boolean.TRUE.equals(unmatchedOnly) && r.get("trade_point_id") != null) {
                continue;
            }
            Map<String, Object> v = esmView(r);
            Object tp = r.get("trade_point_id");
            v.put("tradePoint", tp == null ? "" : names.getOrDefault(((Number) tp).longValue(), ""));
            out.add(v);
        }
        return out;
    }

    static Map<String, Object> esmView(Map<String, Object> r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.get("id"));
        m.put("account", r.get("account_name"));
        m.put("name", r.get("name"));
        m.put("model", r.get("model"));
        m.put("address", r.get("address"));
        m.put("serialNumber", r.get("serial_number"));
        m.put("hostname", r.get("hostname"));
        m.put("supervisorName", r.get("supervisor_name"));
        m.put("supervisorMatrixId", r.get("supervisor_matrix_id"));
        m.put("tradePointId", r.get("trade_point_id"));
        m.put("matchMethod", r.get("match_method"));
        m.put("matchNote", r.get("match_note"));
        m.put("present", r.get("present"));
        return m;
    }

    public Map<String, Object> status() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", settings.flag(ENABLED, false));
        m.put("url", settings.get(URL, "http://192.168.31.196:8080"));
        m.put("login", settings.get(LOGIN, ""));
        m.put("passwordSet", secrets.present(PASSWORD_SECRET));
        m.put("intervalMinutes", interval());
        m.put("applySupervisors", settings.flag(APPLY_SUPERVISORS, true));
        m.put("lastAt", settings.get(LAST_AT, ""));
        m.put("lastError", settings.get(LAST_ERROR, ""));
        String last = settings.get(LAST_RESULT, "");
        try {
            m.put("lastResult", last.isBlank() ? null : mapper.readTree(last));
        } catch (Exception e) {
            m.put("lastResult", null);
        }
        return m;
    }

    public void updateSettings(Map<String, Object> body) {
        Map<String, String> out = new HashMap<>();
        if (body.get("enabled") != null) {
            out.put(ENABLED, String.valueOf(Boolean.parseBoolean(String.valueOf(body.get("enabled")))));
        }
        if (body.get("applySupervisors") != null) {
            out.put(APPLY_SUPERVISORS, String.valueOf(Boolean.parseBoolean(String.valueOf(body.get("applySupervisors")))));
        }
        if (body.get("url") != null) {
            String url = String.valueOf(body.get("url")).trim();
            if (!url.isEmpty() && !url.matches("^https?://[^\\s/]+(/.*)?$")) {
                throw new IllegalArgumentException("Адрес монитора: http://хост:порт");
            }
            out.put(URL, url);
        }
        if (body.get("login") != null) {
            out.put(LOGIN, String.valueOf(body.get("login")).trim());
        }
        if (body.get("intervalMinutes") != null) {
            int v = Integer.parseInt(String.valueOf(body.get("intervalMinutes")).trim());
            if (v < 15 || v > 10080) {
                throw new IllegalArgumentException("Интервал импорта: от 15 минут до недели");
            }
            out.put(INTERVAL, String.valueOf(v));
        }
        if (!out.isEmpty()) {
            settings.update(out);
        }
        Object pw = body.get("password");
        if (pw != null && !String.valueOf(pw).isBlank()) {
            secrets.put(PASSWORD_SECRET, String.valueOf(pw));
        } else if (Boolean.TRUE.equals(body.get("clearPassword"))) {
            secrets.clear(PASSWORD_SECRET);
        }
    }

    public int interval() {
        return Math.max(15, settings.integer(INTERVAL, 360));
    }

    private void saveStatus(Result result, String error) {
        Map<String, String> s = new HashMap<>();
        s.put(LAST_AT, Instant.now().toString());
        s.put(LAST_ERROR, error == null ? "" : error);
        if (result != null) {
            try {
                Map<String, Object> m = result.toMap();
                m.remove("unmatched");
                m.put("unmatchedCount", result.unmatched().size());
                s.put(LAST_RESULT, mapper.writeValueAsString(m));
            } catch (Exception ignored) {
                // статус — справочный
            }
        }
        settings.update(s);
    }

    private static EsmPointRow mergeRows(EsmPointRow a, EsmPointRow b) {
        return new EsmPointRow(pick(a.accountName(), b.accountName()), pick(a.name(), b.name()),
                pick(a.model(), b.model()), pick(a.address(), b.address()), pick(a.serialNumber(), b.serialNumber()),
                pick(a.fnNumber(), b.fnNumber()), pick(a.hostname(), b.hostname()),
                pick(a.supervisorName(), b.supervisorName()), pick(a.supervisorMatrixId(), b.supervisorMatrixId()));
    }

    private static String pick(String a, String b) {
        return blank(a) ? b : a;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
