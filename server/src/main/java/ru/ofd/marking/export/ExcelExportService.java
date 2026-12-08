package ru.ofd.marking.export;

import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import ru.ofd.marking.service.MetricsService;
import ru.ofd.marking.service.TaraReportService;
import ru.ofd.marking.web.dto.GroupStatsDto;
import ru.ofd.marking.web.dto.MatrixCellDto;
import ru.ofd.marking.web.dto.TradePointStatsDto;

@Service
public class ExcelExportService {

    private static final DateTimeFormatter WALL =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withLocale(Locale.ROOT);

    private final MetricsService metricsService;
    private final TaraReportService taraReportService;

    public ExcelExportService(MetricsService metricsService, TaraReportService taraReportService) {
        this.metricsService = metricsService;
        this.taraReportService = taraReportService;
    }

    public byte[] exportTradePoints(Instant from, Instant to) {
        List<TradePointStatsDto> rows = metricsService.tradePointStats(from, to);
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("ТТ");
            Row h = sheet.createRow(0);
            String[] headers = {"ТТ", "Адрес", "Место", "Чеков", "С маркировкой", "%"};
            for (int i = 0; i < headers.length; i++) h.createCell(i).setCellValue(headers[i]);
            int r = 1;
            for (TradePointStatsDto s : rows) {
                Row row = sheet.createRow(r++);
                row.createCell(0).setCellValue(s.displayName());
                row.createCell(1).setCellValue(s.address());
                row.createCell(2).setCellValue(s.place());
                row.createCell(3).setCellValue(s.totalReceipts());
                row.createCell(4).setCellValue(s.markedReceipts());
                row.createCell(5).setCellValue(s.markedPercent());
            }
            wb.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("Excel export failed", e);
        }
    }

    public byte[] exportGroups(Instant from, Instant to) {
        List<GroupStatsDto> rows = metricsService.groupStats(from, to);
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("Группы");
            Row h = sheet.createRow(0);
            String[] headers = {"Группа", "Позиций", "Маркированных", "%"};
            for (int i = 0; i < headers.length; i++) h.createCell(i).setCellValue(headers[i]);
            int r = 1;
            for (GroupStatsDto s : rows) {
                Row row = sheet.createRow(r++);
                row.createCell(0).setCellValue(s.groupTitle());
                row.createCell(1).setCellValue(s.totalItems());
                row.createCell(2).setCellValue(s.markedItems());
                row.createCell(3).setCellValue(s.markedPercent());
            }
            wb.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("Excel export failed", e);
        }
    }

    public byte[] exportMatrix(Instant from, Instant to) {
        List<MatrixCellDto> rows = metricsService.matrix(from, to);
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("Матрица");
            Row h = sheet.createRow(0);
            String[] headers = {"ТТ", "Группа", "Позиций", "Маркированных", "%"};
            for (int i = 0; i < headers.length; i++) h.createCell(i).setCellValue(headers[i]);
            int r = 1;
            for (MatrixCellDto s : rows) {
                Row row = sheet.createRow(r++);
                row.createCell(0).setCellValue(s.tradePointName());
                row.createCell(1).setCellValue(s.groupTitle());
                row.createCell(2).setCellValue(s.totalItems());
                row.createCell(3).setCellValue(s.markedItems());
                row.createCell(4).setCellValue(s.markedPercent());
            }
            wb.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("Excel export failed", e);
        }
    }

    public byte[] exportTara(Instant from, Instant to) {
        List<Map<String, Object>> rows = taraReportService.receipts(from, to, null, null, null, 0, 5000);
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("Тара");
            Row h = sheet.createRow(0);
            String[] headers = {"Дата", "ТТ", "ИНН", "ФД", "Пиво, л", "ПЭТ, л", "Сальдо, л", "Класс", "Маркировка"};
            for (int i = 0; i < headers.length; i++) h.createCell(i).setCellValue(headers[i]);
            int r = 1;
            for (Map<String, Object> s : rows) {
                Row row = sheet.createRow(r++);
                row.createCell(0).setCellValue(wall(s.get("docDateTime"), taraReportService.zoneId()));
                row.createCell(1).setCellValue(String.valueOf(s.get("tradePoint")));
                row.createCell(2).setCellValue(s.get("inn") == null ? "" : String.valueOf(s.get("inn")));
                row.createCell(3).setCellValue(s.get("docNumber") == null ? "" : String.valueOf(s.get("docNumber")));
                row.createCell(4).setCellValue(num(s.get("beerLiters")));
                row.createCell(5).setCellValue(num(s.get("petCapacityLiters")));
                row.createCell(6).setCellValue(num(s.get("saldoLiters")));
                row.createCell(7).setCellValue(String.valueOf(s.get("taraClass")));
                row.createCell(8).setCellValue(Boolean.TRUE.equals(s.get("hasMarkedGoods")) ? "да" : "нет");
            }
            wb.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("Excel export failed", e);
        }
    }

    private static double num(Object value) {
        return value instanceof Number n ? n.doubleValue() : 0;
    }

    private static String wall(Object value, ZoneId zone) {
        if (value instanceof Instant instant) {
            return WALL.format(instant.atZone(zone));
        }
        return value == null ? "" : String.valueOf(value);
    }
}
