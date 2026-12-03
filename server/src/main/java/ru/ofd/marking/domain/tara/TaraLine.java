package ru.ofd.marking.domain.tara;

import java.math.BigDecimal;

/** Позиция чека для сверки объёмов. {@code priceRaw} — как в чеке (копейки ОФД или рубли). */
public record TaraLine(String name, Long priceRaw, BigDecimal quantity) {
}
