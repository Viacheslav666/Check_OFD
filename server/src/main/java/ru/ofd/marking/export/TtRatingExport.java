package ru.ofd.marking.export;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/** Выгрузка сводки «По ТТ» / «По юрлицам» в Excel (как остальные выгрузки центра) и CSV для Excel (UTF-8, «;»). */
public final class TtRatingExport {

    /** Ключ строки → заголовок. Порядок = порядок столбцов. */
    public static final List<String[]> TRADE_POINT_COLUMNS = List.of(
            col("rank", "Место"), col("tradePoint", "ТТ"), col("address", "Адрес"), col("place", "Место расчётов"),
            col("kkts", "ККТ"), col("orgName", "Юрлицо"), col("supervisorName", "Супервайзер"), col("receipts", "Чеков"),
            col("markedReceipts", "Чеков с маркой"), col("plainReceipts", "Чеков без марки"),
            col("unmarkedPercent", "Доля без марки, %"),
            col("markedReceiptsPercent", "Доля чеков с маркой, %"),
            col("markedGroupReceipts", "Чеков с маркируемыми группами"),
            col("unmarkedGroupReceipts", "Чеков маркируемых групп без марки"),
            col("markedGroupItems", "Позиций маркируемых групп"), col("markedGroupItemsMarked", "Из них с маркой"),
            col("unmarkedItems", "Позиций без марки"),
            col("beerItems", "Пиво, позиций"), col("beerUnmarked", "Пиво без марки"),
            col("petOver", "Лишняя тара, чеков"), col("beerOver", "Пива больше тары, чеков"),
            col("revenueRub", "Выручка, ₽"));

    public static final List<String[]> LEGAL_ENTITY_COLUMNS = List.of(
            col("rank", "Место"), col("orgName", "Юрлицо"), col("tradePoints", "ТТ"), col("receipts", "Чеков"),
            col("markedReceipts", "Чеков с маркой"), col("plainReceipts", "Чеков без марки"),
            col("unmarkedPercent", "Доля без марки, %"),
            col("markedReceiptsPercent", "Доля чеков с маркой, %"),
            col("markedGroupReceipts", "Чеков с маркируемыми группами"),
            col("unmarkedGroupReceipts", "Чеков маркируемых групп без марки"),
            col("markedGroupItems", "Позиций маркируемых групп"), col("markedGroupItemsMarked", "Из них с маркой"),
            col("unmarkedItems", "Позиций без марки"),
            col("beerItems", "Пиво, позиций"), col("beerUnmarked", "Пиво без марки"),
            col("petOver", "Лишняя тара, чеков"), col("beerOver", "Пива больше тары, чеков"),
            col("revenueRub", "Выручка, ₽"));

    private TtRatingExport() {
    }

    private static String[] col(String key, String title) {
        return new String[] {key, title};
    }

    public static byte[] xlsx(String sheetName, List<String[]> columns, List<Map<String, Object>> rows,
                              String periodLabel, String method) {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet(sheetName);
            Row h = sheet.createRow(0);
            for (int i = 0; i < columns.size(); i++) {
                h.createCell(i).setCellValue(columns.get(i)[1]);
            }
            int r = 1;
            for (Map<String, Object> s : rows) {
                Row row = sheet.createRow(r++);
                for (int i = 0; i < columns.size(); i++) {
                    Object v = s.get(columns.get(i)[0]);
                    if (v instanceof Number n) {
                        row.createCell(i).setCellValue(n.doubleValue());
                    } else {
                        row.createCell(i).setCellValue(v == null ? "" : String.valueOf(v));
                    }
                }
            }
            Sheet about = wb.createSheet("Как считается");
            about.createRow(0).createCell(0).setCellValue("Период: " + periodLabel);
            about.createRow(1).createCell(0).setCellValue(method);
            wb.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("Excel export failed", e);
        }
    }

    public static byte[] csv(List<String[]> columns, List<Map<String, Object>> rows) {
        StringBuilder sb = new StringBuilder("\uFEFF");
        for (int i = 0; i < columns.size(); i++) {
            sb.append(i == 0 ? "" : ";").append(cell(columns.get(i)[1]));
        }
        sb.append("\r\n");
        for (Map<String, Object> s : rows) {
            for (int i = 0; i < columns.size(); i++) {
                Object v = s.get(columns.get(i)[0]);
                String text = v == null ? "" : String.valueOf(v);
                if (v instanceof Number) {
                    text = text.replace('.', ',');
                }
                sb.append(i == 0 ? "" : ";").append(cell(text));
            }
            sb.append("\r\n");
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String cell(String s) {
        if (s.contains(";") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }
}
