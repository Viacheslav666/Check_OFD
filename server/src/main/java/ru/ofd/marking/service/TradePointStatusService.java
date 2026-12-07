package ru.ofd.marking.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import ru.ofd.marking.domain.entity.Kkt;
import ru.ofd.marking.domain.entity.TradePoint;
import ru.ofd.marking.domain.entity.TradePointStatus;
import ru.ofd.marking.domain.entity.TradePointStatus.Kind;
import ru.ofd.marking.domain.repo.KktRepository;
import ru.ofd.marking.domain.repo.TradePointRepository;
import ru.ofd.marking.domain.repo.TradePointStatusRepository;

/** CRUD статусов «закрыта / на ремонте». */
@Service
public class TradePointStatusService {

    static final ZoneId SAMARA = ZoneId.of("Europe/Samara");
    static final List<Kind> PAUSED = List.of(Kind.CLOSED, Kind.REPAIR);

    private final TradePointStatusRepository repo;
    private final TradePointRepository points;
    private final KktRepository kkts;
    private final LegalEntityNames names;

    public TradePointStatusService(TradePointStatusRepository repo, TradePointRepository points,
                                   KktRepository kkts, LegalEntityNames names) {
        this.repo = repo;
        this.points = points;
        this.kkts = kkts;
        this.names = names;
    }

    public LocalDate today() {
        return LocalDate.now(SAMARA);
    }

