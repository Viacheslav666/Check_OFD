package ru.ofd.marking.supervisors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.ofd.marking.domain.entity.Kkt;
import ru.ofd.marking.domain.entity.TradePoint;
import ru.ofd.marking.domain.repo.KktRepository;
import ru.ofd.marking.domain.repo.TradePointRepository;
import ru.ofd.marking.service.LegalEntityNames;
import ru.ofd.marking.service.SettingsService;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** Супервайзеры и закрепление за ними торговых точек. Всё хранится в базе центра, монитор ЕСМ не меняется. */
@Service
public class SupervisorService {

    public static final String ROUTING_ENABLED = "supervisor_routing_enabled";
    public static final String DETAILS_TO_COMMON = "supervisor_details_to_common";
    public static final String PROBLEM_PERCENT = "supervisor_problem_percent";
    public static final String DM_PER_HOUR = "supervisor_dm_per_hour";
    public static final String FALLBACK_TO_COMMON = "supervisor_fallback_to_common";

    /** Matrix ID: @localpart:server[:port]. */
    static final Pattern MATRIX_ID = Pattern.compile("^@[a-z0-9._=\\-/+]+:[A-Za-z0-9.\\-]+(:\\d{1,5})?$");

    public static final String SOURCE_MANUAL = "MANUAL";
    public static final String SOURCE_ESM = "ESM";

    private final SupervisorDao dao;
    private final TradePointRepository tradePoints;
    private final KktRepository kkts;
    private final SettingsService settings;
    private final LegalEntityNames names;

    public SupervisorService(SupervisorDao dao, TradePointRepository tradePoints, KktRepository kkts,
                             SettingsService settings, LegalEntityNames names) {
        this.dao = dao;
        this.tradePoints = tradePoints;
        this.kkts = kkts;
        this.settings = settings;
        this.names = names;
    }

    // ---------- настройки ----------

    public boolean routingEnabled() {
        return settings.flag(ROUTING_ENABLED, true);
    }

    public boolean detailsToCommon() {
        return settings.flag(DETAILS_TO_COMMON, false);
    }

    public boolean fallbackToCommon() {
        return settings.flag(FALLBACK_TO_COMMON, true);
    }

    public double problemPercent() {
        try {
            return Double.parseDouble(settings.get(PROBLEM_PERCENT, String.valueOf(settings.worstThreshold())));
        } catch (NumberFormatException e) {
            return settings.worstThreshold();
        }
    }

    public int dmPerHour() {
        return Math.max(1, settings.integer(DM_PER_HOUR, 30));
    }

