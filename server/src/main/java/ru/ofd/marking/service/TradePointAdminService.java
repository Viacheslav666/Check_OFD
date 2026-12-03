package ru.ofd.marking.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import ru.ofd.marking.domain.TradePointKey;
import ru.ofd.marking.domain.entity.Kkt;
import ru.ofd.marking.domain.entity.TradePoint;
import ru.ofd.marking.domain.entity.TradePointKktBinding;
import ru.ofd.marking.domain.repo.KktRepository;
import ru.ofd.marking.domain.repo.TradePointKktBindingRepository;
import ru.ofd.marking.domain.repo.TradePointRepository;
import ru.ofd.marking.supervisors.SupervisorService;

/**
 * Ручное управление торговыми точками: создание, правка, скрытие/возврат, удаление.
 * Чеки никогда не удаляются. Точки, выведенные из чеков, не удаляются, а скрываются (иначе они вернутся при синхронизации).
 */
@Service
public class TradePointAdminService {

    static final Pattern INN = Pattern.compile("^(\\d{10}|\\d{12})$");
    static final int MAX_SERIALS = 50;

    private final TradePointRepository points;
    private final KktRepository kkts;
    private final TradePointKktBindingRepository bindings;
    private final SupervisorService supervisors;
    private final JdbcTemplate jdbc;
    private final PlaceholderReceiptRebindService placeholderRebind;

    public TradePointAdminService(TradePointRepository points, KktRepository kkts, TradePointKktBindingRepository bindings,
                                  SupervisorService supervisors, JdbcTemplate jdbc,
                                  PlaceholderReceiptRebindService placeholderRebind) {
        this.points = points;
        this.kkts = kkts;
        this.bindings = bindings;
        this.supervisors = supervisors;
        this.jdbc = jdbc;
        this.placeholderRebind = placeholderRebind;
    }

    /** Поля тела: name, address, inn, serials (список или строка через запятую), supervisorId. */
    @Transactional
    public Map<String, Object> create(Map<String, Object> body) {
        String name = text(body.get("name"));
        String address = text(body.get("address"));
        if (name.isEmpty() && address.isEmpty()) {
            throw bad("Укажите название или адрес точки");
        }
        String inn = inn(body.get("inn"), true);
        List<String> serials = serials(body.get("serials"));
        TradePoint tp = new TradePoint();
        tp.setManual(true);
        tp.setKeyHash("manual-" + UUID.randomUUID());
        tp.setAddress(address);
        tp.setPlace("");
        tp.setDisplayName(name.isEmpty() ? TradePointKey.displayName(address, "") : name);
        tp.setInn(inn);
        tp.setUpdatedAt(Instant.now());
        tp = points.save(tp);
        applySerials(tp, serials);
        if (body.containsKey("supervisorId")) {
            assignSupervisor(tp.getId(), body.get("supervisorId"));
        }
        return row(tp.getId(), true);
    }

    @Transactional
    public Map<String, Object> update(long id, Map<String, Object> body) {
        TradePoint tp = find(id);
        String oldComputed = TradePointKey.displayName(tp.getAddress(), tp.getPlace());
        if (body.containsKey("address")) {
            String address = text(body.get("address"));
            boolean followed = tp.getDisplayName().equals(oldComputed);
            tp.setAddress(address);
            if (followed && !body.containsKey("name")) {
                tp.setDisplayName(TradePointKey.displayName(address, tp.getPlace()));
            }
        }
        if (body.containsKey("name")) {
            String name = text(body.get("name"));
            tp.setDisplayName(name.isEmpty() ? TradePointKey.displayName(tp.getAddress(), tp.getPlace()) : name);
        }
        if (body.containsKey("inn")) {
            tp.setInn(inn(body.get("inn"), tp.isManual()));
        }
        tp.setUpdatedAt(Instant.now());
        points.save(tp);
        if (body.containsKey("serials")) {
            applySerials(tp, serials(body.get("serials")));
        }
        if (body.containsKey("supervisorId")) {
            assignSupervisor(tp.getId(), body.get("supervisorId"));
        }
        return row(id, true);
    }

    @Transactional
    public Map<String, Object> hide(long id) {
        TradePoint tp = find(id);
        tp.setHidden(true);
        tp.setUpdatedAt(Instant.now());
        points.save(tp);
        return row(id, true);
    }

    @Transactional
    public Map<String, Object> restore(long id) {
        TradePoint tp = find(id);
        tp.setHidden(false);
        tp.setUpdatedAt(Instant.now());
        points.save(tp);
        return row(id, true);
    }

    /**
     * Ручная точка удаляется насовсем (если по ней нет чеков), автоматическая скрывается.
     * Результат: action = DELETED | HIDDEN.
     */
    @Transactional
    public Map<String, Object> delete(long id) {
        TradePoint tp = find(id);
        if (!tp.isManual()) {
            Map<String, Object> r = new java.util.LinkedHashMap<>(hide(id));
            r.put("action", "HIDDEN");
            return r;
        }
        Long receipts = jdbc.queryForObject("SELECT COUNT(*) FROM receipt WHERE trade_point_id = ?", Long.class, id);
        if (receipts != null && receipts > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "По точке есть чеки (" + receipts + "), удалить её нельзя. Скройте точку: чеки сохранятся");
        }
        for (Kkt k : kkts.findByTradePointId(id)) {
            returnToAuto(k, id);
        }
        kkts.flush();
        jdbc.update("DELETE FROM trade_point_supervisor WHERE trade_point_id = ?", id);
        bindings.deleteAll(bindings.findByTradePointId(id));
        bindings.flush();
        points.delete(tp);
        points.flush();
        return Map.of("action", "DELETED", "tradePointId", id);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> get(long id) {
        find(id);
        return row(id, true);
    }