    @Transactional(readOnly = true)
    public Map<Long, TradePointStatus> activeByPoint(LocalDate today) {
        Map<Long, TradePointStatus> out = new LinkedHashMap<>();
        for (TradePointStatus s : repo.findActive(PAUSED, today)) {
            out.putIfAbsent(s.getTradePoint().getId(), s);
        }
        return out;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(boolean includeEnded) {
        LocalDate today = today();
        Map<String, String> orgs = names.snapshot();
        Map<Long, List<Kkt>> kktByTp = new java.util.HashMap<>();
        for (Kkt k : kkts.findAll()) {
            if (k.getTradePoint() != null && k.getTradePoint().getId() != null) {
                kktByTp.computeIfAbsent(k.getTradePoint().getId(), x -> new ArrayList<>()).add(k);
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (TradePointStatus s : repo.findAllByOrderByDateFromDescIdDesc()) {
            boolean active = s.activeOn(today);
            if (!includeEnded && !active) {
                continue;
            }
            out.add(view(s, today, orgs, kktByTp.getOrDefault(s.getTradePoint().getId(), List.of())));
        }
        out.sort(Comparator
                .<Map<String, Object>, Boolean>comparing(r -> !Boolean.TRUE.equals(r.get("active")))
                .thenComparing(r -> String.valueOf(r.get("dateFrom")), Comparator.reverseOrder()));
        return out;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> get(long id) {
        return view(find(id), today(), names.snapshot(), List.of());
    }

    @Transactional
    public Map<String, Object> create(Map<String, Object> body) {
        Long tpId = longVal(body.get("tradePointId"), "tradePointId");
        TradePoint tp = points.findById(tpId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Точка не найдена"));
        Kind kind = kind(body.get("status"), true);
        LocalDate from = date(body.get("dateFrom"), "dateFrom", true);
        LocalDate to = date(body.get("dateTo"), "dateTo", false);
        validateWindow(from, to);
        boolean replace = Boolean.TRUE.equals(body.get("replace"));
        TradePointStatus existing = activeByPoint(today()).get(tpId);
        if (existing != null) {
            if (!replace) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "У точки уже есть статус «" + title(existing.getStatus()) + "». Завершите его или передайте replace=true.");
            }
            end(existing, from, by(body));
        }
        TradePointStatus s = new TradePointStatus();
        s.setTradePoint(tp);
        apply(s, kind, from, to, str(body.get("comment")), by(body));
        return view(repo.save(s), today(), names.snapshot(), List.of());
    }

    @Transactional
    public Map<String, Object> update(long id, Map<String, Object> body) {
        TradePointStatus s = find(id);
        Kind kind = body.containsKey("status") ? kind(body.get("status"), true) : s.getStatus();
        LocalDate from = body.containsKey("dateFrom") ? date(body.get("dateFrom"), "dateFrom", true) : s.getDateFrom();
        LocalDate to = body.containsKey("dateTo") ? date(body.get("dateTo"), "dateTo", false) : s.getDateTo();
        validateWindow(from, to);
        String comment = body.containsKey("comment") ? str(body.get("comment")) : s.getComment();
        apply(s, kind, from, to, comment, by(body));
        return view(repo.save(s), today(), names.snapshot(), List.of());
    }

    @Transactional
    public Map<String, Object> end(long id, Map<String, Object> body) {
        TradePointStatus s = find(id);
        LocalDate to = date(body == null ? null : body.get("dateTo"), "dateTo", false);
        if (to == null) {
            to = today();
        }
        end(s, to, by(body));
        return view(repo.save(s), today(), names.snapshot(), List.of());
    }

    @Transactional
    public void delete(long id) {
        repo.delete(find(id));
    }

    private void end(TradePointStatus s, LocalDate to, String updatedBy) {
        if (to == null) {
            to = today();
        }
        if (to.isBefore(s.getDateFrom())) {
            to = s.getDateFrom();
        }
        s.setDateTo(to);
        s.setUpdatedAt(Instant.now());
        if (updatedBy != null) {
            s.setUpdatedBy(updatedBy);
        }
    }

    private void apply(TradePointStatus s, Kind kind, LocalDate from, LocalDate to, String comment, String updatedBy) {
        s.setStatus(kind);
        s.setDateFrom(from);
        s.setDateTo(to);
        s.setComment(comment);
        s.setUpdatedAt(Instant.now());
        s.setUpdatedBy(updatedBy);
    }

    private static void validateWindow(LocalDate from, LocalDate to) {
        if (from == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Укажите дату начала");
        }
        if (to != null && to.isBefore(from)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Дата окончания не может быть раньше даты начала");
        }
    }

    private TradePointStatus find(long id) {
        return repo.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Статус не найден"));
    }

    private Map<String, Object> view(TradePointStatus s, LocalDate today, Map<String, String> orgs, List<Kkt> pointKkts) {
        TradePoint tp = s.getTradePoint();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.getId());
        m.put("tradePointId", tp.getId());
        m.put("tradePoint", tp.getDisplayName());
        m.put("address", tp.getAddress());
        m.put("inn", tp.getInn() == null ? "" : tp.getInn());
        var inns = SilentPointsService.innsOf(tp, pointKkts);
        m.put("orgName", inns.isEmpty()
                ? LegalEntityNames.label(orgs, tp.getInn())
                : inns.stream().map(i -> LegalEntityNames.label(orgs, i)).collect(Collectors.joining(", ")));
        m.put("status", s.getStatus().name());
        m.put("statusTitle", title(s.getStatus()));
        m.put("dateFrom", s.getDateFrom().toString());
        m.put("dateTo", s.getDateTo() == null ? null : s.getDateTo().toString());
        m.put("comment", s.getComment() == null ? "" : s.getComment());
        m.put("updatedAt", s.getUpdatedAt() == null ? null : s.getUpdatedAt().toString());
        m.put("updatedBy", s.getUpdatedBy() == null ? "" : s.getUpdatedBy());
        m.put("active", s.activeOn(today));
        return m;
    }

    public static String title(Kind kind) {
        if (kind == null) {
            return "";
        }
        return switch (kind) {
            case CLOSED -> "Закрыта";
            case REPAIR -> "На ремонте";
            case ACTIVE -> "Работает";
        };
    }

    private static Kind kind(Object raw, boolean required) {
        String v = raw == null ? "" : raw.toString().trim().toUpperCase();
        if (v.isEmpty()) {
            if (required) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Укажите статус: CLOSED или REPAIR");
            }
            return null;
        }
        try {
            return Kind.valueOf(v);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Статус: ACTIVE, CLOSED или REPAIR");
        }
    }

    private static LocalDate date(Object raw, String field, boolean required) {
        if (raw == null || raw.toString().isBlank()) {
            if (required) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Укажите " + field);
            }
            return null;
        }
        try {
            return LocalDate.parse(raw.toString().trim().substring(0, Math.min(10, raw.toString().trim().length())));
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + ": дата в формате ГГГГ-ММ-ДД");
        }
    }

    private static Long longVal(Object raw, String field) {
        if (raw == null || raw.toString().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Укажите " + field);
        }
        try {
            return Long.valueOf(raw.toString().trim());
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + ": целое число");
        }
    }

    private static String str(Object raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.toString().trim();
        return s.isEmpty() ? null : s;
    }

    private static String by(Map<String, Object> body) {
        if (body == null) {
            return null;
        }
        String v = str(body.get("updatedBy"));
        if (v != null && v.length() > 100) {
            return v.substring(0, 100);
        }
        return v;
    }
}
