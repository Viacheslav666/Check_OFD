package ru.ofd.marking.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ru.ofd.marking.contract.AgentFnsErrorDto;
import ru.ofd.marking.domain.entity.FnsReceiptError;
import ru.ofd.marking.domain.entity.Kkt;
import ru.ofd.marking.domain.entity.TradePoint;
import ru.ofd.marking.domain.repo.FnsReceiptErrorRepository;
import ru.ofd.marking.domain.repo.KktRepository;
import ru.ofd.marking.domain.repo.TradePointRepository;
import ru.ofd.marking.supervisors.SupervisorReturnsReport;

class FnsErrorServiceTest {

    FnsReceiptErrorRepository repo;
    KktRepository kktRepo;
    TradePointRepository tpRepo;
    OrgNameRegistry orgNames;
    FnsErrorService service;

    @BeforeEach
    void setUp() {
        repo = mock(FnsReceiptErrorRepository.class);
        kktRepo = mock(KktRepository.class);
        tpRepo = mock(TradePointRepository.class);
        orgNames = mock(OrgNameRegistry.class);
        when(orgNames.label("631926778162")).thenReturn("ИП Гарчев");
        service = new FnsErrorService(repo, kktRepo, tpRepo, orgNames);
    }

    @Test
    void aggregatesByKktAndErrorCodeAndFiltersByCode() {
        TradePoint tp = new TradePoint();
        tp.setId(10L);
        tp.setDisplayName("Безенчук, Пушкина 10");
        tp.setAddress("446254 Самарская обл. п.г.т Безенчук, ул. Пушкина, д. 10");

        Kkt kkt = new Kkt();
        kkt.setId(20L);
        kkt.setRegNumber("0008156712046796");
        kkt.setSerialNumber("ZN-100");
        kkt.setFnNumber("7384440901515517");
        kkt.setInn("631926778162");
        kkt.setTradePoint(tp);

        when(kktRepo.findAll()).thenReturn(List.of(kkt));
        when(tpRepo.findAllById(any())).thenReturn(List.of(tp));

        FnsReceiptError e1 = err("R:1", "631926778162", "0008156712046796", 8551L,
                Instant.parse("2026-12-30T10:59:00Z"), "405", "ККТ снята с регистрации", 1);
        FnsReceiptError e2 = err("R:2", "631926778162", "0008156712046796", 8552L,
                Instant.parse("2026-12-30T11:10:00Z"), "405", "ККТ снята с регистрации", 1);
        FnsReceiptError e3 = err("R:3", "631926778162", "0008156712046796", 8553L,
                Instant.parse("2026-12-30T11:15:00Z"), "420", "Нарушен формат тега", 1);
        when(repo.findInRange(any(), any())).thenReturn(List.of(e3, e2, e1));

        Map<String, Object> res = service.list(7, LocalDate.of(2026, 12, 24), LocalDate.of(2026, 12, 30), "405", null);
        assertThat(res.get("totalKkts")).isEqualTo(1);
        assertThat(res.get("totalReceipts")).isEqualTo(2);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> kkts = (List<Map<String, Object>>) res.get("kkts");
        assertThat(kkts).hasSize(1);
        assertThat(kkts.get(0).get("tradePoint")).isEqualTo("Безенчук, Пушкина 10");
        assertThat(kkts.get(0).get("orgName")).isEqualTo("ИП Гарчев");
        assertThat(kkts.get(0).get("errorCode")).isEqualTo("405");
        assertThat(kkts.get(0).get("receiptCount")).isEqualTo(2);
        assertThat(kkts.get(0).get("firstErrorAt")).isEqualTo("2026-12-30T10:59:00Z");
        assertThat(kkts.get(0).get("lastErrorAt")).isEqualTo("2026-12-30T11:10:00Z");
    }

    @Test
    void ingestUpdatesExistingCountOnlyWhenHigher() {
        FnsReceiptError existing = err("K:0008156712046796:2026-12-30:405", "631926778162", "0008156712046796",
                null, Instant.parse("2026-12-30T10:00:00Z"), "405", "ККТ снята с регистрации", 2);
        when(repo.findByDedupKey(existing.getDedupKey())).thenReturn(Optional.of(existing));

        AgentFnsErrorDto same = new AgentFnsErrorDto(1, existing.getDedupKey(), "631926778162",
                "0008156712046796", null, null, null, Instant.now(), Instant.now(),
                "405", "ККТ снята с регистрации", null, null, 2, null, Instant.now());
        assertThat(service.ingest(same, null, 1L)).isFalse();

        AgentFnsErrorDto bigger = new AgentFnsErrorDto(2, existing.getDedupKey(), "631926778162",
                "0008156712046796", null, null, null, Instant.now(), Instant.now(),
                "405", "ККТ снята с регистрации", null, null, 5, null, Instant.now());
        assertThat(service.ingest(bigger, null, 1L)).isTrue();
        assertThat(existing.getErrorCount()).isEqualTo(5);
        verify(repo).save(existing);
    }

    @Test
    void dailyReportIncludesFnsErrorsSectionAndOmitsWhenEmpty() {
        LocalDate day = LocalDate.of(2026, 12, 30);
        String without = SupervisorReturnsReport.format(day, List.of(), List.of());
        assertThat(without).doesNotContain("ККТ с ошибками ФНС");

        FnsErrorService.KktErrorRow row = new FnsErrorService.KktErrorRow(
                "631926778162", "ИП Гарчев", 10L, "Безенчук, Пушкина 10", "ул. Пушкина 10",
                "0008156712046796", "ZN1", "7384440901515517",
                "405", "ККТ снята с регистрации", null, null, 3,
                Instant.parse("2026-12-30T10:59:00Z"), Instant.parse("2026-12-30T11:59:00Z"), List.of(8551L));

        String with = SupervisorReturnsReport.format(day, List.of(), List.of(), List.of(row));
        assertThat(with).contains("ККТ с ошибками ФНС за 30.12.2026: 1");
        assertThat(with).contains("- Безенчук, Пушкина 10 (ИП Гарчев), ККТ 0008156712046796 — ошибка 405 (ККТ снята с регистрации): 3 чека");
    }

    private static FnsReceiptError err(String key, String inn, String rnm, Long docNo, Instant dt,
                                       String code, String name, int count) {
        FnsReceiptError e = new FnsReceiptError();
        e.setDedupKey(key);
        e.setInn(inn);
        e.setKktRegNumber(rnm);
        e.setDocNumber(docNo);
        e.setDocDateTime(dt);
        e.setErrorCode(code);
        e.setErrorName(name);
        e.setErrorCount(count);
        e.setCollectedAt(dt);
        return e;
    }
}
