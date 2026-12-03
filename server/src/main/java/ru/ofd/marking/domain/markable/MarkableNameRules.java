package ru.ofd.marking.domain.markable;

import java.util.regex.Pattern;
import ru.ofd.marking.domain.tara.NameNorm;

/**
 * Правила «позиция должна быть маркированной» по наименованию.
 * Словарь собран по реальным названиям стенда (пиво без слова «пиво», мин.вода,
 * лимонады, соки) и исключениям (тара/ПЭТ/пакет, снеки, сыр «пивчики», пивные кружки).
 * «Безалкогольное пиво» и «Балтика 0» не исключаются — они тоже маркируются.
 * История продаж с маркой применяется отдельно, см. {@link #excluded(String)}.
 */
public final class MarkableNameRules {

    public enum Reason {
        NAME, HISTORY, BOTH;

        public String code() {
            return switch (this) {
                case NAME -> "name";
                case HISTORY -> "history";
                case BOTH -> "both";
            };
        }

        public String titleRu() {
            return switch (this) {
                case NAME -> "по названию";
                case HISTORY -> "была с маркой";
                case BOTH -> "оба";
            };
        }

        public static Reason of(boolean byName, boolean byHistory) {
            if (byName && byHistory) {
                return BOTH;
            }
            if (byName) {
                return NAME;
            }
            return HISTORY;
        }

        public static Reason parse(String raw) {
            if (raw == null || raw.isBlank() || "any".equalsIgnoreCase(raw) || "all".equalsIgnoreCase(raw)) {
                return null;
            }
            String s = raw.trim().toLowerCase();
            return switch (s) {
                case "name", "по названию" -> NAME;
                case "history", "была с маркой", "hist" -> HISTORY;
                case "both", "оба" -> BOTH;
                default -> null;
            };
        }
    }

    /**
     * Тара, пакеты и закуски — не маркируемая продукция, даже если в истории
     * один раз ошибочно проставили код маркировки (на стенде так было у «чипсы»/«гренки»).
     */
    private static final Pattern EXCLUDE = Pattern.compile(
            "(?:"
                    // упаковка / тара как отдельная позиция
                    + "^(?:пэт|пет)\\b"
                    + "|^(?:тара)\\b"
                    + "|^(?:пакет)\\b"
                    + "|^(?:бутл)\\b"
                    + "|\\bтара\\s+для\\b"
                    + "|\\bтара\\s+пэт\\b"
                    // закуски и снеки
                    + "|\\bчипс"
                    + "|\\bгренк"
                    + "|\\bкириешк"
                    + "|\\bсемечк"
                    + "|\\bснек"
                    + "|\\bзакуск"
                    + "|\\bк\\s+пиву\\b"
                    // сыр «пивчики» и прочие сырные снеки (иначе ловит «пив»)
                    + "|\\bсыр\\b"
                    + "|\\bпивчик"
                    + "|\\bпивч\\b"
                    // посуда
                    + "|\\bкружк"
                    + "|\\bпив\\s*круж"
                    + "|\\bкруж\\s*пив"
                    + "|\\bпосуда\\b"
                    + ")",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS);

    /**
     * Напитки, которые по названию должны быть маркированы: пиво и пивные напитки
     * (включая б/а), сидр/пуаре/медовуха, вода, газировка и сладкие напитки, соки/морсы.
     * Границы для коротких слов («кола» не внутри «шоколад», «эль» не внутри других слов).
     */
    private static final Pattern INCLUDE = Pattern.compile(
            "(?:"
                    // пиво и пивные напитки; б/а и «0» не исключаем
                    + "\\bпиво\\b|\\bпив\\b|пив\\.\\s*нап|нап\\.\\s*пив|пивн(?:ой|\\.|\\s+нап)"
                    + "|\\bbeer\\b|\\blager\\b|\\bporter\\b|\\bdraft\\b|\\bстаут\\b|\\bэль\\b"
                    + "|слабоалкогол|слабоалк"
                    // сидр, пуаре, медовуха
                    + "|\\bсидр\\b|\\bпуаре\\b|\\bпуар\\b|медовух"
                    // вода (в т.ч. «мин.вода сенежск», «вода \"сенежская\"»)
                    + "|\\bвода\\b|мин\\.?\\s*вода|\\bминерал|\\baqua\\b|\\bborjomi\\b|\\bборжоми\\b"
                    + "|\\bнарзан\\b|ессентук|сенежск"
                    // газировка / сладкие / энергетики
                    + "|газир|газ\\.?\\s*нап|\\bлимонад\\b|\\bпепси\\b|\\bsprite\\b|\\bспрайт\\b"
                    + "|\\bfanta\\b|\\bфанта\\b|\\bшвепс\\b|\\bschweppes\\b"
                    + "|\\bдюшес\\b|\\bбуратино\\b|\\bбарбарис\\b|\\bситро\\b|\\bтархун\\b"
                    + "|крем[\\s-]сода|\\bсаяны\\b|лаймон|\\bэнергет|\\benergy\\b|энергия\\s+первых"
                    // «кола» как слово, не подстрока «шоколад»
                    + "|\\bкола\\b|кока[\\s-]кола"
                    // соки, нектары, морсы
                    + "|\\bсок\\b|\\bнектар\\b|\\bнектр\\b|\\bморс\\b|\\bсмузи\\b|\\bsmoothie\\b"
                    // бренды пива со стенда, часто без слова «пиво»
                    + "|жигулевск|\\bжигули\\b|\\bжигул\\b|\\bжигулев\\b"
                    + "|\\bвенское\\b|\\bвитязь\\b|\\bшихан\\b|\\bбалтика\\b|\\bбалт\\b"
                    + "|\\bбочонок\\b|\\bчешское\\b|\\bчешск\\b|\\bнемецкое\\b"
                    + "|\\bмельник\\b|\\bмельница\\b|\\bмельн\\b|вакано|фон\\s*вакано"
                    + "|\\bсамарское\\b|\\bмюнхен\\b|\\bпасека\\b|мягк(?:ий)?\\s*солод"
                    + "|австр\\.?\\s*рец|австрийск|куйбышевск|\\bвольница\\b"
                    + "|крушовиц|\\bхайнекен\\b|\\bheineken\\b|жатецк|крепк(?:ий)?\\s*хмель"
                    + "|жигули\\s+барн"
                    + ")",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS);

    private MarkableNameRules() {
    }

    public static String normalize(String name) {
        return NameNorm.normalize(name);
    }

    public static boolean excluded(String name) {
        String norm = normalize(name);
        if (norm.isEmpty()) {
            return true;
        }
        return EXCLUDE.matcher(norm).find();
    }

    public static boolean byName(String name) {
        if (excluded(name)) {
            return false;
        }
        String norm = normalize(name);
        return INCLUDE.matcher(norm).find();
    }

    public static Reason reason(boolean nameHit, boolean historyHit) {
        if (!nameHit && !historyHit) {
            return null;
        }
        return Reason.of(nameHit, historyHit);
    }
}
