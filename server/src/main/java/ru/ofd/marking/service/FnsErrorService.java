package ru.ofd.marking.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.ofd.marking.contract.AgentFnsErrorDto;
import ru.ofd.marking.domain.entity.FnsReceiptError;
import ru.ofd.marking.domain.entity.Kkt;
import ru.ofd.marking.domain.entity.TradePoint;
import ru.ofd.marking.domain.repo.FnsReceiptErrorRepository;
import ru.ofd.marking.domain.repo.KktRepository;
import ru.ofd.marking.domain.repo.TradePointRepository;

/**
 * Приём, хранение и агрегация ошибок приёма чеков ФНС по ККТ.
 */
@Service
public class FnsErrorService {

    public static final ZoneId SAMARA = ZoneId.of("Europe/Samara");
    public static final int DEFAULT_DAYS = 7;
    public static final int MAX_DAYS = 365;
    private static final int MAX_RECENT_RECEIPTS = 100;
    private static final int MAX_SAMPLE_DOCS = 5;

    private final FnsReceiptErrorRepository repo;
    private final KktRepository kktRepo;
    private final TradePointRepository tradePointRepo;
    private final OrgNameRegistry orgNames;

    public FnsErrorService(FnsReceiptErrorRepository repo, KktRepository kktRepo,
                           TradePointRepository tradePointRepo, OrgNameRegistry orgNames) {
        this.repo = repo;
        this.kktRepo = kktRepo;
        this.tradePointRepo = tradePointRepo;
        this.orgNames = orgNames;
    }

    /** Агрегированная строка по паре (ККТ, код ошибки) — для вкладки UI и ежедневного отчёта Matrix. */
    public record KktErrorRow(
            String inn,
            String orgName,
            Long tradePointId,
            String tradePoint,
            String address,
            String kktRegNumber,
            String znNumber,
            String fnNumber,
            String errorCode,
            String errorName,
            String errorDescription,
            String errorSolution,
            int receiptCount,
            Instant firstErrorAt,
            Instant lastErrorAt,
            List<Long> sampleDocNumbers
    ) {}

    /** Запись об ошибке ФНС от агента (идемпотентный upsert по dedupKey). */
    @Transactional
    public boolean ingest(AgentFnsErrorDto dto, Kkt kkt, Long agentId) {
        if (dto == null || dto.dedupKey() == null || dto.dedupKey().isBlank()
                || dto.kktRegNumber() == null || dto.kktRegNumber().isBlank()
                || dto.errorCode() == null || dto.errorCode().isBlank()) {
            return false;
        }
        int cnt = Math.max(1, dto.errorCount());
        FnsReceiptError existing = repo.findByDedupKey(dto.dedupKey()).orElse(null);
        if (existing != null) {
            boolean changed = false;
            if (cnt > existing.getErrorCount()) {
                existing.setErrorCount(cnt);
                changed = true;
            }
            if (existing.getErrorName() == null && dto.errorName() != null) {
                existing.setErrorName(dto.errorName());
                changed = true;
            }
            if (existing.getErrorDescription() == null && dto.errorDescription() != null) {
                existing.setErrorDescription(dto.errorDescription());
                changed = true;
            }
            if (existing.getKktId() == null && kkt != null) {
                existing.setKktId(kkt.getId());
                if (kkt.getTradePoint() != null) {
                    existing.setTradePointId(kkt.getTradePoint().getId());
                }
                changed = true;
            }
            if (changed) {
                existing.setCollectedAt(dto.collectedAt() != null ? dto.collectedAt() : Instant.now());
                repo.save(existing);
            }
            return changed;
        }

        FnsReceiptError entity = new FnsReceiptError();
        entity.setAgentId(agentId);
        entity.setDedupKey(dto.dedupKey());
        String inn = firstNonBlank(dto.inn(), kkt == null ? null : kkt.getInn());
        entity.setInn(inn == null ? "" : inn);
        entity.setKktRegNumber(dto.kktRegNumber().trim());
        if (kkt != null) {
            entity.setKktId(kkt.getId());
            if (kkt.getTradePoint() != null) {
                entity.setTradePointId(kkt.getTradePoint().getId());
            }
        }
        entity.setZnNumber(firstNonBlank(dto.znNumber(), kkt == null ? null : kkt.getSerialNumber()));
        entity.setFnNumber(firstNonBlank(dto.fnNumber(), kkt == null ? null : kkt.getFnNumber()));
        entity.setDocNumber(dto.docNumber());
        entity.setDocDateTime(dto.docDateTime());
        entity.setOfdDateTime(dto.ofdDateTime());
        entity.setErrorCode(dto.errorCode().trim());
        entity.setErrorName(dto.errorName());
        entity.setErrorDescription(dto.errorDescription());
        entity.setErrorSolution(dto.errorSolution());
        entity.setErrorCount(cnt);
        entity.setAddress(dto.address());
        entity.setCollectedAt(dto.collectedAt() != null ? dto.collectedAt() : Instant.now());
        repo.save(entity);
        return true;
    }

