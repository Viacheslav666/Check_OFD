package ru.ofd.marking.domain.tara;

import java.math.BigDecimal;

public record TaraOutcome(
        BigDecimal beerLiters,
        BigDecimal petCapacityLiters,
        BigDecimal petPieces,
        TaraClass taraClass,
        BigDecimal toleranceLiters,
        boolean underfill,
        BigDecimal minBottleLiters) {

    public BigDecimal gapLiters() {
        return petCapacityLiters.subtract(beerLiters);
    }

    public boolean immediate(BigDecimal thresholdLiters) {
        if (taraClass != TaraClass.PET_OVER && taraClass != TaraClass.BEER_OVER) {
            return false;
        }
        if (thresholdLiters == null) {
            return false;
        }
        BigDecimal delta = taraClass == TaraClass.PET_OVER
                ? petCapacityLiters.subtract(beerLiters)
                : beerLiters.subtract(petCapacityLiters);
        return delta.compareTo(thresholdLiters) >= 0;
    }
}
