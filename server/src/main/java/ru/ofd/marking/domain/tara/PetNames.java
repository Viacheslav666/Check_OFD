package ru.ofd.marking.domain.tara;

/** Пивная ПЭТ-тара. Пакет и «тара для снек» в ёмкость не входят. */
public final class PetNames {
    private PetNames() {
    }

    public static boolean isPet(String normalizedName) {
        if (normalizedName == null || normalizedName.isBlank()) {
            return false;
        }
        if (normalizedName.equals("пакет") || normalizedName.startsWith("пакет ")
                || normalizedName.startsWith("тара для снек")) {
            return false;
        }
        return normalizedName.startsWith("пэт бут") || normalizedName.startsWith("пэт ");
    }
}