    // ----- ККТ -----

    private void applySerials(TradePoint tp, List<String> wanted) {
        Long id = tp.getId();
        Set<String> current = new LinkedHashSet<>();
        for (Kkt k : kkts.findByTradePointId(id)) {
            if (k.getSerialNumber() != null && !k.getSerialNumber().isBlank()) {
                current.add(k.getSerialNumber().trim());
            }
        }
        bindings.findByTradePointId(id).forEach(b -> current.add(b.getSerialNumber()));

        // снять
        for (String s : current) {
            if (wanted.contains(s)) {
                continue;
            }
            boolean bound = bindings.existsById(s);
            List<Kkt> list = kkts.findBySerialNumber(s);
            boolean derivedHere = list.stream().anyMatch(k -> auto(k).equals(id));
            if (derivedHere) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "ККТ " + s
                        + " относится к этой точке по чекам. Чтобы убрать её отсюда, привяжите её к другой точке");
            }
            bindings.deleteById(s);
            list.forEach(k -> returnToAuto(k, id));
        }
        // добавить
        for (String s : wanted) {
            if (current.contains(s)) {
                continue;
            }
            bindings.findById(s).ifPresent(b -> {
                if (!b.getTradePointId().equals(id)) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "ККТ " + s
                            + " уже привязана к другой точке: " + points.findById(b.getTradePointId())
                            .map(TradePoint::getDisplayName).orElse("#" + b.getTradePointId()));
                }
            });
            List<Kkt> list = kkts.findBySerialNumber(s);
            boolean needBinding = list.isEmpty() || list.stream().anyMatch(k -> !auto(k).equals(id));
            if (needBinding && !bindings.existsById(s)) {
                bindings.save(new TradePointKktBinding(s, id));
            }
            list.forEach(k -> k.setTradePoint(tp));
            kkts.saveAll(list);
            list.forEach(this::rebindIfNeeded);
        }
        try {
            bindings.flush();
            kkts.flush();
        } catch (DataIntegrityViolationException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "ЗН ККТ уже привязан к другой точке");
        }
    }

    private static Long auto(Kkt k) {
        return k.getAutoTradePointId() != null ? k.getAutoTradePointId() : k.getTradePoint().getId();
    }

    private void returnToAuto(Kkt k, Long from) {
        Long target = auto(k);
        if (!target.equals(from)) {
            points.findById(target).ifPresent(k::setTradePoint);
            kkts.save(k);
            rebindIfNeeded(k);
        }
    }

    private void rebindIfNeeded(Kkt k) {
        if (k.getRegNumber() != null && k.getTradePoint() != null && k.getTradePoint().getId() != null
                && !PlaceholderReceiptRebindService.isPlaceholder(k.getTradePoint())) {
            placeholderRebind.rebindForKkt(k.getRegNumber(), k.getTradePoint().getId());
        }
    }
    // ----- помощники -----

    private Map<String, Object> row(long id, boolean includeHidden) {
        return supervisors.tradePoints(null, null, includeHidden).stream()
                .filter(m -> ((Number) m.get("tradePointId")).longValue() == id)
                .findFirst().orElseThrow(() -> new NoSuchElementException("Торговая точка не найдена"));
    }

    private void assignSupervisor(Long tpId, Object raw) {
        Long supervisorId = raw == null || String.valueOf(raw).isBlank() ? null : Long.valueOf(String.valueOf(raw));
        supervisors.assign(List.of(tpId), supervisorId);
    }

    private TradePoint find(long id) {
        return points.findById(id).orElseThrow(() -> new NoSuchElementException("Торговая точка не найдена"));
    }

    private static String text(Object o) {
        return o == null ? "" : String.valueOf(o).trim().replaceAll("\\s+", " ");
    }

    private static String inn(Object o, boolean required) {
        String v = text(o);
        if (v.isEmpty()) {
            if (required) {
                throw bad("Укажите ИНН юрлица (10 или 12 цифр)");
            }
            return null;
        }
        if (!INN.matcher(v).matches()) {
            throw bad("ИНН должен состоять из 10 или 12 цифр");
        }
        return v;
    }

    /** Список ЗН ККТ: массив или строка через запятую/пробел/перенос строки; дубли внутри запроса запрещены. */
    static List<String> serials(Object raw) {
        List<String> parts = new ArrayList<>();
        if (raw instanceof List<?> l) {
            l.forEach(o -> parts.add(text(o)));
        } else if (raw != null) {
            for (String p : String.valueOf(raw).split("[,;\\s]+")) {
                parts.add(p.trim());
            }
        }
        List<String> out = new ArrayList<>();
        for (String p : parts) {
            if (p.isEmpty()) {
                continue;
            }
            if (p.length() > 64) {
                throw bad("ЗН ККТ длиннее 64 символов: " + p.substring(0, 20) + "…");
            }
            if (out.contains(p)) {
                throw bad("ЗН ККТ указан дважды: " + p);
            }
            out.add(p);
        }
        if (out.size() > MAX_SERIALS) {
            throw bad("Слишком много ККТ у одной точки (максимум " + MAX_SERIALS + ")");
        }
        return out;
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }
}