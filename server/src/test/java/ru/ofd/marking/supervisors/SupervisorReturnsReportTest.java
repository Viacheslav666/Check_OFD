package ru.ofd.marking.supervisors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import ru.ofd.marking.domain.entity.Receipt;
import ru.ofd.marking.domain.entity.ReceiptItem;
import ru.ofd.marking.domain.entity.TradePoint;
import ru.ofd.marking.domain.repo.ReceiptRepository;
import ru.ofd.marking.service.SettingsService;
import ru.ofd.marking.service.SilentPointsService;

class SupervisorReturnsReportTest {

    static final ZoneId SAMARA = ZoneId.of("Europe/Samara");
    static final LocalDate DAY = LocalDate.of(2026, 12, 28);

    ReceiptRepository receipts;
    SilentPointsService silent;
    SupervisorNotifier notifier;
    SettingsService settings;
    SupervisorReturnsReport report;
    Map<String, String> store;

    @BeforeEach
    void setUp() {
        receipts = mock(ReceiptRepository.class);
        silent = mock(SilentPointsService.class);
        notifier = mock(SupervisorNotifier.class);
        settings = mock(SettingsService.class);
        store = new HashMap<>();
        when(settings.get(anyString(), anyString())).thenAnswer(inv -> {
            String v = store.get(inv.<String>getArgument(0));
            return v == null ? inv.<String>getArgument(1) : v;
        });
        when(settings.update(any())).thenAnswer(inv -> {
            Map<String, String> patch = inv.getArgument(0);
            store.putAll(patch);
            return store;
        });
        when(notifier.matrixEnabled()).thenReturn(true);
        when(notifier.sendCommon(anyString())).thenReturn(true);
        when(silent.list(anyInt(), anyInt(), any())).thenReturn(silentResult(List.of()));
        when(receipts.findWithItemsBetween(any(), any())).thenReturn(List.of());
        report = new SupervisorReturnsReport(receipts, silent, notifier, settings);
    }

    static Instant samara(int h, int m) {
        return DAY.atTime(h, m).atZone(SAMARA).toInstant();
    }

    static TradePoint point(String name) {
        TradePoint tp = new TradePoint();
        tp.setDisplayName(name);
        return tp;
    }

    static Receipt receipt(long id, String point, String op, Instant when, Integer receiptNo, Long docNo, String... items) {
        Receipt r = new Receipt();
        r.setId(id);
        r.setTradePoint(point(point));
        r.setOperationType(op);
        r.setDocDateTime(when);
        r.setReceiptNumber(receiptNo);
        r.setDocNumber(docNo);
        int line = 1;
        for (String n : items) {
            ReceiptItem i = new ReceiptItem();
            i.setLineNo(line++);
            i.setName(n);
            r.addItem(i);
        }
        return r;
    }

