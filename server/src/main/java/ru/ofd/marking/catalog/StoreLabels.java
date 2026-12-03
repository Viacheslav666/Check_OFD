package ru.ofd.marking.catalog;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Населённый пункт, номер точки и улица из строки справочника
 * («Нефтегорск 1 Ленина 34», «Петра дубрава Коммунаров 14»).
 */
public final class StoreLabels {

    /** Номер точки 1–12 сразу после населённого пункта. «50 лет» — часть улицы, не номер. */
    private static final Pattern STORE_NO = Pattern.compile("^(\\d{1,2})(?!\\d)(?!\\s*лет(?:\\s|$))");

    private static final Set<String> STREET_STOP = Set.of(
            "улица", "город", "область", "район", "квартал", "корпус", "строение",
            "магазин", "торговый", "павильон", "переулок", "микрорайон", "поселок",
            "проспект", "набережная", "площадь", "здание", "шоссе", "село", "литер", "литера"
    );

    private static final List<Settlement> SETTLEMENTS = new ArrayList<>();

    static {
        add("кинельский учхоз", "uchhoz");
        add("кинель черкассы", "cherk");
        add("кинель жд", "kinelzd",
                "кинель железнодорожная", "кинель железнодорожный", "кинель железнодорожное");
        add("красная глинка", "glinka");
        add("южный город", "yug");
        add("петра дубрава", "petrd");
        add("челно вершины", "chelno");
        add("стройкерамика", "stroy");
        add("красноармейское", "krasno");
        add("новокуйбышевск", "novok");
        add("хворостянка", "hvor");
        add("черниговка", "chernig");
        add("черноречье", "chern");
        add("похвистнево", "pohv");
        add("приволжье", "privoj");
        add("комсомольский", "koms");
        add("георгиевка", "georg");
        add("алексеевка", "aleks");
        add("августовка", "avg");
        add("нефтегорск", "neft");
        add("рощинский", "rosch");
        add("сергиевск", "serg");
        add("подбельск", "podb");
        add("пестравка", "pestr");
        add("кротовка", "krot");
        add("курумоч", "kurum");
        add("лопатино", "lop");
        add("тимашево", "timash");
        add("чапаевск", "chap");
        add("глушица", "glush");
        add("безенчук", "bez");
        add("отрадный", "otrad");
        add("волжский", "volzh");
        add("суходол", "suhod");
        add("богатое", "bogat");
        add("шентала", "shent");
        add("утевка", "utevka");
        add("осинки", "osinki");
        add("береза", "bereza");
        add("кинель", "kinel");
        add("самара", "sam");
        add("сургут", "surg");
        add("схи", "shi");
        add("нпс", "nps");
        SETTLEMENTS.sort(Comparator.comparingInt((Settlement s) -> s.phrase.length()).reversed());
    }

    private StoreLabels() {
    }

    public static LabelParts parse(String label) {
        String normalized = TextNorm.norm(label);
        if (normalized.isEmpty()) {
            return null;
        }
        Settlement settlement = longestPrefix(normalized);
        if (settlement == null) {
            return null;
        }
        String rest = normalized.substring(settlement.phrase.length()).trim();
        Integer storeNo = null;
        Matcher no = STORE_NO.matcher(rest);
        if (no.find()) {
            int value = Integer.parseInt(no.group(1));
            if (value >= 1 && value <= 12) {
                storeNo = value;
                rest = rest.substring(no.end()).trim();
            }
        }
        List<String> phrases = new ArrayList<>();
        phrases.add(settlement.phrase);
        phrases.addAll(settlement.extraPhrases);
        return new LabelParts(
                settlement.phrase,
                settlement.code,
                storeNo,
                List.copyOf(phrases),
                streetTokens(rest),
                TextNorm.numbers(rest));
    }

    public static List<String> streetTokens(String normalizedRest) {
        List<String> tokens = new ArrayList<>();
        if (normalizedRest == null || normalizedRest.isBlank()) {
            return tokens;
        }
        for (String token : normalizedRest.split(" ")) {
            if (token.length() < 4 || STREET_STOP.contains(token)) {
                continue;
            }
            boolean letters = true;
            for (int i = 0; i < token.length(); i++) {
                if (!Character.isLetter(token.charAt(i))) {
                    letters = false;
                    break;
                }
            }
            if (letters) {
                tokens.add(token);
            }
        }
        return tokens;
    }

    private static Settlement longestPrefix(String normalized) {
        for (Settlement settlement : SETTLEMENTS) {
            if (startsWithPhrase(normalized, settlement.phrase)) {
                return settlement;
            }
        }
        return null;
    }

    private static boolean startsWithPhrase(String text, String phrase) {
        if (!text.startsWith(phrase)) {
            return false;
        }
        if (text.length() == phrase.length()) {
            return true;
        }
        return !TextNorm.isTokenChar(text.charAt(phrase.length()));
    }

    private static void add(String phrase, String code, String... extra) {
        SETTLEMENTS.add(new Settlement(phrase, code, List.of(extra)));
    }

    private record Settlement(String phrase, String code, List<String> extraPhrases) {
    }

    public record LabelParts(
            String settlementPhrase,
            String settlementCode,
            Integer storeNo,
            List<String> settlementPhrases,
            List<String> streetTokens,
            List<Integer> houseNumbers) {
    }
}
