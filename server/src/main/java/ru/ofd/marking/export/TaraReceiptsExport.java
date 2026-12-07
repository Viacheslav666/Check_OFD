package ru.ofd.marking.export;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import ru.ofd.marking.contract.OfdTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * Выгрузка списка расхождений (те же столбцы, что на вкладке «Расхождения» монитора).
 * CSV — UTF-8 с BOM, разделитель «;», как у рейтинга ТТ.
 */
public final class TaraReceiptsExport {

    public static final int LIMIT = 10_000;

    public static final List<String[]> COLUMNS = List.of(
            col("docDateTime", "Время"),
            col("tradePoint", "Точка"),
            col("orgLabel", "Юрлицо"),
            col("inn", "ИНН"),
            col("docNumber", "ФД"),
            col("beerLiters", "Пиво, л"),
            col("petCapacityLiters", "Ёмкость ПЭТ, л"),
            col("saldoLiters", "Сальдо, л"),
            col("classTitle", "Класс"),
            col("markedTitle", "Маркировка"));

    private static final DateTimeFormatter WALL =
            DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withLocale(Locale.ROOT);

    private static final Map<String, String> CLASS_TITLES = Map.of(
            "ok", "Совпадает",
            "pet_over", "ПЭТ больше пива",
            "beer_over", "Пива больше ПЭТ",
            "unknown_volume", "Объём ПЭТ неизвестен",
            "none", "Без тары");

    private TaraReceiptsExport() {
    }

    private static String[] col(String key, String title) {
        return new String[] {key, title};
    }

    public static String warning(long total, int limit, boolean truncated) {
        if (truncated) {
            return "ВНИМАНИЕ: выгружены первые " + limit + " из " + total
                    + " чеков по текущим фильтрам. Уточните период или фильтры.";
        }
        return "Выгружены все " + total + " чеков по текущим фильтрам.";
    }

    public static Map<String, Object> displayRow(Map<String, Object> raw) {
        return displayRow(raw, OfdTime.KKT_ZONE);
    }

    public static Map<String, Object> displayRow(Map<String, Object> raw, ZoneId zone) {
        java.util.LinkedHashMap<String, Object> m = new java.util.LinkedHashMap<>(raw);
        m.put("docDateTime", wall(raw.get("docDateTime"), zone));
        m.put("orgLabel", orgLabel(raw.get("orgName"), raw.get("inn")));
        m.put("classTitle", classTitle(raw));
        m.put("markedTitle", Boolean.TRUE.equals(raw.get("hasMarkedGoods")) ? "есть" : "нет");
        return m;
    }

    public static byte[] xlsx(List<Map<String, Object>> rows, String periodLabel, String note) {
        return xlsx(rows, periodLabel, note, OfdTime.KKT_ZONE);
    }

    public static byte[] xlsx(List<Map<String, Object>> rows, String periodLabel, String note, ZoneId zone) {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("Расхождения");
            Row h = sheet.createRow(0);
            for (int i = 0; i < COLUMNS.size(); i++) {
                h.createCell(i).setCellValue(COLUMNS.get(i)[1]);
            }
            int r = 1;
            for (Map<String, Object> s : rows) {
                Map<String, Object> d = displayRow(s, zone);
                Row row = sheet.createRow(r++);
                for (int i = 0; i < COLUMNS.size(); i++) {
                    Object v = d.get(COLUMNS.get(i)[0]);
                    if (v instanceof Number n) {
                        row.createCell(i).setCellValue(n.doubleValue());
                    } else {
                        row.createCell(i).setCellValue(v == null ? "" : String.valueOf(v));
                    }
                }
            }
            Sheet about = wb.createSheet("Примечание");
            about.createRow(0).createCell(0).setCellValue("Период: " + periodLabel);
            about.createRow(1).createCell(0).setCellValue(note);
            about.createRow(2).createCell(0).setCellValue(
                    "Выгружаются все строки по текущим фильтрам (включая фильтры столбцов), не только текущая страница.");
            wb.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("Excel export failed", e);
        }
    }

    public static byte[] csv(List<Map<String, Object>> rows, String note) {
        return csv(rows, note, OfdTime.KKT_ZONE);
    }

    public static byte[] csv(List<Map<String, Object>> rows, String note, ZoneId zone) {
        StringBuilder sb = new StringBuilder("\uFEFF");
        if (note != null && !note.isBlank()) {
            sb.append(cell(note)).append("\r\n");
        }
        for (int i = 0; i < COLUMNS.size(); i++) {
            sb.append(i == 0 ? "" : ";").append(cell(COLUMNS.get(i)[1]));
        }
        sb.append("\r\n");
        for (Map<String, Object> s : rows) {
            Map<String, Object> d = displayRow(s, zone);
            for (int i = 0; i < COLUMNS.size(); i++) {
                Object v = d.get(COLUMNS.get(i)[0]);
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

    static String wall(Object value, ZoneId zone) {
        if (value == null) {
            return "";
        }
        ZoneId z = zone == null ? OfdTime.KKT_ZONE : zone;
        if (value instanceof Instant instant) {
            return WALL.format(instant.atZone(z));
        }
        String raw = value.toString();
        try {
            return WALL.format(Instant.parse(raw).atZone(z));
        } catch (RuntimeException exception) {
            return raw;
        }
    }

    static String orgLabel(Object orgName, Object inn) {
        String name = orgName == null ? "" : orgName.toString().trim();
        String innText = inn == null ? "" : inn.toString().trim();
        if (!name.isEmpty()) {
            return name;
        }
        return innText;
    }

    static String classTitle(Map<String, Object> raw) {
        String cls = raw.get("taraClass") == null ? "" : raw.get("taraClass").toString();
        String title = CLASS_TITLES.getOrDefault(cls, cls);
        if (Boolean.TRUE.equals(raw.get("petWithoutBeer"))) {
            return title + " (без пива)";
        }
        return title;
    }

    private static String cell(String s) {
        if (s.contains(";") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }
}
