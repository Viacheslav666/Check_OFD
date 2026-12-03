package ru.ofd.marking.catalog;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Нормализация русских адресов и хостов: регистр, ё/е, знаки препинания, «ж.д». */
public final class TextNorm {

    private static final Pattern NUMBER = Pattern.compile("(?<!\\d)\\d+(?!\\d)");
    private static final Pattern ZHD = Pattern.compile("(?<=\\s|^)ж д(?=\\s|$)");

    private TextNorm() {
    }

    public static String norm(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        String lower = value.toLowerCase(Locale.forLanguageTag("ru")).replace('ё', 'е');
        StringBuilder sb = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            sb.append(Character.isLetterOrDigit(c) ? c : ' ');
        }
        String collapsed = sb.toString().replaceAll("\\s+", " ").trim();
        return ZHD.matcher(collapsed).replaceAll("жд");
    }

    public static boolean containsPhrase(String haystack, String phrase) {
        return indexOfPhrase(haystack, phrase, 0) >= 0;
    }

    public static int indexOfPhrase(String haystack, String phrase, int from) {
        if (phrase == null || phrase.isBlank() || haystack == null) {
            return -1;
        }
        int start = Math.max(0, from);
        while (start <= haystack.length() - phrase.length()) {
            int i = haystack.indexOf(phrase, start);
            if (i < 0) {
                return -1;
            }
            boolean before = i == 0 || !isTokenChar(haystack.charAt(i - 1));
            int end = i + phrase.length();
            boolean after = end >= haystack.length() || !isTokenChar(haystack.charAt(end));
            if (before && after) {
                return i;
            }
            start = i + 1;
        }
        return -1;
    }

    public static List<Integer> numbers(String haystack) {
        List<Integer> out = new ArrayList<>();
        if (haystack == null || haystack.isEmpty()) {
            return out;
        }
        Matcher m = NUMBER.matcher(haystack);
        while (m.find()) {
            try {
                out.add(Integer.parseInt(m.group()));
            } catch (NumberFormatException ignored) {
                // номер длиннее int — для адреса не используется
            }
        }
        return out;
    }

    public static String capitalize(String word) {
        if (word == null || word.isBlank()) {
            return "";
        }
        String lower = word.toLowerCase(Locale.forLanguageTag("ru"));
        return Character.toTitleCase(lower.charAt(0)) + lower.substring(1);
    }

    /** Транслит фамилии и кода точки в латиницу DNS: Галяткин → galyatkin. */
    public static String translit(String word) {
        if (word == null || word.isBlank()) {
            return "";
        }
        String lower = word.toLowerCase(Locale.forLanguageTag("ru")).replace('ё', 'е');
        StringBuilder sb = new StringBuilder(lower.length() * 2);
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            sb.append(switch (c) {
                case 'а' -> "a";
                case 'б' -> "b";
                case 'в' -> "v";
                case 'г' -> "g";
                case 'д' -> "d";
                case 'е' -> "e";
                case 'ж' -> "zh";
                case 'з' -> "z";
                case 'и' -> "i";
                case 'й' -> "y";
                case 'к' -> "k";
                case 'л' -> "l";
                case 'м' -> "m";
                case 'н' -> "n";
                case 'о' -> "o";
                case 'п' -> "p";
                case 'р' -> "r";
                case 'с' -> "s";
                case 'т' -> "t";
                case 'у' -> "u";
                case 'ф' -> "f";
                case 'х' -> "h";
                case 'ц' -> "ts";
                case 'ч' -> "ch";
                case 'ш' -> "sh";
                case 'щ' -> "sch";
                case 'ъ', 'ь' -> "";
                case 'ы' -> "y";
                case 'э' -> "e";
                case 'ю' -> "yu";
                case 'я' -> "ya";
                default -> Character.isLetterOrDigit(c) ? String.valueOf(c) : "";
            });
        }
        return sb.toString();
    }

    public static boolean isTokenChar(char c) {
        return Character.isLetterOrDigit(c);
    }
}