    public Map<String, Object> routingSettings() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("routingEnabled", routingEnabled());
        m.put("detailsToCommon", detailsToCommon());
        m.put("fallbackToCommon", fallbackToCommon());
        m.put("problemPercent", problemPercent());
        m.put("dmPerHour", dmPerHour());
        return m;
    }

    public void updateRoutingSettings(Map<String, Object> body) {
        Map<String, String> out = new HashMap<>();
        copyBool(body, "routingEnabled", ROUTING_ENABLED, out);
        copyBool(body, "detailsToCommon", DETAILS_TO_COMMON, out);
        copyBool(body, "fallbackToCommon", FALLBACK_TO_COMMON, out);
        if (body.get("problemPercent") != null) {
            double v = Double.parseDouble(String.valueOf(body.get("problemPercent")).replace(',', '.'));
            if (v < 0 || v > 100) {
                throw new IllegalArgumentException("Порог проблемной точки: от 0 до 100 %");
            }
            out.put(PROBLEM_PERCENT, String.valueOf(v));
        }
        if (body.get("dmPerHour") != null) {
            int v = Integer.parseInt(String.valueOf(body.get("dmPerHour")).trim());
            if (v < 1 || v > 500) {
                throw new IllegalArgumentException("Лимит личных сообщений в час: от 1 до 500");
            }
            out.put(DM_PER_HOUR, String.valueOf(v));
        }
        if (!out.isEmpty()) {
            settings.update(out);
        }
    }

    private static void copyBool(Map<String, Object> body, String key, String setting, Map<String, String> out) {
        if (body.containsKey(key) && body.get(key) != null) {
            out.put(setting, String.valueOf(Boolean.parseBoolean(String.valueOf(body.get(key)))));
        }
    }

    // ---------- супервайзеры ----------

    @Transactional(readOnly = true)
    public List<Map<String, Object>> list() {
        Map<Long, Long> counts = dao.pointCounts();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Supervisor s : dao.supervisors()) {
            Map<String, Object> m = view(s);
            m.put("tradePoints", counts.getOrDefault(s.id(), 0L));
            out.add(m);
        }
        return out;
    }

    public List<Supervisor> supervisors() {
        return dao.supervisors();
    }

    public Optional<Supervisor> find(long id) {
        return dao.supervisor(id);
    }

    @Transactional
    public Map<String, Object> create(String name, String matrixUserId, Boolean active) {
        String n = cleanName(name);
        String mx = cleanMatrixId(matrixUserId);
        if (dao.byMatrixId(mx).isPresent()) {
            throw new IllegalArgumentException("Супервайзер с Matrix ID " + mx + " уже есть");
        }
        long id = dao.insert(n, mx, active == null || active);
        return view(dao.supervisor(id).orElseThrow());
    }

    @Transactional
    public Map<String, Object> update(long id, String name, String matrixUserId, Boolean active) {
        Supervisor s = dao.supervisor(id).orElseThrow(() -> new NoSuchElementException("Супервайзер не найден"));
        String n = name == null ? s.name() : cleanName(name);
        String mx = matrixUserId == null ? s.matrixUserId() : cleanMatrixId(matrixUserId);
        dao.byMatrixId(mx).filter(o -> !o.id().equals(id)).ifPresent(o -> {
            throw new IllegalArgumentException("Matrix ID " + mx + " уже у супервайзера «" + o.name() + "»");
        });
        boolean changedUser = !mx.equalsIgnoreCase(s.matrixUserId());
        dao.update(id, n, mx, active == null ? s.active() : active, changedUser);
        return view(dao.supervisor(id).orElseThrow());
    }

    /** Точки удалённого супервайзера возвращаются в общий чат. */
    @Transactional
    public void delete(long id) {
        dao.supervisor(id).orElseThrow(() -> new NoSuchElementException("Супервайзер не найден"));
        dao.delete(id);
    }

    /** Найти по Matrix ID или завести (для подсказок из монитора ЕСМ). */
    @Transactional
    public Supervisor ensure(String name, String matrixUserId) {
        String mx = cleanMatrixId(matrixUserId);
        return dao.byMatrixId(mx).orElseGet(() -> {
            long id = dao.insert(name == null || name.isBlank() ? mx : name.trim(), mx, true);
            return dao.supervisor(id).orElseThrow();
        });
    }

    public static String cleanMatrixId(String raw) {
        String v = raw == null ? "" : raw.trim();
        int colon = v.indexOf(':');
        if (colon > 0) {
            v = v.substring(0, colon).toLowerCase(Locale.ROOT) + v.substring(colon);
        }
        if (!MATRIX_ID.matcher(v).matches()) {
            throw new IllegalArgumentException("Matrix ID должен быть вида @ivanov:chsm.dir-sam.ru");
        }
        return v;
    }

    public static boolean looksLikeMatrixId(String raw) {
        try {
            cleanMatrixId(raw);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String cleanName(String name) {
        String n = name == null ? "" : name.trim().replaceAll("\\s+", " ");
        if (n.isEmpty()) {
            throw new IllegalArgumentException("Укажите имя супервайзера");
        }
        if (n.length() > 200) {
            throw new IllegalArgumentException("Имя супервайзера длиннее 200 символов");
        }
        return n;
    }

    static Map<String, Object> view(Supervisor s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.id());
        m.put("name", s.name());
        m.put("matrixUserId", s.matrixUserId());
        m.put("active", s.active());
        m.put("dmRoomReady", s.dmRoomId() != null && !s.dmRoomId().isBlank());
        return m;
    }

    // ---------- назначения ----------

    /**
     * Назначить точки супервайзеру (supervisorId = null — снять, точки уйдут в общий чат).
     * Возвращает число изменённых точек.
     */
    @Transactional
    public int assign(Collection<Long> tradePointIds, Long supervisorId) {
        if (tradePointIds == null || tradePointIds.isEmpty()) {
            throw new IllegalArgumentException("Не выбраны торговые точки");
        }
        if (supervisorId != null) {
            dao.supervisor(supervisorId).orElseThrow(() -> new IllegalArgumentException("Супервайзер не найден"));
        }
        int changed = 0;
        for (Long tp : new TreeSet<>(tradePointIds)) {
            if (tp == null || !tradePoints.existsById(tp)) {
                throw new IllegalArgumentException("Торговая точка " + tp + " не найдена");
            }
            if (supervisorId == null) {
                dao.unassign(tp);
            } else {
                dao.assign(tp, supervisorId, SOURCE_MANUAL);
            }
            changed++;
        }
        return changed;
    }

    /** Активный супервайзер точки, если маршрутизация включена. */
    public Optional<Supervisor> activeSupervisorFor(Long tradePointId) {
        if (tradePointId == null || !routingEnabled()) {
            return Optional.empty();
        }
        return dao.supervisorIdFor(tradePointId).flatMap(dao::supervisor).filter(Supervisor::active);
    }

    /** trade_point_id → супервайзер (все, включая неактивных). */
    public Map<Long, Supervisor> supervisorsByPoint() {
        Map<Long, Supervisor> byId = new HashMap<>();
        dao.supervisors().forEach(s -> byId.put(s.id(), s));
        Map<Long, Supervisor> out = new HashMap<>();
        dao.assignments().forEach((tp, a) -> {
            Supervisor s = byId.get((Long) a[0]);
            if (s != null) {
                out.put(tp, s);
            }
        });
        return out;
    }

    /** Все ТТ центра с супервайзером, ККТ, юрлицом и связанной точкой монитора ЕСМ. */
    public List<Map<String, Object>> tradePoints(Long supervisorFilter, Boolean unassignedOnly) {
        return tradePoints(supervisorFilter, unassignedOnly, false);
    }

    /** includeHidden: добавить скрытые точки (в строках поле hidden = true). */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> tradePoints(Long supervisorFilter, Boolean unassignedOnly, boolean includeHidden) {
        Map<Long, Supervisor> sup = supervisorsByPoint();
        Map<Long, Object[]> assign = dao.assignments();
        Map<Long, Map<String, Object>> esm = dao.esmByTradePoint();
        Map<Long, List<String>> bound = dao.boundSerials();
        Map<String, String> orgs = names.snapshot();
        Map<Long, List<Kkt>> kktByTp = new HashMap<>();
        for (Kkt k : kkts.findAll()) {
            kktByTp.computeIfAbsent(k.getTradePoint().getId(), x -> new ArrayList<>()).add(k);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (TradePoint tp : tradePoints.findAll()) {
            if (tp.isHidden() && !includeHidden) {
                continue;
            }
            Supervisor s = sup.get(tp.getId());
            if (Boolean.TRUE.equals(unassignedOnly) && s != null) {
                continue;
            }
            if (supervisorFilter != null && (supervisorFilter == 0 ? s != null : s == null || !s.id().equals(supervisorFilter))) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("tradePointId", tp.getId());
            m.put("tradePoint", tp.getDisplayName());
            m.put("address", tp.getAddress());
            m.put("manual", tp.isManual());
            m.put("hidden", tp.isHidden());
            m.put("inn", tp.getInn() == null ? "" : tp.getInn());
            List<Kkt> list = kktByTp.getOrDefault(tp.getId(), List.of());
            m.put("kkts", String.join(", ", list.stream().map(Kkt::getRegNumber).sorted().toList()));
            TreeSet<String> serialSet = new TreeSet<>();
            list.stream().map(Kkt::getSerialNumber).filter(v -> v != null && !v.isBlank()).forEach(serialSet::add);
            serialSet.addAll(bound.getOrDefault(tp.getId(), List.of()));
            m.put("serials", String.join(", ", serialSet));
            TreeSet<String> inns = new TreeSet<>();
            list.stream().map(Kkt::getInn).filter(v -> v != null && !v.isBlank()).forEach(inns::add);
            if (tp.getInn() != null && !tp.getInn().isBlank()) {
                inns.add(tp.getInn());
            }
            m.put("orgName", String.join(", ", inns.stream().map(i -> LegalEntityNames.label(orgs, i)).toList()));
            m.put("supervisorId", s == null ? null : s.id());
            m.put("supervisorName", s == null ? "" : s.name());
            m.put("supervisorActive", s != null && s.active());
            m.put("assignSource", assign.containsKey(tp.getId()) ? assign.get(tp.getId())[1] : null);
            Map<String, Object> e = esm.get(tp.getId());
            m.put("esmPointId", e == null ? null : e.get("id"));
            m.put("esmName", e == null ? "" : str(e.get("name")));
            m.put("esmAccount", e == null ? "" : str(e.get("account_name")));
            m.put("esmHost", e == null ? "" : str(e.get("hostname")));
            m.put("esmMatch", e == null ? "" : str(e.get("match_method")));
            out.add(m);
        }
        out.sort((a, b) -> String.valueOf(a.get("tradePoint")).compareToIgnoreCase(String.valueOf(b.get("tradePoint"))));
        return out;
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString();
    }

    public static class NoSuchElementException extends java.util.NoSuchElementException {
        public NoSuchElementException(String s) {
            super(s);
        }
    }
}
