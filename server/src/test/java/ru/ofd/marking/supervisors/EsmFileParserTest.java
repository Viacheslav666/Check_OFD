package ru.ofd.marking.supervisors;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EsmFileParserTest {

    @Test
    void csvWithHeadersInAnyOrder() {
        String csv = "\uFEFFЗН;Адрес;Кабинет;Супервайзер;Matrix ID;Хост\n"
                + "00109321097812;\"Кинель, ул. Мира; 7а\";ИП Малахов;Иванов И.;@ivanov:chsm.dir-sam.ru;malakhov-kin\n"
                + ";;;;;\n";
        List<EsmPointRow> rows = EsmFileParser.parse("points.csv", csv.getBytes(StandardCharsets.UTF_8));
        assertThat(rows).hasSize(1);
        EsmPointRow r = rows.get(0);
        assertThat(r.serialNumber()).isEqualTo("00109321097812");
        assertThat(r.address()).isEqualTo("Кинель, ул. Мира; 7а");
        assertThat(r.accountName()).isEqualTo("ИП Малахов");
        assertThat(r.supervisorMatrixId()).isEqualTo("@ivanov:chsm.dir-sam.ru");
        assertThat(r.hostname()).isEqualTo("malakhov-kin");
        assertThat(r.key()).isEqualTo("zn:109321097812");
    }

    @Test
    void internetExportOfTheMonitorIsUnderstood() throws Exception {
        byte[] xlsx;
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sheet = wb.createSheet("internet");
            var h = sheet.createRow(0);
            h.createCell(0).setCellValue("ТТ");
            h.createCell(1).setCellValue("Число месяца");
            h.createCell(2).setCellValue("Супервайзер");
            h.createCell(3).setCellValue("Element");
            var r = sheet.createRow(1);
            r.createCell(0).setCellValue("Кротовка, Советский пер. 1");
            r.createCell(1).setCellValue(5);
            r.createCell(2).setCellValue("Петров П.");
            r.createCell(3).setCellValue("@petrov:chsm.dir-sam.ru");
            wb.write(out);
            xlsx = out.toByteArray();
        }
        List<EsmPointRow> rows = EsmFileParser.parse("internet.xlsx", xlsx);
        assertThat(rows).singleElement().satisfies(r -> {
            assertThat(r.name()).isEqualTo("Кротовка, Советский пер. 1");
            assertThat(r.supervisorName()).isEqualTo("Петров П.");
            assertThat(r.supervisorMatrixId()).isEqualTo("@petrov:chsm.dir-sam.ru");
        });
        List<EsmPointRow> desks = List.of(new EsmPointRow("ИП Малиновский", "Кротовка", "АТОЛ 30Ф",
                "Самарская обл, с. Кротовка, пер. Советский, д. 1", "001", null, null, null, null));
        assertThat(EsmImportService.withSupervisorHints(desks, xlsx).get(0).supervisorMatrixId())
                .isEqualTo("@petrov:chsm.dir-sam.ru");
    }

    @Test
    void noHeaderIsAnError() {
        assertThatThrownBy(() -> EsmFileParser.parse("x.csv", "a;b\n1;2".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("заголовок");
    }
}
