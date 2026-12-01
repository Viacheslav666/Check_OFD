package ru.ofd.marking.domain.tara;

import java.math.BigDecimal;
import java.util.List;

/**
 * Стартовая карта ИП Яковлева (ИНН 631227730400), 20–25.11.2026.
 * На другие ИНН не копируется: у них в справочнике своих строк нет, пока их не введут.
 */
public final class YakovlevCatalog {

    public static final String INN = "631227730400";

    private YakovlevCatalog() {
    }

    public static List<VolumeRule> volumeRules() {
        return List.of(
                rule("пэт 0,5л", "7", "0.5"),
                rule("пэт бут", "18", "1"),
                rule("пэт бутл", "21", "1.5"),
                rule("пэт бут", "21", "2"),
                rule("пэт бут", "24", "3"));
    }

    /**
     * Базовый набор из раздела 7.4 ТЗ v2.1. Полный список точных имён из {@code analyze_tara.py}
     * в репозиторий не входил — его дополняют в справочнике правил.
     */
    public static List<DraftRule> draftRules() {
        return List.of(
                new DraftRule("DRAFT_IF_QTY_NOT_ONE", "пиво жигулевское", 10, true),
                new DraftRule("DRAFT_CONTAINS", "бочонок", 20, true),
                new DraftRule("DRAFT_CONTAINS", "пиво старый мельн", 21, true),
                new DraftRule("DRAFT_CONTAINS", "пасека", 22, true),
                new DraftRule("DRAFT_CONTAINS", "шихан", 23, true),
                new DraftRule("DRAFT_REGEX", "венское [0-9]+", 30, true),
                new DraftRule("DRAFT_REGEX", "стаут [0-9]+", 31, true),
                new DraftRule("DRAFT_CONTAINS", "жигулевское", 40, true),
                new DraftRule("PACKAGED_IF_QTY_ONE", "пиво ", 50, true),
                new DraftRule("PACKAGED_IF_QTY_ONE", "балтика", 51, true));
    }

    private static VolumeRule rule(String name, String price, String liters) {
        return new VolumeRule(INN, name, new BigDecimal(price), new BigDecimal(liters), true);
    }
}
