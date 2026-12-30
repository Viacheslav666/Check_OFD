package ru.ofd.agent.collect;

import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import ru.ofd.agent.config.AgentProperties;
import ru.ofd.agent.config.OfdProperties;
import ru.ofd.agent.ofd.OfdApiClient;
import ru.ofd.agent.ofd.OfdNetworkException;
import ru.ofd.agent.ofd.OfdRateLimitException;
import ru.ofd.agent.ofd.RateLimitEvents;
import ru.ofd.agent.orgs.OrgNameService;
import ru.ofd.agent.store.AgentStore;
import ru.ofd.marking.contract.AgentStatusDto;
import ru.ofd.marking.contract.OfdLag;
import ru.ofd.marking.contract.OfdTime;
import ru.ofd.marking.contract.AgentKktDto;
import ru.ofd.marking.ofd.dto.OfdKktDto;
import ru.ofd.marking.ofd.dto.OfdKktErrorSummaryDto;
import ru.ofd.marking.ofd.dto.OfdReceiptDto;
import ru.ofd.marking.ofd.dto.OfdReceiptErrorDto;

/**
 * Сбор чеков из ОФД.ру: по каждой организации (ИНН) — список ККТ, по каждой ККТ — окна не длиннее
 * max-window-days (30), первичная загрузка на max-depth-days (90) назад, далее инкрементально
 * с перекрытием 1 час. Лимит ОФД 1 запрос / 2 с соблюдается в клиенте ОФД.
 *
 * <p>Запуск идёт в отдельном потоке. Сторож прерывает его по max-run-seconds и снимает признак
 * «сбор идёт», поэтому следующий тик cron стартует даже если предыдущий вызов завис.
 * Ошибка окна не сдвигает lastSuccessTo: следующий успешный запуск повторяет его с перекрытием
 * и забирает чеки, пропущенные за время сбоя.
 */
@Service
public class CollectorService {

    private static final Logger log = LoggerFactory.getLogger(CollectorService.class);
    public static final String VERSION = "2.5.0";
    public static final String STATUS_IDLE = "IDLE";
    public static final String STATUS_RUNNING = "RUNNING";
    public static final String STATUS_SUCCESS = "SUCCESS";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_ABORTED = "ABORTED";
    public static final String STATUS_RATE_LIMITED = "RATE_LIMITED";

    private final OfdApiClient ofd;
    private final OfdProperties ofdProps;
    private final AgentProperties agentProps;
    private final AgentStore store;
    private final OrgNameService orgNames;
    private final AdaptiveCollectSchedule schedule;
    private final RateLimitEvents rateLimits;

