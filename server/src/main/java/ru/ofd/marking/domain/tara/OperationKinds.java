package ru.ofd.marking.domain.tara;

import java.util.Locale;

/** Отбор чеков для дайджеста тары. Пустой вид операции считаем приходом (так устроены mock-чеки). */
public final class OperationKinds {
    private OperationKinds() {
    }

    public static boolean inTaraDigest(String operationType, boolean includeReturns) {
        if (includeReturns || operationType == null || operationType.isBlank()) {
            return true;
        }
        String s = operationType.trim().toLowerCase(Locale.ROOT);
        if (s.contains("return") || s.contains("refund") || s.contains("возврат") || s.equals("2") || s.equals("4")) {
            return false;
        }
        return !(s.contains("expense") || s.contains("расход") || s.equals("3"));
    }
}