    static Map<String, Object> silentResult(List<Map<String, Object>> rows) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("silent", rows);
        m.put("silentCount", rows.size());
        return m;
    }

    static Map<String, Object> silentRow(String point, String org, Instant last, double hours, String state, String summary) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("tradePoint", point);
        m.put("orgName", org);
        m.put("lastReceiptAt", last == null ? null : last.toString());
        m.put("hoursSinceReceipt", hours);
        m.put("agentState", state);
        m.put("agentSummary", summary);
        return m;
    }

    @Test
    void incomeReturnsAreDetected() {
        for (String op : List.of("IncomeReturn", "RefundIncome", "2", "возврат прихода", "Возврат прихода",
                "RETURN", "refund", "ReturnIncome", "income_return")) {
            assertThat(SupervisorReturnsReport.isIncomeReturn(op)).as(op).isTrue();
        }
    }

    @Test
    void incomeAndExpenseReturnsAreExcluded() {
        for (String op : List.of("Income", "1", "Expense", "3", "расход", "4", "ReturnExpense", "RefundExpense",
                "ExpenseReturn", "возврат расхода", "Возврат расхода", "", "   ")) {
            assertThat(SupervisorReturnsReport.isIncomeReturn(op)).as(op).isFalse();
        }
        assertThat(SupervisorReturnsReport.isIncomeReturn(null)).isFalse();
    }

    @Test
    void messageListsReturnsSortedByPointAndTimeAndSilentPoints() {
        List<Receipt> all = new ArrayList<>(List.of(
                receipt(1, "Точка Б", "RefundIncome", samara(18, 40), 88, 5001L, "Пиво Жигулёвское", "Сухарики"),
                receipt(2, "Точка А", "IncomeReturn", samara(14, 5), 15, 4001L, "Чипсы"),
                receipt(3, "Точка А", "2", samara(9, 7), null, 4000L, "Вода"),
                receipt(4, "Точка А", "Income", samara(10, 0), 16, 4002L, "Хлеб"),
                receipt(5, "Точка В", "RefundExpense", samara(11, 0), 17, 4003L, "Сок"),
                receipt(6, "Точка В", "4", samara(12, 0), 18, 4004L, "Сок")));
        when(receipts.findWithItemsBetween(any(), any())).thenReturn(all);
        when(silent.list(anyInt(), anyInt(), any())).thenReturn(silentResult(List.of(
                silentRow("Точка Г", "ИП Гарчев", samara(6, 12).minusSeconds(86400), 31.9, "OFFLINE", "Агент Гарчев: не в сети"),
                silentRow("Точка Д", "", samara(8, 0), 15.0, "ONLINE", "Агент: в сети"))));

        String text = report.buildText(DAY);
        System.out.println("=== SAMPLE ===\n" + text + "\n=== END ===");

        assertThat(text).startsWith("Возвраты за 28.12.2026: 3\n");
        String[] lines = text.split("\n");
        assertThat(lines[1]).isEqualTo("Точка А сделал возврат Вода, чек № 4000, 09:07, 28.12.2026");
        assertThat(lines[2]).isEqualTo("Точка А сделал возврат Чипсы, чек № 15, 14:05, 28.12.2026");
        assertThat(lines[3]).isEqualTo("Точка Б сделал возврат Пиво Жигулёвское, Сухарики, чек № 88, 18:40, 28.12.2026");
        assertThat(text).doesNotContain("Хлеб").doesNotContain("Сок");
        assertThat(text).contains("\n\nТочки без отправки чеков в ОФД (молчат дольше 12 ч): 2\n");
        assertThat(text).contains("- Точка Г (ИП Гарчев) — последний чек 27.12.2026 06:12, молчит 31,9 ч; агент: Агент Гарчев: не в сети");
        assertThat(text).contains("- Точка Д — последний чек 28.12.2026 08:00, молчит 15,0 ч");
        assertThat(text).doesNotContain("Точка Д — последний чек 28.12.2026 08:00, молчит 15,0 ч; агент");
        verify(silent).list(12, 30, null);
        // сутки по Самаре: 28.12 00:00 +04 = 27.12 20:00 UTC
        verify(receipts).findWithItemsBetween(Instant.parse("2026-12-27T20:00:00Z"), Instant.parse("2026-12-28T20:00:00Z"));
    }

    @Test
    void manyItemsAreTruncatedCleanly() {
        Receipt r = receipt(1, "Точка А", "IncomeReturn", samara(12, 0), 5, 5L,
                "П1", "П2", "П3", "П4", "П5", "П6", "П7");
        assertThat(SupervisorReturnsReport.itemsText(r)).isEqualTo("П1, П2, П3, П4, П5 и ещё 2");
        Receipt empty = receipt(2, "Точка А", "IncomeReturn", samara(12, 0), 6, 6L);
        assertThat(SupervisorReturnsReport.itemsText(empty)).isEqualTo("без позиций");
    }

    @Test
    void emptyReturnsAndEmptySilentPoints() {
        String text = report.buildText(DAY);
        assertThat(text).isEqualTo("Возвраты за 28.12.2026: 0\n\nТочки без отправки чеков в ОФД\n"
                + "Все активные точки отправляют чеки в ОФД.");
    }

    @Test
    void sendsOncePerDayToCommonChat() {
        assertThat(report.sendScheduled(DAY)).isEqualTo(SupervisorReturnsReport.Result.SENT);
        assertThat(report.sendScheduled(DAY)).isEqualTo(SupervisorReturnsReport.Result.DUPLICATE);
        assertThat(report.sendForDay(DAY, false)).isEqualTo(SupervisorReturnsReport.Result.DUPLICATE);
        ArgumentCaptor<String> sent = ArgumentCaptor.forClass(String.class);
        verify(notifier, times(1)).sendCommon(sent.capture());
        assertThat(sent.getValue()).startsWith("Возвраты за 28.12.2026: 0");
        assertThat(store.get(SupervisorReturnsReport.LAST_SENT_KEY)).isEqualTo("2026-12-28");

        // следующий день — снова отправляется
        assertThat(report.sendScheduled(DAY.plusDays(1))).isEqualTo(SupervisorReturnsReport.Result.SENT);
        verify(notifier, times(2)).sendCommon(anyString());

        // принудительная повторная отправка
        assertThat(report.sendForDay(DAY.plusDays(1), true)).isEqualTo(SupervisorReturnsReport.Result.SENT);
        verify(notifier, times(3)).sendCommon(anyString());
    }

    @Test
    void failedSendIsNotMarkedAndRetried() {
        when(notifier.sendCommon(anyString())).thenReturn(false);
        assertThat(report.sendScheduled(DAY)).isEqualTo(SupervisorReturnsReport.Result.FAILED);
        assertThat(store).doesNotContainKey(SupervisorReturnsReport.LAST_SENT_KEY);
        when(notifier.sendCommon(anyString())).thenReturn(true);
        assertThat(report.sendScheduled(DAY)).isEqualTo(SupervisorReturnsReport.Result.SENT);
    }

    @Test
    void disabledMatrixSendsNothing() {
        when(notifier.matrixEnabled()).thenReturn(false);
        assertThat(report.sendScheduled(DAY)).isEqualTo(SupervisorReturnsReport.Result.DISABLED);
        verify(notifier, never()).sendCommon(anyString());
    }
}
