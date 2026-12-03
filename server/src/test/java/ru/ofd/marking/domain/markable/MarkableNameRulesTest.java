package ru.ofd.marking.domain.markable;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Словарь сверен с реальными наименованиями стенда (пилотная БД, декабрь 2026). */
class MarkableNameRulesTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "Пиво жигулевское",
            "жигулевское",
            "Жигул",
            "пиво венское",
            "венское 5",
            "пиво витязь",
            "витязь бут",
            "шихан",
            "Балтика №1",
            "пив балтика 0",
            "Балтика № 0",
            "балт  №0 грейфрут",
            "пиво стар мельник",
            "стар мельник",
            "пиво мельница",
            "пиво фон вакано",
            "вакано1881  3",
            "самарское 3",
            "стаут 3",
            "сидр",
            "сидр бон сезон",
            "нап.пив m&j вишня",
            "пив.нап.фругга",
            "мин.вода сенежск",
            "вода \"сенежская\"",
            "вода буян",
            "мин.вода буян",
            "кока-кола",
            "кола пэт",
            "фанки манки кола",
            "лимонад",
            "лимонад буратино",
            "лимонад дюшес",
            "лимонад тархун",
            "лимонад крем-сода",
            "лаймон фрэш",
            "сок карамыш",
            "сок волж посад",
            "нектар иваныч",
            "морс волж посад",
            "энергия первых б/а",
            "безалкогольное пиво",
            "пиво б/а"
    })
    void drinkNamesAreMarkable(String name) {
        assertThat(MarkableNameRules.excluded(name)).as(name).isFalse();
        assertThat(MarkableNameRules.byName(name)).as(name).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "пэт бут",
            "пэт бутл",
            "бутл",
            "пакет",
            "тара для снек.3",
            "тара пэт",
            "тара для снек 35",
            "пэт 0,5л",
            "чипсы",
            "гренки",
            "кириешки",
            "семечки белочка хl",
            "сыр пивч х/к",
            "сыр пивч молоч",
            "сыр пивчики х/к",
            "сыр чечил рез",
            "к пиву",
            "пив круж хб",
            "кружка пивн",
            "пивн кружка",
            "ммдемс шоколад"
    })
    void packagingSnacksAndMugsAreExcluded(String name) {
        assertThat(MarkableNameRules.byName(name)).as(name).isFalse();
        if (!name.equals("ммдемс шоколад")) {
            assertThat(MarkableNameRules.excluded(name)).as(name).isTrue();
        }
    }

    @Test
    void colaIsNotMatchedInsideChocolate() {
        assertThat(MarkableNameRules.byName("ммдемс шоколад")).isFalse();
        assertThat(MarkableNameRules.byName("шоколад")).isFalse();
        assertThat(MarkableNameRules.byName("кока-кола")).isTrue();
    }

    @Test
    void normalizeCollapsesSpacesAndYo() {
        assertThat(MarkableNameRules.normalize("  Жигулёвское   светлое ")).isEqualTo("жигулевское светлое");
    }
}
