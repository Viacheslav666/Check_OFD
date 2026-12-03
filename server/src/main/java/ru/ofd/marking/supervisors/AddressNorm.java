package ru.ofd.marking.supervisors;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Нормализация адреса для сопоставления точки монитора ЕСМ с ТТ центра.
 * Убирает индекс, страну, типы улиц и населённых пунктов, знаки препинания; «1 а» → «1а».
 */
public final class AddressNorm {

    private static final Set<String> STOP = Set.of(
            "россия", "российская", "федерация", "рф", "обл", "область", "край", "респ", "республика",
            "г", "гор", "город", "го", "ул", "улица", "д", "дом", "пер", "переулок", "пр", "пр-т", "пр-кт", "просп",
            "проспект", "р-н", "район", "м", "р", "с", "село", "п", "пос", "поселок", "пгт", "рп", "ш", "шоссе", "мкр",
            "мкрн", "микрорайон", "стр", "строение", "корп", "корпус", "к", "кв", "пом", "помещение", "офис", "оф",
            "литера", "лит", "тер", "б-р", "бульвар", "пл", "площадь", "наб", "набережная", "проезд", "пр-д", "туп",
            "тупик", "линия", "ст", "станция", "снт", "нп", "х", "хутор", "дер", "деревня", "вл", "владение", "зд",
            "здание", "соор", "сооружение", "магазин", "киоск", "павильон", "тт", "муниципальный", "сельское",
            "поселение", "городское", "округ", "мо", "и", "в", "на", "без", "адреса");

    private static final Pattern POSTCODE = Pattern.compile("\\b\\d{6}\\b");
    private static final Pattern PUNCT = Pattern.compile("[^\\p{L}\\p{N}-]+");
    private static final Pattern NUM_LETTER = Pattern.compile("(\\d+)\\s*-?\\s*([а-я])(?![а-я])");

    private AddressNorm() {
    }

    public static Set<String> tokens(String address) {
        Set<String> out = new LinkedHashSet<>();
        if (address == null || address.isBlank()) {
            return out;
        }
        String s = address.toLowerCase(Locale.ROOT).replace('ё', 'е');
        s = POSTCODE.matcher(s).replaceAll(" ");
        s = s.replaceAll("(\\p{L})\\.(\\p{L})", "$1. $2");
        s = PUNCT.matcher(s).replaceAll(" ");
        s = NUM_LETTER.matcher(s).replaceAll("$1$2");
        for (String t : s.trim().split("\\s+")) {
            String token = t.replaceAll("^-+|-+$", "");
            if (token.isEmpty() || STOP.contains(token)) {
                continue;
            }
            out.add(token);
        }
        return out;
    }

    public static boolean isNumber(String token) {
        return token.chars().anyMatch(Character::isDigit);
    }

    /**
     * Похожесть 0..1: доля слов более короткого адреса, найденных в длинном.
     * 0, если номера домов короткого адреса не все есть в длинном или номеров нет совсем.
     */
    public static double similarity(String a, String b) {
        Set<String> ta = tokens(a);
        Set<String> tb = tokens(b);
        if (ta.isEmpty() || tb.isEmpty()) {
            return 0;
        }
        Set<String> shortSet = ta.size() <= tb.size() ? ta : tb;
        Set<String> longSet = shortSet == ta ? tb : ta;
        long numbers = shortSet.stream().filter(AddressNorm::isNumber).count();
        if (numbers == 0) {
            return 0;
        }
        boolean numbersOk = shortSet.stream().filter(AddressNorm::isNumber).allMatch(longSet::contains);
        if (!numbersOk) {
            return 0;
        }
        long words = shortSet.stream().filter(t -> !isNumber(t)).count();
        if (words == 0) {
            return 0;
        }
        long hit = shortSet.stream().filter(t -> !isNumber(t)).filter(t -> longSet.contains(t) || prefixHit(t, longSet)).count();
        return (double) hit / words;
    }

    /** «Советский» и «Советская», «Ленина» и «Ленин»: общий корень длиной от 5 букв. */
    private static boolean prefixHit(String token, Set<String> other) {
        if (token.length() < 5) {
            return false;
        }
        for (String o : other) {
            if (o.length() >= 5 && !isNumber(o)) {
                int common = 0;
                int max = Math.min(o.length(), token.length());
                while (common < max && o.charAt(common) == token.charAt(common)) {
                    common++;
                }
                if (common >= 5 && common >= Math.min(o.length(), token.length()) - 2) {
                    return true;
                }
            }
        }
        return false;
    }

    /** ЗН / ФН: только цифры, без ведущих нулей. */
    public static String serial(String raw) {
        if (raw == null) {
            return "";
        }
        String digits = raw.replaceAll("\\D", "");
        String trimmed = digits.replaceFirst("^0+", "");
        return trimmed;
    }
}