    /** Данные для вкладки «ККТ с ошибками» и REST API /api/fns-errors. */
    @Transactional(readOnly = true)
    public Map<String, Object> list(Integer days, LocalDate fromDate, LocalDate toDate, String code, String inn) {
        int daysVal = days == null || days < 1 ? DEFAULT_DAYS : Math.min(days, MAX_DAYS);
        LocalDate today = LocalDate.now(SAMARA);
        LocalDate effectiveTo = toDate != null ? toDate : today;
        LocalDate effectiveFrom = fromDate != null ? fromDate : effectiveTo.minusDays(daysVal - 1L);
        if (effectiveFrom.isAfter(effectiveTo)) {
            effectiveFrom = effectiveTo;
        }
        Instant from = effectiveFrom.atStartOfDay(SAMARA).toInstant();
        Instant to = effectiveTo.plusDays(1).atStartOfDay(SAMARA).toInstant();

        String codeFilter = code == null ? "" : code.trim();
        String innFilter = inn == null ? "" : inn.trim();

        List<FnsReceiptError> allInPeriod = repo.findInRange(from, to);

        // Справочники доступных кодов и юрлиц за период (до фильтрации по code/inn).
        Map<String, String> codeNames = new LinkedHashMap<>();
        Map<String, String> inns = new LinkedHashMap<>();
        for (FnsReceiptError e : allInPeriod) {
            String c = e.getErrorCode();
            if (c != null && !c.isBlank()) {
                codeNames.putIfAbsent(c, firstNonBlank(e.getErrorName(), e.getErrorDescription()));
            }
            if (e.getInn() != null && !e.getInn().isBlank()) {
                inns.putIfAbsent(e.getInn(), orgNames.label(e.getInn()));
            }
        }

        List<FnsReceiptError> filtered = new ArrayList<>();
        for (FnsReceiptError e : allInPeriod) {
            if (!codeFilter.isEmpty() && !codeFilter.equalsIgnoreCase(e.getErrorCode())) continue;
            if (!innFilter.isEmpty() && !innFilter.equals(e.getInn())) continue;
            filtered.add(e);
        }

        List<KktErrorRow> rows = aggregate(filtered);
        Set<String> distinctKkts = new HashSet<>();
        int totalReceipts = 0;
        for (KktErrorRow r : rows) {
            distinctKkts.add(r.kktRegNumber());
            totalReceipts += r.receiptCount();
        }

        List<Map<String, Object>> kktMaps = new ArrayList<>(rows.size());
        for (KktErrorRow r : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("inn", r.inn());
            m.put("orgName", r.orgName());
            m.put("tradePointId", r.tradePointId());
            m.put("tradePoint", r.tradePoint());
            m.put("address", r.address());
            m.put("kktRegNumber", r.kktRegNumber());
            m.put("znNumber", r.znNumber());
            m.put("fnNumber", r.fnNumber());
            m.put("errorCode", r.errorCode());
            m.put("errorName", r.errorName());
            m.put("errorDescription", r.errorDescription());
            m.put("errorSolution", r.errorSolution());
            m.put("receiptCount", r.receiptCount());
            m.put("firstErrorAt", r.firstErrorAt() == null ? null : r.firstErrorAt().toString());
            m.put("lastErrorAt", r.lastErrorAt() == null ? null : r.lastErrorAt().toString());
            m.put("sampleDocNumbers", r.sampleDocNumbers());
            kktMaps.add(m);
        }

        List<Map<String, Object>> recent = new ArrayList<>();
        for (FnsReceiptError e : filtered) {
            if (recent.size() >= MAX_RECENT_RECEIPTS) break;
            if (e.getDocNumber() == null) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("inn", e.getInn());
            m.put("orgName", orgNames.label(e.getInn()));
            m.put("kktRegNumber", e.getKktRegNumber());
            m.put("fnNumber", e.getFnNumber());
            m.put("docNumber", e.getDocNumber());
            Instant dt = effectiveTime(e);
            m.put("docDateTime", dt == null ? null : dt.toString());
            m.put("errorCode", e.getErrorCode());
            m.put("errorName", firstNonBlank(e.getErrorName(), e.getErrorDescription()));
            recent.add(m);
        }

        List<Map<String, String>> codeList = new ArrayList<>();
        codeNames.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(en -> {
                    Map<String, String> cm = new LinkedHashMap<>();
                    cm.put("code", en.getKey());
                    cm.put("name", en.getValue() == null ? "" : en.getValue());
                    codeList.add(cm);
                });

        List<Map<String, String>> entityList = new ArrayList<>();
        inns.entrySet().stream()
                .sorted(Map.Entry.comparingByValue(String.CASE_INSENSITIVE_ORDER))
                .forEach(en -> {
                    Map<String, String> em = new LinkedHashMap<>();
                    em.put("inn", en.getKey());
                    em.put("name", en.getValue());
                    entityList.add(em);
                });

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", daysVal);
        out.put("from", effectiveFrom.toString());
        out.put("to", effectiveTo.toString());
        out.put("code", codeFilter);
        out.put("inn", innFilter);
        out.put("totalKkts", distinctKkts.size());
        out.put("totalRows", rows.size());
        out.put("totalReceipts", totalReceipts);
        out.put("codes", codeList);
        out.put("legalEntities", entityList);
        out.put("kkts", kktMaps);
        out.put("recentReceipts", recent);
        return out;
    }

