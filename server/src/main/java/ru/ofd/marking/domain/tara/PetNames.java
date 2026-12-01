package ru.ofd.marking.domain.tara;

/** Пивная ПЭТ-тара. Пакет и «тара для снек» в ёмкость не входят. */
public final class PetNames {
    private PetNames() {
    }

    public static boolean isPet(String normalizedName) {
        if (normalizedName == null || normalizedName.isBlank()) {
            return false;
        }
        if (normalizedName.contains("снек")) {
            return false;
        }
        if (normalizedName.equals("пакет") || normalizedName.startsWith("пакет ")
                || normalizedName.contains(" пакет")) {
            return false;
        }
        return normalizedName.contains("пэт");
    }
}
