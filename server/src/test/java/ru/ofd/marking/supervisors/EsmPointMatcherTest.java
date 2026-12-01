package ru.ofd.marking.supervisors;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class EsmPointMatcherTest {

    final EsmPointMatcher matcher = new EsmPointMatcher(
            List.of(new EsmPointMatcher.KktRef(1L, "00109321097812", "7281440500123456"),
                    new EsmPointMatcher.KktRef(2L, "00109322508999", null)),
            List.of(new EsmPointMatcher.PointRef(1L, "446370, Самарская обл, Красноярский р-н, с. Новый Буян, ул. Ленина, д. 12", "магазин", "Новый Буян"),
                    new EsmPointMatcher.PointRef(2L, "Самарская обл., пгт Алексеевка, ул. Советская, 5", "", "Алексеевка"),
                    new EsmPointMatcher.PointRef(3L, "г. Кинель, ул. Мира, д. 7а", "киоск", "Кинель"),
                    new EsmPointMatcher.PointRef(4L, "г. Отрадный, ул. Гагарина, 3", "магазин 1", "Отрадный 1"),
                    new EsmPointMatcher.PointRef(5L, "г. Отрадный, ул. Гагарина, 3", "магазин 2", "Отрадный 2")));

    @Test
    void serialWinsEvenWithLeadingZerosAndOtherAddress() {
        var m = matcher.match(row("109321097812", null, "совсем другой адрес 99"));
        assertThat(m.tradePointId()).isEqualTo(1L);
        assertThat(m.method()).isEqualTo(EsmPointMatcher.Method.SERIAL);
    }

    @Test
    void fnIsSecond() {
        var m = matcher.match(row("555", "7281440500123456", null));
        assertThat(m.tradePointId()).isEqualTo(1L);
        assertThat(m.method()).isEqualTo(EsmPointMatcher.Method.FN);
    }

    @Test
    void addressIgnoresPostcodeRegionAndStreetTypes() {
        var m = matcher.match(row(null, null, "Новый Буян, Ленина 12"));
        assertThat(m.tradePointId()).isEqualTo(1L);
        assertThat(m.method()).isEqualTo(EsmPointMatcher.Method.ADDRESS);
        assertThat(matcher.match(row(null, null, "Кинель, Мира 7 А")).tradePointId()).isEqualTo(3L);
    }

    @Test
    void differentHouseNumberDoesNotMatch() {
        var m = matcher.match(row(null, null, "Новый Буян, Ленина 14"));
        assertThat(m.tradePointId()).isNull();
        assertThat(m.method()).isEqualTo(EsmPointMatcher.Method.NONE);
    }

    @Test
    void twoPointsAtSameAddressAreAmbiguous() {
        var m = matcher.match(row(null, null, "Отрадный, Гагарина 3"));
        assertThat(m.tradePointId()).isNull();
        assertThat(m.method()).isEqualTo(EsmPointMatcher.Method.AMBIGUOUS);
        assertThat(m.note()).contains("Отрадный 1").contains("Отрадный 2");
    }

    @Test
    void normalizer() {
        assertThat(AddressNorm.tokens("446370, Самарская обл., г. Кинель, ул. Мира, д.7 а"))
                .containsExactly("самарская", "кинель", "мира", "7а");
        assertThat(AddressNorm.serial("00 1093-2109 7812")).isEqualTo("109321097812");
        assertThat(AddressNorm.similarity("Кротовка, Советский пер. 1", "с. Кротовка, пер. Советский, д. 1")).isEqualTo(1.0);
    }

    private static EsmPointRow row(String zn, String fn, String address) {
        return new EsmPointRow("ИП Тест", "Касса", "АТОЛ", address, zn, fn, null, null, null);
    }
}
