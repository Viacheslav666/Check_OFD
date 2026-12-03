package ru.ofd.marking.supervisors;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Сопоставление точки монитора ЕСМ с ТТ центра: сначала ЗН ККТ, затем номер ФН, затем адрес.
 * Чистая функция, без базы — так её проще проверять.
 */
public final class EsmPointMatcher {

    /** Порог похожести адреса (доля слов короткого адреса, найденных в длинном). */
    public static final double ADDRESS_THRESHOLD = 0.75;

    public record KktRef(Long tradePointId, String serialNumber, String fnNumber) {
    }

    public record PointRef(Long tradePointId, String address, String place, String displayName) {
    }

    public enum Method { SERIAL, FN, ADDRESS, MANUAL, NONE, AMBIGUOUS }

    public record Match(Long tradePointId, Method method, String note) {
    }

    private final Map<String, Long> bySerial = new HashMap<>();
    private final Map<String, Long> byFn = new HashMap<>();
    private final List<PointRef> points;

    public EsmPointMatcher(Collection<KktRef> kkts, Collection<PointRef> points) {
        for (KktRef k : kkts) {
            String zn = AddressNorm.serial(k.serialNumber());
            if (!zn.isEmpty()) {
                bySerial.put(zn, k.tradePointId());
            }
            String fn = AddressNorm.serial(k.fnNumber());
            if (!fn.isEmpty()) {
                byFn.put(fn, k.tradePointId());
            }
        }
        this.points = List.copyOf(points);
    }

    public Match match(EsmPointRow row) {
        String zn = AddressNorm.serial(row.serialNumber());
        if (!zn.isEmpty() && bySerial.containsKey(zn)) {
            return new Match(bySerial.get(zn), Method.SERIAL, "ЗН " + row.serialNumber().trim());
        }
        String fn = AddressNorm.serial(row.fnNumber());
        if (!fn.isEmpty() && byFn.containsKey(fn)) {
            return new Match(byFn.get(fn), Method.FN, "ФН " + row.fnNumber().trim());
        }
        return byAddress(row.address());
    }

    public Match byAddress(String address) {
        if (address == null || address.isBlank()) {
            return new Match(null, Method.NONE, "нет ЗН в ОФД и нет адреса");
        }
        record Scored(PointRef p, double score) {
        }
        List<Scored> scored = new ArrayList<>();
        for (PointRef p : points) {
            double s = Math.max(AddressNorm.similarity(address, p.address()),
                    AddressNorm.similarity(address, (p.address() == null ? "" : p.address()) + " " + nz(p.place())));
            if (s >= ADDRESS_THRESHOLD) {
                scored.add(new Scored(p, s));
            }
        }
        if (scored.isEmpty()) {
            return new Match(null, Method.NONE, "ЗН не найден в ОФД, адрес не похож ни на одну ТТ");
        }
        scored.sort(Comparator.comparingDouble(Scored::score).reversed());
        double best = scored.get(0).score();
        List<Scored> top = scored.stream().filter(s -> Math.abs(s.score() - best) < 1e-9).toList();
        if (top.size() > 1) {
            return new Match(null, Method.AMBIGUOUS, "адрес похож на " + top.size() + " ТТ: "
                    + String.join("; ", top.stream().limit(3).map(s -> s.p().displayName()).toList()));
        }
        return new Match(top.get(0).p().tradePointId(), Method.ADDRESS,
                String.format(java.util.Locale.ROOT, "адрес, совпадение %.0f%%", best * 100));
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
