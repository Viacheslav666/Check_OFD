package ru.ofd.marking.domain.tara;

import java.math.BigDecimal;

public record TaraSettings(BigDecimal tolerancePerBottle, boolean underfillAsOk) {
    public static TaraSettings defaults() {
        return new TaraSettings(new BigDecimal("0.1"), false);
    }
}
