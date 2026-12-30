package ru.ofd.marking.supervisors;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.ofd.marking.domain.entity.Receipt;
import ru.ofd.marking.domain.entity.ReceiptItem;
import ru.ofd.marking.domain.repo.ReceiptRepository;
import ru.ofd.marking.service.FnsErrorService;
import ru.ofd.marking.service.SettingsService;
import ru.ofd.marking.service.SilentPointsService;

/**
 * Ежедневный отчёт супервайзерам в общий чат Matrix:
 * «Возвраты» за текущий день + «Точки без отправки чеков в ОФД» (молчащие дольше 12 ч).
 * Отправляется вечером из {@code MatrixScheduler.endOfDay}; повтор за тот же день не шлётся
 * (отметка в app_settings, ключ {@link #LAST_SENT_KEY}).
 */
@Service
public class SupervisorReturnsReport {

    private static final Logger log = LoggerFactory.getLogger(SupervisorReturnsReport.class);

    public static final ZoneId SAMARA = ZoneId.of("Europe/Samara");
    public static final String LAST_SENT_KEY = "matrix_last_returns_report";
    static final int SILENT_HOURS = SilentPointsService.DEFAULT_HOURS;
    static final int SILENT_LOOKBACK_DAYS = SilentPointsService.DEFAULT_LOOKBACK_DAYS;
    /** Сколько позиций показывать в строке возврата; остальные — «и ещё N». */
    static final int MAX_ITEMS = 5;
    static final int MAX_ITEMS_LENGTH = 160;
    static final int MAX_LINES = 150;

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

    private final ReceiptRepository receipts;
    private final SilentPointsService silentPoints;
    private final SupervisorNotifier notifier;
    private final SettingsService settings;
    private final FnsErrorService fnsErrors;

    public SupervisorReturnsReport(ReceiptRepository receipts, SilentPointsService silentPoints,
                                   SupervisorNotifier notifier, SettingsService settings) {
        this(receipts, silentPoints, notifier, settings, null);
    }

    @Autowired
    public SupervisorReturnsReport(ReceiptRepository receipts, SilentPointsService silentPoints,
                                   SupervisorNotifier notifier, SettingsService settings,
                                   FnsErrorService fnsErrors) {
        this.receipts = receipts;
        this.silentPoints = silentPoints;
        this.notifier = notifier;
        this.settings = settings;
        this.fnsErrors = fnsErrors;
    }

    public enum Result { SENT, DUPLICATE, DISABLED, FAILED }

    /**
     * Возврат прихода: IncomeReturn / RefundIncome / «возврат прихода» / «2» и т.п.
     * Возврат расхода (RefundExpense / ReturnExpense / «возврат расхода» / «4») не считается.
     */
    public static boolean isIncomeReturn(String operationType) {
        if (operationType == null || operationType.isBlank()) {
            return false;
        }
        String s = operationType.trim().toLowerCase(Locale.ROOT).replace("_", "").replace("-", "").replace(" ", "");
        if (s.equals("4") || s.contains("expense") || s.contains("расход")) {
            return false;
        }
        return s.equals("2") || s.contains("return") || s.contains("refund") || s.contains("возврат");
    }

