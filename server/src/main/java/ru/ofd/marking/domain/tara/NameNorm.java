package ru.ofd.marking.domain.tara;

import java.util.Locale;

public final class NameNorm {
    private NameNorm() {
    }

    public static String normalize(String name) {
        if (name == null) {
            return "";
        }
        String s = name.toLowerCase(Locale.ROOT).replace('ё', 'е').trim();
        return s.replaceAll("\\s+", " ");
    }
}
