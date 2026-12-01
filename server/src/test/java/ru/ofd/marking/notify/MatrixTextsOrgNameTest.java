package ru.ofd.marking.notify;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class MatrixTextsOrgNameTest {

    @Test
    void hourlyDigestShowsLegalEntityNameAndFallsBackToInn() {
        String text = MatrixTexts.hourly(new MatrixTexts.Hourly("01.12 21:00–22:00", 12, 5, 7,
                List.of(new MatrixTexts.InnRow("635001808204", "ООО «Северный ветер»", 10, 4),
                        new MatrixTexts.InnRow("6316000000", 2, 1)),
                0, 0, BigDecimal.ZERO, BigDecimal.ZERO, List.of()));
        assertThat(text).contains("- ООО «Северный ветер»: 10 чеков").contains("- ИНН 6316000000: 2 чеков")
                .doesNotContain("- 635001808204");
    }
}
