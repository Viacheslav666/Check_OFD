package ru.ofd.marking.catalog;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Сопоставление адреса ККТ из ОФД (и имени кассы) с точкой справочника.
 * Совпадение по хосту NetBird важнее адреса. Иначе нужны населённый пункт
 * и улица, дом или номер точки, и отрыв от следующей кандидатуры.
 */
public final class StorePointMatcher {

    private static final int MIN_SCORE = 70;
    private static final int MIN_MARGIN = 15;

    private static final Set<String> SKIP_NEAR = Set.of(
            "ул", "улица", "г", "город", "магазин", "касса", "д", "дом",
            "п", "с", "село", "пгт", "пос", "поселок", "мкр", "обл", "р", "рн"
    );

    public Optional<ParsedStore> match(List<ParsedStore> catalog, String address, String place,
                                       String kktName, String path) {
        if (catalog == null || catalog.isEmpty()) {
            return Optional.empty();
        }
        String hay = TextNorm.norm(join(address, place, kktName, path));
        if (hay.isBlank()) {
            return Optional.empty();
        }
        ParsedStore byHost = null;
        int hostLen = -1;
        for (ParsedStore store : catalog) {
            if (TextNorm.indexOfPhrase(hay, store.getHostPhrase(), 0) >= 0
                    && store.getHostPhrase().length() > hostLen) {
                byHost = store;
                hostLen = store.getHostPhrase().length();
            }
        }
        if (byHost != null) {
            return Optional.of(byHost);
        }

        List<String> allPhrases = new ArrayList<>();
        for (ParsedStore store : catalog) {
            allPhrases.addAll(store.getSettlementPhrases());
        }
        ParsedStore best = null;
        ParsedStore second = null;
        int bestScore = 0;
        int secondScore = 0;
        for (ParsedStore store : catalog) {
            int score = score(store, hay, allPhrases);
            if (score > bestScore) {
                second = best;
                secondScore = bestScore;
                best = store;
                bestScore = score;
            } else if (score > secondScore) {
                second = store;
                secondScore = score;
            }
        }
        if (best != null && bestScore >= MIN_SCORE && bestScore - secondScore >= MIN_MARGIN) {
            return Optional.of(best);
        }
        return Optional.empty();
    }

    private static int score(ParsedStore store, String hay, List<String> allPhrases) {
        if (!settlementHit(hay, store.getSettlementPhrases(), allPhrases)) {
            return 0;
        }
        int score = 50;
        if (TextNorm.containsPhrase(hay, TextNorm.norm(store.getLabel()))) {
            score += 100;
        }
        int tokenHits = 0;
        for (String token : store.getStreetTokens()) {
            if (TextNorm.containsPhrase(hay, token)) {
                tokenHits++;
            }
        }
        if (tokenHits > 0) {
            score += 25;
        }
        if (tokenHits > 1) {
            score += 10;
        }
        Set<Integer> hayNumbers = new HashSet<>(TextNorm.numbers(hay));
        boolean house = false;
        for (Integer number : store.getHouseNumbers()) {
            if (hayNumbers.contains(number)) {
                house = true;
                break;
            }
        }
        if (house) {
            score += 30;
        }
        if (storeNumberNear(hay, store)) {
            score += 25;
        }
        return score;
    }

    private static boolean settlementHit(String hay, List<String> phrases, List<String> allPhrases) {
        for (String phrase : phrases) {
            if (hasUndominatedOccurrence(hay, phrase, allPhrases)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasUndominatedOccurrence(String hay, String phrase, List<String> allPhrases) {
        int from = 0;
        while (from < hay.length()) {
            int at = TextNorm.indexOfPhrase(hay, phrase, from);
            if (at < 0) {
                return false;
            }
            String tail = hay.substring(at + phrase.length()).trim();
            if (tail.startsWith("район")) {
                from = at + phrase.length();
                continue;
            }
            if (!dominatedAt(hay, phrase, at, allPhrases)) {
                return true;
            }
            from = at + phrase.length();
        }
        return false;
    }

    private static boolean dominatedAt(String hay, String phrase, int at, List<String> allPhrases) {
        for (String other : allPhrases) {
            if (other.length() <= phrase.length() || !other.startsWith(phrase)) {
                continue;
            }
            if (TextNorm.isTokenChar(other.charAt(phrase.length()))) {
                continue;
            }
            int end = at + other.length();
            if (hay.startsWith(other, at) && (end >= hay.length() || !TextNorm.isTokenChar(hay.charAt(end)))) {
                return true;
            }
        }
        return false;
    }

    private static boolean storeNumberNear(String hay, ParsedStore store) {
        if (store.getStoreNo() == null) {
            return false;
        }
        String needle = Integer.toString(store.getStoreNo());
        for (String phrase : store.getSettlementPhrases()) {
            int from = 0;
            while (from < hay.length()) {
                int at = TextNorm.indexOfPhrase(hay, phrase, from);
                if (at < 0) {
                    break;
                }
                String tail = hay.substring(at + phrase.length()).trim();
                if (!tail.startsWith("район")) {
                    int looked = 0;
                    for (String token : tail.split(" ")) {
                        if (token.isBlank() || SKIP_NEAR.contains(token)) {
                            continue;
                        }
                        if (token.equals(needle)) {
                            return true;
                        }
                        looked++;
                        if (looked >= 2) {
                            break;
                        }
                    }
                }
                from = at + phrase.length();
            }
        }
        return false;
    }

    private static String join(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (part != null && !part.isBlank()) {
                if (!sb.isEmpty()) {
                    sb.append(' ');
                }
                sb.append(part);
            }
        }
        return sb.toString();
    }
}
