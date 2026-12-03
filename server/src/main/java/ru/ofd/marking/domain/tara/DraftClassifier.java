package ru.ofd.marking.domain.tara;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Классификация разлива. Первое подходящее правило по приоритету решает.
 * {@code PACKAGED_IF_QTY_ONE} срабатывает только при количестве ровно 1 и говорит «не разлив»;
 * иное количество это правило не закрывает.
 */
public final class DraftClassifier {

    private final List<Compiled> rules;

    public DraftClassifier(List<DraftRule> rules) {
        List<DraftRule> sorted = new ArrayList<>(rules == null ? List.of() : rules);
        sorted.sort(Comparator.comparingInt(DraftRule::priority));
        List<Compiled> compiled = new ArrayList<>();
        for (DraftRule rule : sorted) {
            if (!rule.active() || rule.pattern() == null || rule.pattern().isBlank()) {
                continue;
            }
            Pattern regex = null;
            if ("DRAFT_REGEX".equals(rule.matchKind())) {
                try {
                    regex = Pattern.compile(rule.pattern(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
                } catch (Exception ignored) {
                    continue;
                }
            }
            compiled.add(new Compiled(rule.matchKind(), NameNorm.normalize(rule.pattern()), regex));
        }
        this.rules = List.copyOf(compiled);
    }

    public boolean isDraft(String normalizedName, BigDecimal quantity) {
        if (normalizedName == null || normalizedName.isBlank() || PetNames.isPet(normalizedName)) {
            return false;
        }
        BigDecimal qty = quantity == null ? BigDecimal.ONE : quantity;
        boolean one = qty.compareTo(BigDecimal.ONE) == 0;
        for (Compiled rule : rules) {
            if (!matches(rule, normalizedName)) {
                continue;
            }
            switch (rule.kind) {
                case "DRAFT_CONTAINS", "DRAFT_EXACT", "DRAFT_REGEX" -> {
                    return true;
                }
                case "DRAFT_IF_QTY_NOT_ONE" -> {
                    return litersNotBottle(qty);
                }
                case "PACKAGED_IF_QTY_ONE" -> {
                    if (one) {
                        return false;
                    }
                }
                default -> {
                }
            }
        }
        return false;
    }

    private static boolean matches(Compiled rule, String name) {
        return switch (rule.kind) {
            case "DRAFT_EXACT" -> name.equals(rule.pattern);
            case "DRAFT_REGEX" -> rule.regex != null && rule.regex.matcher(name).matches();
            default -> name.contains(rule.pattern);
        };
    }

    /** Как в analyze_tara.py: дробное количество или от 2 — разлив, ровно 1 — бутылка. */
    private static boolean litersNotBottle(BigDecimal qty) {
        BigDecimal nearest = qty.setScale(0, RoundingMode.HALF_UP);
        boolean fractional = qty.subtract(nearest).abs().compareTo(new BigDecimal("0.000001")) > 0;
        return fractional || qty.compareTo(new BigDecimal("2")) >= 0;
    }

    private record Compiled(String kind, String pattern, Pattern regex) {
    }
}
