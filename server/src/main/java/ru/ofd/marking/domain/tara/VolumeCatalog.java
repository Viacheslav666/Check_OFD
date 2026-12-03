package ru.ofd.marking.domain.tara;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/** Справочник «ИНН + имя + цена → литры». Сначала правило юрлица, затем общее (ИНН пустой). */
public final class VolumeCatalog {

    private final List<VolumeRule> rules;

    public VolumeCatalog(List<VolumeRule> rules) {
        this.rules = rules == null ? List.of() : List.copyOf(rules);
    }

    public BigDecimal litersPerBottle(String inn, String nameNorm, Long priceRaw) {
        if (nameNorm == null || priceRaw == null) {
            return null;
        }
        BigDecimal specific = null;
        BigDecimal generic = null;
        for (VolumeRule rule : rules) {
            if (!rule.active() || !nameNorm.equals(rule.nameNorm())) {
                continue;
            }
            if (!priceEquals(rule.priceRubles(), priceRaw)) {
                continue;
            }
            boolean forInn = rule.inn() != null && !rule.inn().isBlank();
            if (forInn && rule.inn().equals(inn)) {
                specific = rule.liters();
            } else if (!forInn && generic == null) {
                generic = rule.liters();
            }
        }
        return specific != null ? specific : generic;
    }

    /** Цена правила в рублях совпадает с ценой позиции в рублях или в копейках (×100). */
    static boolean priceEquals(BigDecimal ruleRubles, long priceRaw) {
        if (ruleRubles == null) {
            return false;
        }
        BigDecimal rule = ruleRubles.setScale(2, RoundingMode.HALF_UP);
        BigDecimal asRubles = BigDecimal.valueOf(priceRaw).setScale(2, RoundingMode.HALF_UP);
        BigDecimal asKopecks = BigDecimal.valueOf(priceRaw).movePointLeft(2).setScale(2, RoundingMode.HALF_UP);
        return rule.compareTo(asRubles) == 0 || rule.compareTo(asKopecks) == 0;
    }

    public List<VolumeRule> rules() {
        return new ArrayList<>(rules);
    }
}