    private final Object runLock = new Object();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicLong runSeq = new AtomicLong();
    private final AtomicLong activeRunId = new AtomicLong();
    private final AtomicReference<Thread> activeThread = new AtomicReference<>();
    private final ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "ofd-collect-watchdog");
        t.setDaemon(true);
        return t;
    });

    private final AtomicReference<Instant> lastStartedAt = new AtomicReference<>();
    private final AtomicReference<Instant> lastFinishedAt = new AtomicReference<>();
    private final AtomicReference<Instant> lastSuccessAt = new AtomicReference<>();
    private final AtomicReference<String> lastError = new AtomicReference<>();
    private final AtomicReference<String> lastRunStatus = new AtomicReference<>(STATUS_IDLE);
    private final AtomicLong lastInserted = new AtomicLong();

    public CollectorService(OfdApiClient ofd, OfdProperties ofdProps, AgentProperties agentProps, AgentStore store,
                            OrgNameService orgNames, AdaptiveCollectSchedule schedule, RateLimitEvents rateLimits) {
        this.ofd = ofd;
        this.ofdProps = ofdProps;
        this.agentProps = agentProps;
        this.store = store;
        this.orgNames = orgNames;
        this.schedule = schedule;
        this.rateLimits = rateLimits;
    }

    public boolean isRunning() {
        return running.get();
    }

    /** Запуск в фоне; false — сбор уже идёт. */
    public boolean startAsync() {
        Thread worker;
        synchronized (runLock) {
            if (running.get()) return false;
            long id = runSeq.incrementAndGet();
            running.set(true);
            activeRunId.set(id);
            worker = new Thread(() -> runOwned(id), "ofd-collect");
            worker.setDaemon(true);
            activeThread.set(worker);
        }
        try {
            worker.start();
        } catch (RuntimeException e) {
            releaseStuckStart();
            throw e;
        }
        return true;
    }

    public void collect() {
        long id;
        synchronized (runLock) {
            if (running.get()) return;
            id = runSeq.incrementAndGet();
            running.set(true);
            activeRunId.set(id);
            activeThread.set(Thread.currentThread());
        }
        runOwned(id);
    }

    private void releaseStuckStart() {
        synchronized (runLock) {
            running.set(false);
            activeRunId.set(0);
            activeThread.set(null);
        }
    }

    private void runOwned(long id) {
        Thread self = Thread.currentThread();
        activeThread.set(self);
        lastStartedAt.set(Instant.now());
        lastRunStatus.set(STATUS_RUNNING);
        int maxRun = Math.max(0, ofdProps.getMaxRunSeconds());
        ScheduledFuture<?> dog = maxRun > 0
                ? watchdog.schedule(() -> abortRun(id, self, maxRun), maxRun, TimeUnit.SECONDS)
                : null;
        RateLimitEvents.State events = rateLimits.begin();
        StringBuilder errors = new StringBuilder();
        Flags flags = new Flags();
        long inserted = 0;
        try {
            inserted = doCollect(id, errors, flags);
            flags.saw429 = flags.saw429 || events.saw429();
            flags.gaveUp = flags.gaveUp || events.gaveUp();
        } catch (Exception e) {
            if (causedBy(e, OfdRateLimitException.class)) {
                flags.saw429 = true;
                flags.gaveUp = true;
            } else if (causedBy(e, OfdNetworkException.class) || causedBy(e, InterruptedException.class)) {
                if (causedBy(e, InterruptedException.class)) flags.aborted = true;
                else flags.network = true;
            }
            if (errors.isEmpty()) {
                errors.append(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            }
            log.error("Сбор упал: {}", e.getMessage());
        } finally {
            if (dog != null) dog.cancel(false);
            rateLimits.end();
            boolean owner;
            synchronized (runLock) {
                owner = activeRunId.get() == id;
                if (owner) {
                    finishStatus(inserted, errors, flags);
                    lastFinishedAt.set(Instant.now());
                    running.set(false);
                    activeRunId.set(0);
                    activeThread.compareAndSet(self, null);
                }
            }
            Thread.interrupted();
            if (owner) {
                boolean dataOk = errors.isEmpty() && !flags.aborted && !flags.gaveUp && !flags.network && !flags.stop;
                schedule.onRunFinished(new RunOutcome(flags.saw429, flags.gaveUp, flags.network, dataOk, flags.aborted));
            }
        }
    }

    private void abortRun(long id, Thread self, int maxRun) {
        boolean aborted;
        synchronized (runLock) {
            aborted = activeRunId.get() == id;
            if (aborted) {
                String msg = "Сбор прерван сторожем: превышена максимальная длительность " + maxRun
                        + " с. Следующий запуск по расписанию начнётся как обычно";
                log.error(msg);
                lastError.set(msg);
                lastRunStatus.set(STATUS_ABORTED);
                lastFinishedAt.set(Instant.now());
                running.set(false);
                activeRunId.set(0);
                activeThread.compareAndSet(self, null);
                self.interrupt();
            }
        }
        if (aborted) schedule.onRunFinished(RunOutcome.abortedRun());
    }

    private long doCollect(long id, StringBuilder errors, Flags flags) {
        long inserted = 0;
        Instant now = Instant.now();
        Map<String, List<OfdKktDto>> kktsByInn = new LinkedHashMap<>();
        for (String inn : ofdProps.getInns()) {
            if (stopped(id, flags)) break;
            List<OfdKktDto> kkts;
            try {
                kkts = ofd.listKkts(inn);
            } catch (Exception e) {
                if (stopOn(id, e, errors, orgNames.label(inn), flags)) break;
                log.error("{}: не удалось получить список ККТ: {}", orgNames.label(inn), e.getMessage());
                errors.append(orgNames.label(inn)).append(": ").append(e.getMessage()).append("; ");
                continue;
            }
            kktsByInn.put(inn, kkts);
            for (OfdKktDto k : kkts) {
                if (stopped(id, flags)) break;
                if (k.getKktRegId() == null || k.getKktRegId().isBlank()) continue;
                store.upsertKkt(inn, k);
                try {
                    inserted += collectKkt(inn, k.getKktRegId(), now);
                } catch (Exception e) {
                    String where = orgNames.label(inn) + ", ККТ " + k.getKktRegId();
                    if (stopOn(id, e, errors, where, flags)) break;
                    log.error("{}: ошибка сбора: {}", where, e.getMessage());
                    errors.append(where).append(": ").append(e.getMessage()).append("; ");
                }
            }
            if (flags.stop) break;
        }
        if (!flags.stop && stillOwner(id)) {
            orgNames.lookupMissing(kktsByInn);
            if (stopped(id, flags)) return inserted;
            collectFnsErrors(id, kktsByInn, now, flags);
            if (stopped(id, flags)) return inserted;
            int purged = store.purgeOlderThan(now.minus(agentProps.getRetentionDays(), ChronoUnit.DAYS));
            if (purged > 0) {
                log.info("Удалено {} чеков старше {} дней", purged, agentProps.getRetentionDays());
            }
        }
        return inserted;
    }

    private boolean stopped(long id, Flags flags) {
        if (flags.stop) return true;
        if (!stillOwner(id) || Thread.currentThread().isInterrupted()) {
            flags.aborted = true;
            flags.stop = true;
            return true;
        }
        return false;
    }

    /** @return true — этот запуск дальше в ОФД не ходит */
    private boolean stopOn(long id, Exception error, StringBuilder errors, String where, Flags flags) {
        if (!stillOwner(id) || causedBy(error, InterruptedException.class)) {
            flags.aborted = true;
            flags.stop = true;
            return true;
        }
        if (causedBy(error, OfdRateLimitException.class)) {
            flags.saw429 = true;
            flags.gaveUp = true;
            flags.stop = true;
            log.warn("ОФД отвечает HTTP 429, сбор этого запуска остановлен и продолжится по расписанию: {}",
                    error.getMessage());
            errors.append(where).append(": ").append(error.getMessage()).append("; ");
            return true;
        }
        if (causedBy(error, OfdNetworkException.class)) {
            flags.network = true;
            flags.stop = true;
            log.warn("Сбор остановлен из-за сети; следующий запуск заберёт пропущенные чеки: {}", error.getMessage());
            errors.append(where).append(": ").append(error.getMessage()).append("; ");
            return true;
        }
        return false;
    }

    private boolean stillOwner(long id) {
        synchronized (runLock) {
            return activeRunId.get() == id;
        }
    }

    private void finishStatus(long inserted, StringBuilder errors, Flags flags) {
        lastInserted.set(inserted);
        if (flags.aborted) {
            String msg = !errors.isEmpty() ? errors.toString() : "Сбор прерван";
            lastError.set(msg);
            lastRunStatus.set(STATUS_ABORTED);
            log.info("Сбор завершён: новых чеков {}, ошибок: {}", inserted, msg);
            return;
        }
        if (flags.gaveUp) {
            lastError.set(errors.toString());
            lastRunStatus.set(STATUS_RATE_LIMITED);
            log.warn("Сбор завершён досрочно из-за HTTP 429: новых чеков {}. Запрос оставлен до следующего запуска",
                    inserted);
            return;
        }
        if (flags.network || !errors.isEmpty()) {
            String msg = !errors.isEmpty() ? errors.toString() : "Сбор завершился с ошибкой";
            lastError.set(msg);
            lastRunStatus.set(STATUS_FAILED);
            log.info("Сбор завершён: новых чеков {}, ошибок: {}", inserted, msg);
            return;
        }
        lastError.set(null);
        lastSuccessAt.set(Instant.now());
        lastRunStatus.set(STATUS_SUCCESS);
        log.info("Сбор завершён: новых чеков {}, ошибок: нет", inserted);
    }

    private long collectKkt(String inn, String rnm, Instant end) {
        AgentStore.CollectState st = store.collectState(rnm)
                .orElse(new AgentStore.CollectState(rnm, inn, null, false, null, null));
        Instant from;
        Instant depthBorder = end.minus(ofdProps.getMaxDepthDays(), ChronoUnit.DAYS);
        if (st.initialDone() && st.lastSuccessTo() != null) {
            from = st.lastSuccessTo().minus(Math.max(0, ofdProps.getOverlapHours()), ChronoUnit.HOURS);
            if (from.isBefore(depthBorder)) from = depthBorder;
        } else {
            from = depthBorder;
        }
        // Неуспешное окно не продвигает границу: следующий запуск начнёт с неё и перекроет простой.
        Instant successTo = st.lastSuccessTo();
        long inserted = 0;
        try {
            while (from.isBefore(end)) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new InterruptedException("Сбор прерван");
                }
                Instant to = from.plus(ofdProps.getMaxWindowDays(), ChronoUnit.DAYS);
                if (to.isAfter(end)) to = end;
                List<OfdReceiptDto> receipts = ofd.receiptsInfo(inn, rnm, from, to);
                if (receipts.size() > ofdProps.getTruncationWarnThreshold()) {
                    log.warn("ККТ {}: receipts-info вернул {} чеков — возможна обрезка (порог {})",
                            rnm, receipts.size(), ofdProps.getTruncationWarnThreshold());
                }
                for (OfdReceiptDto r : receipts) {
                    if (r.getUser() != null && !r.getUser().isBlank() && !orgNames.hasName(inn)) {
                        orgNames.remember(inn, r.getUser(), "receipt");
                    }
                    String rawId = r.getDocRawId() != null && !r.getDocRawId().isBlank() ? r.getDocRawId() : r.getId();
                    if (rawId == null || rawId.isBlank()) continue;
                    if (r.getKktRegNumber() == null) r.setKktRegNumber(rnm);
                    OfdTime.normalize(r, ofdProps.kktZone(inn), ofdProps.cdateZone(inn));
                    if (store.insertReceiptIfAbsent(inn, rnm, rawId, parseDocDate(r.getDocDateTime(), ofdProps.kktZone(inn)), r)) {
                        inserted++;
                    }
                }
                successTo = to;
                from = to;
            }
            store.saveCollectState(new AgentStore.CollectState(rnm, inn, successTo, true, Instant.now(), null));
        } catch (InterruptedException e) {
            store.saveCollectState(new AgentStore.CollectState(rnm, inn, successTo, st.initialDone(), Instant.now(),
                    e.getMessage()));
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (RuntimeException e) {
            store.saveCollectState(new AgentStore.CollectState(rnm, inn, successTo, st.initialDone(), Instant.now(),
                    e.getMessage()));
            throw e;
        }
        return inserted;
    }

    /** Наивный DocDateTime — местное время кассы. Явное смещение или Z не сдвигается второй раз. */
    public static Instant parseDocDate(String v) {
        return parseDocDate(v, OfdTime.KKT_ZONE);
    }

    public static Instant parseDocDate(String v, ZoneId kktZone) {
        return OfdTime.parse(v, kktZone);
    }

    public AgentStatusDto status() {
        boolean busy = running.get();
        return new AgentStatusDto(
                agentProps.getName(),
                store.instanceId(),
                VERSION,
                ofdProps.getMode().name(),
                ofdProps.getApiKey() != null && !ofdProps.getApiKey().isBlank(),
                ofdProps.getInns(),
                store.kktCount(),
                store.receiptCount(),
                store.maxSeq(),
                busy,
                lastStartedAt.get(),
                lastFinishedAt.get(),
                lastSuccessAt.get(),
                lastError.get(),
                lastInserted.get(),
                store.collectedUpTo(),
                Instant.now(),
                OfdLag.median(store.lagSecondsSince(Instant.now().minus(1, ChronoUnit.DAYS))),
                OfdLag.p95(store.lagSecondsSince(Instant.now().minus(1, ChronoUnit.DAYS))),
                agentId(),
                orgNames.orgs(),
                busy ? STATUS_RUNNING : lastRunStatus.get(),
                schedule.nextRunAt(Instant.now()),
                OfdTime.TIME_MODEL);
    }

    /** Постоянный ID: agent.id из agent.yml, а если его нет — ID локальной БД. */
    public String agentId() {
        String id = agentProps.getId();
        return id == null || id.isBlank() ? store.instanceId() : id.trim();
    }

    @PreDestroy
    void shutdownWatchdog() {
        watchdog.shutdownNow();
    }

    private static boolean causedBy(Throwable error, Class<? extends Throwable> type) {
        Throwable current = error;
        while (current != null) {
            if (type.isInstance(current)) return true;
            current = current.getCause();
        }
        return false;
    }

    private static final class Flags {
        private boolean saw429;
        private boolean gaveUp;
        private boolean network;
        private boolean aborted;
        private boolean stop;
    }

    /**
     * Сбор ошибок ФНС за период (разделы 5.1 и 5.2 API ОФД.ру).
     * Работает суточными окнами (лимит API ОФД — не более 24 ч); ошибки сбора логируются,
     * но не срывают основной сбор чеков.
     */
    private void collectFnsErrors(long id, Map<String, List<OfdKktDto>> kktsByInn, Instant now, Flags flags) {
        Map<String, String> innByRnm = new HashMap<>();
        Map<String, OfdKktDto> kktByRnm = new HashMap<>();
        for (Map.Entry<String, List<OfdKktDto>> e : kktsByInn.entrySet()) {
            for (OfdKktDto k : e.getValue()) {
                if (k.getKktRegId() != null && !k.getKktRegId().isBlank()) {
                    String rnm = k.getKktRegId().trim();
                    innByRnm.put(rnm, e.getKey());
                    kktByRnm.put(rnm, k);
                }
            }
        }
        for (AgentKktDto stored : store.kkts()) {
            if (stored.kkt() != null && stored.kkt().getKktRegId() != null) {
                String rnm = stored.kkt().getKktRegId().trim();
                innByRnm.putIfAbsent(rnm, stored.inn());
                kktByRnm.putIfAbsent(rnm, stored.kkt());
            }
        }
        String fallbackInn = ofdProps.getInns().isEmpty() ? "" : ofdProps.getInns().get(0);
        ZoneId zone = ofdProps.kktZone(fallbackInn.isEmpty() ? null : fallbackInn);

        Instant lastChecked = store.lastFnsErrorCheckedTo();
        LocalDate today = now.atZone(zone).toLocalDate();
        LocalDate startDay;
        if (lastChecked == null) {
            startDay = today.minusDays(Math.max(1, ofdProps.getErrorBackfillDays()) - 1L);
        } else {
            Instant withOverlap = lastChecked.minus(ofdProps.getErrorOverlapHours(), ChronoUnit.HOURS);
            LocalDate overlapDay = withOverlap.atZone(zone).toLocalDate();
            startDay = overlapDay.isBefore(today) ? overlapDay : today;
        }

        int saved = 0;
        for (LocalDate day = startDay; !day.isAfter(today); day = day.plusDays(1)) {
            if (stopped(id, flags)) return;
            Instant winFrom = day.atStartOfDay(zone).toInstant();
            Instant dayEnd = day.plusDays(1).atStartOfDay(zone).minusSeconds(1).toInstant();
            Instant winTo = dayEnd.isAfter(now) ? now : dayEnd;
            if (!winTo.isAfter(winFrom)) {
                winTo = winFrom.plusSeconds(1);
            }
            List<OfdKktErrorSummaryDto> summaries;
            try {
                summaries = ofd.kktsErrors(winFrom, winTo);
            } catch (Exception e) {
                log.warn("Ошибки ФНС ({}): не удалось опросить /kkts/errors: {}", day, e.getMessage());
                return;
            }
            for (OfdKktErrorSummaryDto s : summaries) {
                if (stopped(id, flags)) return;
                if (s == null || s.getRegNumber() == null || s.getRegNumber().isBlank()) continue;
                String rnm = s.getRegNumber().trim();
                String inn = innByRnm.getOrDefault(rnm, fallbackInn);
                OfdKktDto knownKkt = kktByRnm.get(rnm);
                ZoneId kktZone = ofdProps.kktZone(inn.isEmpty() ? null : inn);
                ZoneId cdateZone = ofdProps.cdateZone(inn.isEmpty() ? null : inn);
                String zn = firstNonBlank(s.getZnNumber(), knownKkt == null ? null : knownKkt.getSerialNumber());
                String defaultFn = knownKkt == null ? null : knownKkt.getFnNumber();
                String address = firstNonBlank(s.getAddress(), knownKkt == null ? null : knownKkt.getFiscalAddress());

                Set<String> detailedCodes = new HashSet<>();
                try {
                    List<OfdReceiptErrorDto> recs = ofd.receiptErrors(rnm, winFrom, winTo);
                    for (OfdReceiptErrorDto rec : recs) {
                        if (rec == null || rec.getErrors() == null) continue;
                        String fn = firstNonBlank(rec.getFnNumber(), defaultFn);
                        Long docNum = parseLongOrNull(rec.getDocNumber());
                        Instant docDt = OfdTime.parse(rec.getDocDate(), kktZone);
                        Instant ofdDt = OfdTime.parse(rec.getOfdDate(), cdateZone);
                        for (OfdReceiptErrorDto.ErrorItem err : rec.getErrors()) {
                            if (err == null || err.getCode() == null || err.getCode().isBlank()) continue;
                            String code = err.getCode().trim();
                            detailedCodes.add(code);
                            String dedupKey = "R:" + rnm + ":" + (fn == null ? "" : fn) + ":"
                                    + (docNum == null ? (rec.getDocDate() == null ? "" : rec.getDocDate()) : docNum)
                                    + ":" + code;
                            if (store.saveFnsError(dedupKey, inn, rnm, zn, fn, docNum, docDt, ofdDt,
                                    code, err.getName(), err.getDescription(), err.getSolution(), 1, address)) {
                                saved++;
                            }
                        }
                    }
                } catch (Exception e) {
                    log.warn("Ошибки ФНС (ККТ {}, {}): не удалось получить детали чеков: {}", rnm, day, e.getMessage());
                }

                // Если /receipts/errors не вернул чеки за этот день (например, чек пробит раньше, а ошибка ФНС пришла сегодня) —
                // сохраняем сводную запись из /kkts/errors, чтобы ошибка не потерялась.
                if (s.getErrors() != null) {
                    Instant fallbackDt = OfdTime.parse(s.getLastReceiptDate(), kktZone);
                    if (fallbackDt == null) fallbackDt = winTo;
                    for (OfdKktErrorSummaryDto.ErrorCount ec : s.getErrors()) {
                        if (ec == null || ec.getCode() == null || ec.getCode().isBlank() || ec.getCount() <= 0) continue;
                        String code = ec.getCode().trim();
                        if (detailedCodes.contains(code)) continue;
                        String desc = (s.getLastError() != null && code.equals(s.getLastError().getCode()))
                                ? s.getLastError().getDescription() : null;
                        String dedupKey = "K:" + rnm + ":" + day + ":" + code;
                        if (store.saveFnsError(dedupKey, inn, rnm, zn, defaultFn, null, fallbackDt, winTo,
                                code, desc, desc, null, ec.getCount(), address)) {
                            saved++;
                        }
                    }
                }
            }
            store.saveFnsErrorCheckedTo(winTo);
        }
        if (saved > 0) {
            log.info("Сбор ошибок ФНС: сохранено/обновлено {} записей", saved);
        }
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) return a.trim();
        return b == null || b.isBlank() ? null : b.trim();
    }

    private static Long parseLongOrNull(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
