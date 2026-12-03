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
     * Имена разлива из {@code analyze_tara.py} (эталон 2127 / 185 / 207).
     * Точное имя, шаблон «сорт N» и три имени, которые всегда идут в литрах.
     * «пиво жигулевское»: 1 шт. — фасовка, дробное или от 2 — разлив.
     * «пиво старый мельн» в эталоне всегда разлив (шаблон проверяется раньше двойного имени).
     */
    public static final String TAP_REGEX =
            "^(самарское|стаут|фв светлое|вакано1881|венское|квас|мюнхен|бархат|пятнич) [0-9]+$";

    public static List<DraftRule> draftRules() {
        return List.of(
                new DraftRule("DRAFT_IF_QTY_NOT_ONE", "пиво жигулевское", 10, true),
                exact("бочонок", 20),
                exact("пиво старый мельн", 21),
                exact("пасека", 22),
                exact("шихан", 23),
                exact("витязь", 24),
                exact("немецкое", 25),
                exact("чешское", 26),
                exact("чешское б", 27),
                exact("мягк солод", 28),
                exact("мельн на реке", 29),
                exact("пражское", 30),
                exact("жигулевское", 31),
                new DraftRule("DRAFT_REGEX", TAP_REGEX, 40, true),
                new DraftRule("PACKAGED_IF_QTY_ONE", "пиво ", 50, true),
                new DraftRule("PACKAGED_IF_QTY_ONE", "пив ", 51, true),
                new DraftRule("PACKAGED_IF_QTY_ONE", "пив.", 52, true),
                new DraftRule("PACKAGED_IF_QTY_ONE", "балтика", 53, true));
    }

    private static DraftRule exact(String name, int priority) {
        return new DraftRule("DRAFT_EXACT", name, priority, true);
    }

    private static VolumeRule rule(String name, String price, String liters) {
        return new VolumeRule(INN, name, new BigDecimal(price), new BigDecimal(liters), true);
    }
}
