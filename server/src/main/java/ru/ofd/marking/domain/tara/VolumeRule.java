package ru.ofd.marking.domain.tara;

import java.math.BigDecimal;

/** Пара «имя + цена» → литры одной бутылки. Пустой ИНН — правило на все юрлица. */
public record VolumeRule(String inn, String nameNorm, BigDecimal priceRubles, BigDecimal liters, boolean active) {
}
