package ru.ofd.marking.supervisors;

import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Разбор файла со списком точек: Excel (.xlsx/.xls) или CSV («;» или «,», UTF-8).
 * Столбцы ищутся по заголовку: Кабинет, Название/Касса/ТТ, Модель, Адрес, ЗН, ФН, Хост, Супервайзер, Matrix/Element.
 * Подходит и выгрузка «Интернет» из монитора ЕСМ (ТТ, число, супервайзер, Element).
 */
public final class EsmFileParser {

    enum Col { ACCOUNT, NAME, MODEL, ADDRESS, SERIAL, FN, HOST, SUPERVISOR, MATRIX }

    private EsmFileParser() {
    }

    public static List<EsmPointRow> parse(String filename, byte[] data) {
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("Файл пуст");
        }
        String f = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        boolean excel = f.endsWith(".xlsx") || f.endsWith(".xls")
                || (data.length > 4 && data[0] == 'P' && data[1] == 'K')
                || (data.length > 4 && (data[0] & 0xFF) == 0xD0 && (data[1] & 0xFF) == 0xCF);
        List<List<String>> table = excel ? excel(data) : csv(data);
        return rows(table);
    }

    static List<EsmPointRow> rows(List<List<String>> table) {
        int headerRow = -1;
        Map<Col, Integer> cols = null;
        for (int i = 0; i < Math.min(table.size(), 10); i++) {
            Map<Col, Integer> c = header(table.get(i));
            if (c.containsKey(Col.NAME) || c.containsKey(Col.ADDRESS) || c.containsKey(Col.SERIAL)) {
                headerRow = i;
                cols = c;
                break;
            }
        }
        if (cols == null) {
            throw new IllegalArgumentException("Не найден заголовок. Нужны столбцы: Кабинет, Название, Адрес, ЗН "
                    + "(можно также ФН, Хост, Супервайзер, Matrix ID)");
        }
        List<EsmPointRow> out = new ArrayList<>();
        for (int i = headerRow + 1; i < table.size(); i++) {
            List<String> r = table.get(i);
            EsmPointRow row = new EsmPointRow(cell(r, cols, Col.ACCOUNT), cell(r, cols, Col.NAME),
                    cell(r, cols, Col.MODEL), cell(r, cols, Col.ADDRESS), cell(r, cols, Col.SERIAL),
                    cell(r, cols, Col.FN), cell(r, cols, Col.HOST), cell(r, cols, Col.SUPERVISOR),
                    cell(r, cols, Col.MATRIX));
            if (blank(row.name()) && blank(row.address()) && blank(row.serialNumber())) {
                continue;
            }
            out.add(row);
        }
        if (out.isEmpty()) {
            throw new IllegalArgumentException("В файле нет строк с точками");
        }
        return out;
    }

    static Map<Col, Integer> header(List<String> cells) {
        Map<Col, Integer> c = new HashMap<>();
        for (int i = 0; i < cells.size(); i++) {
            String h = cells.get(i) == null ? "" : cells.get(i).trim().toLowerCase(Locale.ROOT).replace('ё', 'е');
            if (h.isEmpty()) {
                continue;
            }
            Col col = null;
            if (h.contains("matrix") || h.contains("element") || h.contains("элемент")) {
                col = Col.MATRIX;
            } else if (h.contains("супервайзер") || h.contains("supervisor")) {
                col = Col.SUPERVISOR;
            } else if (h.contains("кабинет") || h.contains("юрлиц") || h.contains("account") || h.contains("организац")) {
                col = Col.ACCOUNT;
            } else if (h.contains("модель") || h.equals("model")) {
                col = Col.MODEL;
            } else if (h.contains("адрес") || h.equals("address")) {
                col = Col.ADDRESS;
            } else if (h.equals("зн") || h.contains("заводск") || h.contains("serial") || h.equals("зн ккт")) {
                col = Col.SERIAL;
            } else if (h.equals("фн") || h.contains("номер фн") || h.equals("fn")) {
                col = Col.FN;
            } else if (h.contains("хост") || h.contains("netbird") || h.contains("host")) {
                col = Col.HOST;
            } else if (h.contains("назван") || h.equals("касса") || h.equals("name") || h.equals("тт")
                    || h.contains("торговая точка") || h.equals("точка")) {
                col = Col.NAME;
            }
            if (col != null) {
                c.putIfAbsent(col, i);
            }
        }
        return c;
    }

    private static String cell(List<String> r, Map<Col, Integer> cols, Col col) {
        Integer i = cols.get(col);
        if (i == null || i >= r.size() || r.get(i) == null) {
            return null;
        }
        String v = r.get(i).trim();
        return v.isEmpty() ? null : v;
    }

    private static List<List<String>> excel(byte[] data) {
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(data))) {
            if (wb.getNumberOfSheets() == 0) {
                throw new IllegalArgumentException("В файле нет листов");
            }
            Sheet sheet = wb.getSheetAt(0);
            DataFormatter fmt = new DataFormatter(Locale.ROOT);
            List<List<String>> out = new ArrayList<>();
            for (Row row : sheet) {
                List<String> cells = new ArrayList<>();
                int last = Math.max(row.getLastCellNum(), 0);
                for (int i = 0; i < last; i++) {
                    cells.add(row.getCell(i) == null ? "" : fmt.formatCellValue(row.getCell(i)));
                }
                out.add(cells);
            }
            return out;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Не удалось прочитать Excel (.xlsx или .xls)");
        }
    }

    static List<List<String>> csv(byte[] data) {
        String text = new String(data, StandardCharsets.UTF_8);
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        String[] lines = text.split("\\r?\\n");
        char sep = lines.length > 0 && count(lines[0], ';') >= count(lines[0], ',') ? ';' : ',';
        List<List<String>> out = new ArrayList<>();
        for (String line : lines) {
            out.add(split(line, sep));
        }
        return out;
    }

    private static int count(String s, char c) {
        int n = 0;
        for (char x : s.toCharArray()) {
            if (x == c) {
                n++;
            }
        }
        return n;
    }

    private static List<String> split(String line, char sep) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (quoted) {
                if (ch == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cur.append('"');
                    i++;
                } else if (ch == '"') {
                    quoted = false;
                } else {
                    cur.append(ch);
                }
            } else if (ch == '"') {
                quoted = true;
            } else if (ch == sep) {
                out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(ch);
            }
        }
        out.add(cur.toString());
        return out;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
