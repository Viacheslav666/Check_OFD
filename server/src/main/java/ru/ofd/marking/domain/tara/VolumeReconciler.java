package ru.ofd.marking.domain.tara;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * Сверка литров разлива и ёмкости ПЭТ по разделу 7.5 ТЗ v2.1.
 * Недолив (разрыв меньше объёма одной бутылки чека) остаётся {@code pet_over},
 * пока настройка {@code underfillAsOk} выключена. «Одна бутылка» — минимальный объём
 * бутылки в этом чеке.
 */
public final class VolumeReconciler {

    private static final int SCALE = 3;

    public TaraOutcome reconcile(String inn, List<TaraLine> lines, VolumeCatalog volumes,
                                 DraftClassifier drafts, TaraSettings settings) {
        TaraSettings cfg = settings == null ? TaraSettings.defaults() : settings;
        BigDecimal beer = BigDecimal.ZERO;
        BigDecimal pet = BigDecimal.ZERO;
        BigDecimal pcs = BigDecimal.ZERO;
        BigDecimal minBottle = null;
        boolean anyPet = false;
        boolean unknown = false;

        if (lines != null) {
            for (TaraLine line : lines) {
                String name = NameNorm.normalize(line.name());
                if (name.isEmpty()) {
                    continue;
                }
                BigDecimal qty = line.quantity() == null ? BigDecimal.ONE : line.quantity();
                if (qty.signum() < 0) {
                    qty = qty.abs();
                }
                if (PetNames.isPet(name)) {
                    anyPet = true;
                    BigDecimal liters = volumes.litersPerBottle(inn, name, line.priceRaw());
                    if (liters == null) {
                        unknown = true;
                        continue;
                    }
                    pet = pet.add(liters.multiply(qty));
                    pcs = pcs.add(qty);
                    if (minBottle == null || liters.compareTo(minBottle) < 0) {
                        minBottle = liters;
                    }
                } else if (drafts.isDraft(name, qty)) {
                    beer = beer.add(qty);
                }
            }
        }

        beer = scale(beer);
        pet = scale(pet);
        pcs = scale(pcs);
        BigDecimal tolBase = cfg.tolerancePerBottle() == null ? new BigDecimal("0.1") : cfg.tolerancePerBottle();
        BigDecimal tol = scale(tolBase.multiply(pcs.max(BigDecimal.ONE)));

        if (!anyPet && beer.signum() == 0) {
            return new TaraOutcome(beer, pet, pcs, TaraClass.NONE, tol, false, null);
        }
        if (unknown) {
            return new TaraOutcome(beer, pet, pcs, TaraClass.UNKNOWN_VOLUME, tol, false, minBottle);
        }
        if (beer.signum() == 0 && pet.signum() == 0) {
            return new TaraOutcome(beer, pet, pcs, TaraClass.NONE, tol, false, minBottle);
        }

        TaraClass cls;
        if (beer.signum() > 0 && pet.signum() == 0) {
            cls = TaraClass.BEER_OVER;
        } else if (pet.signum() > 0 && beer.signum() == 0) {
            cls = TaraClass.PET_OVER;
        } else {
            BigDecimal diff = beer.subtract(pet).abs();
            if (diff.compareTo(tol) <= 0) {
                cls = TaraClass.OK;
            } else if (pet.compareTo(beer.add(tol)) > 0) {
                cls = TaraClass.PET_OVER;
            } else {
                cls = TaraClass.BEER_OVER;
            }
        }

        boolean underfill = false;
        if (cls == TaraClass.PET_OVER && cfg.underfillAsOk() && minBottle != null) {
            BigDecimal gap = pet.subtract(beer);
            if (gap.signum() > 0 && gap.compareTo(minBottle) < 0) {
                cls = TaraClass.OK;
                underfill = true;
            }
        }
        return new TaraOutcome(beer, pet, pcs, cls, tol, underfill, minBottle);
    }

    private static BigDecimal scale(BigDecimal v) {
        return v.setScale(SCALE, RoundingMode.HALF_UP);
    }
}