    /** Текст отчёта за календарный день (Europe/Samara). */
    @Transactional(readOnly = true)
    public String buildText(LocalDate day) {
        Instant from = day.atStartOfDay(SAMARA).toInstant();
        Instant to = day.plusDays(1).atStartOfDay(SAMARA).toInstant();
        List<Receipt> returns = new ArrayList<>();
        for (Receipt r : receipts.findWithItemsBetween(from, to)) {
            if (isIncomeReturn(r.getOperationType())) {
                returns.add(r);
            }
        }
        returns.sort(Comparator
                .comparing((Receipt r) -> pointName(r), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(Receipt::getDocDateTime, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(r -> r.getId() == null ? 0L : r.getId()));

        Map<String, Object> silent = silentPoints.list(SILENT_HOURS, SILENT_LOOKBACK_DAYS, null);
        List<FnsErrorService.KktErrorRow> dayErrors = fnsErrors == null ? List.of() : fnsErrors.forDay(day);
        return format(day, returns, silentRows(silent), dayErrors);
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> silentRows(Map<String, Object> silent) {
        if (silent == null || !(silent.get("silent") instanceof List<?> list)) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object o : list) {
            if (o instanceof Map<?, ?> m) {
                out.add((Map<String, Object>) m);
            }
        }
        return out;
    }

    public static String format(LocalDate day, List<Receipt> returns, List<Map<String, Object>> silent) {
        return format(day, returns, silent, List.of());
    }

    public static String format(LocalDate day, List<Receipt> returns, List<Map<String, Object>> silent,
                                List<FnsErrorService.KktErrorRow> fnsErrors) {
        String d = day.format(DATE);
        StringBuilder sb = new StringBuilder();
        sb.append("Возвраты за ").append(d).append(": ").append(returns.size());
        int shown = 0;
        for (Receipt r : returns) {
            if (shown >= MAX_LINES) {
                sb.append("\n… и ещё ").append(returns.size() - shown);
                break;
            }
            sb.append('\n').append(returnLine(r));
            shown++;
        }
        sb.append("\n\nТочки без отправки чеков в ОФД");
        if (silent.isEmpty()) {
            sb.append("\nВсе активные точки отправляют чеки в ОФД.");
        } else {
            sb.append(" (молчат дольше ").append(SILENT_HOURS).append(" ч): ").append(silent.size());
            int n = 0;
            for (Map<String, Object> row : silent) {
                if (n >= MAX_LINES) {
                    sb.append("\n… и ещё ").append(silent.size() - n);
                    break;
                }
                sb.append('\n').append(silentLine(row));
                n++;
            }
        }
        if (fnsErrors != null && !fnsErrors.isEmpty()) {
            sb.append("\n\nККТ с ошибками ФНС за ").append(d).append(": ").append(fnsErrors.size());
            int n = 0;
            for (FnsErrorService.KktErrorRow row : fnsErrors) {
                if (n >= MAX_LINES) {
                    sb.append("\n… и ещё ").append(fnsErrors.size() - n);
                    break;
                }
                sb.append('\n').append(fnsErrorLine(row));
                n++;
            }
        }
        return sb.toString();
    }

    static String fnsErrorLine(FnsErrorService.KktErrorRow row) {
        StringBuilder sb = new StringBuilder("- ");
        sb.append(row.tradePoint() == null || row.tradePoint().isBlank() ? "Точка не указана" : row.tradePoint().trim());
        if (row.orgName() != null && !row.orgName().isBlank()) {
            sb.append(" (").append(row.orgName().trim()).append(')');
        }
        sb.append(", ККТ ").append(row.kktRegNumber());
        sb.append(" — ошибка ").append(row.errorCode());
        String msg = row.errorName() != null && !row.errorName().isBlank() ? row.errorName().trim() : row.errorDescription();
        if (msg != null && !msg.isBlank()) {
            sb.append(" (").append(msg.trim()).append(')');
        }
        sb.append(": ").append(row.receiptCount()).append(' ').append(receiptWord(row.receiptCount()));
        return sb.toString();
    }

    private static String receiptWord(int n) {
        int m100 = Math.abs(n) % 100;
        int m10 = m100 % 10;
        if (m100 >= 11 && m100 <= 14) return "чеков";
        if (m10 == 1) return "чек";
        if (m10 >= 2 && m10 <= 4) return "чека";
        return "чеков";
    }

    static String returnLine(Receipt r) {
        String when = r.getDocDateTime() == null ? "" : r.getDocDateTime().atZone(SAMARA).format(TIME);
        String date = r.getDocDateTime() == null ? "" : r.getDocDateTime().atZone(SAMARA).format(DATE);
        return pointName(r) + " сделал возврат " + itemsText(r) + ", чек № " + receiptNumber(r)
                + ", " + when + ", " + date;
    }

    static String pointName(Receipt r) {
        if (r.getTradePoint() == null) {
            return "Точка не указана";
        }
        String name = r.getTradePoint().getDisplayName();
        if (name == null || name.isBlank()) {
            name = r.getTradePoint().getAddress();
        }
        return name == null || name.isBlank() ? "Точка не указана" : name.trim();
    }

    static String receiptNumber(Receipt r) {
        if (r.getReceiptNumber() != null) {
            return String.valueOf(r.getReceiptNumber());
        }
        if (r.getDocNumber() != null) {
            return String.valueOf(r.getDocNumber());
        }
        return "—";
    }

    static String itemsText(Receipt r) {
        List<ReceiptItem> items = r.getItems() == null ? List.of() : new ArrayList<>(r.getItems());
        items.sort(Comparator.comparingInt(ReceiptItem::getLineNo));
        List<String> names = new ArrayList<>();
        for (ReceiptItem i : items) {
            if (i.getName() != null && !i.getName().isBlank()) {
                names.add(i.getName().trim());
            }
        }
        if (names.isEmpty()) {
            return "без позиций";
        }
        StringBuilder sb = new StringBuilder();
        int used = 0;
        for (String n : names) {
            if (used >= MAX_ITEMS || (used > 0 && sb.length() + n.length() > MAX_ITEMS_LENGTH)) {
                break;
            }
            if (used > 0) {
                sb.append(", ");
            }
            sb.append(n);
            used++;
        }
        if (used < names.size()) {
            sb.append(" и ещё ").append(names.size() - used);
        }
        return sb.toString();
    }

    static String silentLine(Map<String, Object> row) {
        StringBuilder sb = new StringBuilder("- ").append(str(row.get("tradePoint"), "Точка не указана"));
        Object org = row.get("orgName");
        if (org != null && !org.toString().isBlank()) {
            sb.append(" (").append(org.toString().trim()).append(')');
        }
        Object last = row.get("lastReceiptAt");
        if (last != null) {
            try {
                sb.append(" — последний чек ").append(Instant.parse(last.toString()).atZone(SAMARA).format(DATE_TIME));
            } catch (Exception ignored) {
                // нераспознанное время не мешает отчёту
            }
        }
        if (row.get("hoursSinceReceipt") instanceof Number h) {
            sb.append(", молчит ").append(String.format(Locale.ROOT, "%.1f", h.doubleValue()).replace('.', ','))
                    .append(" ч");
        }
        String state = str(row.get("agentState"), "");
        if (!state.isEmpty() && !"ONLINE".equals(state)) {
            sb.append("; агент: ").append(str(row.get("agentSummary"), SilentPointsService.stateRu(state)));
        }
        return sb.toString();
    }

    private static String str(Object o, String fallback) {
        return o == null || o.toString().isBlank() ? fallback : o.toString().trim();
    }

    /** Уже отправлен за этот день? */
    public boolean alreadySent(LocalDate day) {
        return day.toString().equals(settings.get(LAST_SENT_KEY, ""));
    }

    /**
     * Отправить отчёт за день в общий чат супервайзеров.
     * {@code force=false} — не слать повторно, если за этот день уже отправлено.
     */
    public synchronized Result sendForDay(LocalDate day, boolean force) {
        if (!notifier.matrixEnabled()) {
            return Result.DISABLED;
        }
        if (!force && alreadySent(day)) {
            return Result.DUPLICATE;
        }
        String text = buildText(day);
        if (!notifier.sendCommon(text)) {
            log.warn("Matrix: отчёт по возвратам за {} не отправлен", day);
            return Result.FAILED;
        }
        settings.update(Map.of(LAST_SENT_KEY, day.toString()));
        log.info("Matrix: отчёт по возвратам и молчащим точкам за {} отправлен в общий чат", day);
        return Result.SENT;
    }

    /** Вызов из планировщика: день по Europe/Samara, без повторов. */
    public Result sendScheduled(LocalDate day) {
        return sendForDay(day, false);
    }

    /** Для ручного запуска/предпросмотра. */
    public Map<String, Object> describe(LocalDate day) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("day", day.toString());
        m.put("alreadySent", alreadySent(day));
        m.put("text", buildText(day));
        return m;
    }
}