    /** Агрегированные ККТ с ошибками ФНС за один календарный день (Europe/Samara) — для ежедневного отчёта Matrix. */
    @Transactional(readOnly = true)
    public List<KktErrorRow> forDay(LocalDate day) {
        Instant from = day.atStartOfDay(SAMARA).toInstant();
        Instant to = day.plusDays(1).atStartOfDay(SAMARA).toInstant();
        List<FnsReceiptError> rows = repo.findInRange(from, to);
        if (rows.isEmpty()) {
            return List.of();
        }
        List<KktErrorRow> agg = new ArrayList<>(aggregate(rows));
        agg.sort(Comparator
                .comparing((KktErrorRow r) -> r.tradePoint() == null ? "" : r.tradePoint(), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(KktErrorRow::kktRegNumber)
                .thenComparing(KktErrorRow::errorCode));
        return agg;
    }

    private List<KktErrorRow> aggregate(List<FnsReceiptError> list) {
        if (list.isEmpty()) return List.of();

        Set<Long> tpIds = new HashSet<>();
        Map<String, Kkt> kktByRnm = new HashMap<>();
        for (Kkt k : kktRepo.findAll()) {
            kktByRnm.put(k.getRegNumber(), k);
        }
        for (FnsReceiptError e : list) {
            if (e.getTradePointId() != null) tpIds.add(e.getTradePointId());
            Kkt k = kktByRnm.get(e.getKktRegNumber());
            if (k != null && k.getTradePoint() != null && k.getTradePoint().getId() != null) {
                tpIds.add(k.getTradePoint().getId());
            }
        }
        Map<Long, TradePoint> tpById = new HashMap<>();
        if (!tpIds.isEmpty()) {
            for (TradePoint tp : tradePointRepo.findAllById(tpIds)) {
                tpById.put(tp.getId(), tp);
            }
        }

        record GroupKey(String kktRegNumber, String errorCode) {}
        class Acc {
            String inn;
            Long tradePointId;
            String tradePoint;
            String address;
            String kktRegNumber;
            String znNumber;
            String fnNumber;
            String errorCode;
            String errorName;
            String errorDescription;
            String errorSolution;
            int receiptCount;
            Instant firstAt;
            Instant lastAt;
            List<Long> docs = new ArrayList<>();
        }

        Map<GroupKey, Acc> map = new LinkedHashMap<>();
        for (FnsReceiptError e : list) {
            GroupKey key = new GroupKey(e.getKktRegNumber(), e.getErrorCode());
            Acc acc = map.computeIfAbsent(key, k -> {
                Acc a = new Acc();
                a.kktRegNumber = e.getKktRegNumber();
                a.errorCode = e.getErrorCode();
                return a;
            });
            Kkt kkt = kktByRnm.get(e.getKktRegNumber());
            if (acc.inn == null || acc.inn.isBlank()) {
                acc.inn = firstNonBlank(e.getInn(), kkt == null ? null : kkt.getInn());
            }
            Long tpId = e.getTradePointId() != null ? e.getTradePointId()
                    : (kkt != null && kkt.getTradePoint() != null ? kkt.getTradePoint().getId() : null);
            if (acc.tradePointId == null && tpId != null) {
                acc.tradePointId = tpId;
                TradePoint tp = tpById.get(tpId);
                if (tp != null) {
                    acc.tradePoint = firstNonBlank(tp.getDisplayName(), tp.getAddress());
                    acc.address = firstNonBlank(tp.getAddress(), e.getAddress());
                }
            }
            if (acc.address == null) acc.address = e.getAddress();
            if (acc.znNumber == null) acc.znNumber = firstNonBlank(e.getZnNumber(), kkt == null ? null : kkt.getSerialNumber());
            if (acc.fnNumber == null) acc.fnNumber = firstNonBlank(e.getFnNumber(), kkt == null ? null : kkt.getFnNumber());
            if (acc.errorName == null) acc.errorName = e.getErrorName();
            if (acc.errorDescription == null) acc.errorDescription = e.getErrorDescription();
            if (acc.errorSolution == null) acc.errorSolution = e.getErrorSolution();

            acc.receiptCount += Math.max(1, e.getErrorCount());
            Instant dt = effectiveTime(e);
            if (dt != null) {
                if (acc.firstAt == null || dt.isBefore(acc.firstAt)) acc.firstAt = dt;
                if (acc.lastAt == null || dt.isAfter(acc.lastAt)) acc.lastAt = dt;
            }
            if (e.getDocNumber() != null && acc.docs.size() < MAX_SAMPLE_DOCS && !acc.docs.contains(e.getDocNumber())) {
                acc.docs.add(e.getDocNumber());
            }
        }

        List<KktErrorRow> out = new ArrayList<>(map.size());
        for (Acc a : map.values()) {
            String innVal = a.inn == null ? "" : a.inn;
            String orgName = innVal.isBlank() ? "" : orgNames.label(innVal);
            String tpName = firstNonBlank(a.tradePoint, a.address);
            if (tpName == null) tpName = "ККТ " + a.kktRegNumber;
            String errName = firstNonBlank(a.errorName, a.errorDescription);
            out.add(new KktErrorRow(
                    innVal,
                    orgName,
                    a.tradePointId,
                    tpName,
                    a.address,
                    a.kktRegNumber,
                    a.znNumber,
                    a.fnNumber,
                    a.errorCode,
                    errName,
                    a.errorDescription,
                    a.errorSolution,
                    a.receiptCount,
                    a.firstAt,
                    a.lastAt,
                    List.copyOf(a.docs)
            ));
        }
        out.sort(Comparator
                .comparing(KktErrorRow::lastErrorAt, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(Comparator.comparingInt(KktErrorRow::receiptCount).reversed())
                .thenComparing(KktErrorRow::kktRegNumber));
        return out;
    }

    private static Instant effectiveTime(FnsReceiptError e) {
        if (e.getDocDateTime() != null) return e.getDocDateTime();
        if (e.getOfdDateTime() != null) return e.getOfdDateTime();
        return e.getCollectedAt();
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) return a.trim();
        return b == null || b.isBlank() ? null : b.trim();
    }
}
