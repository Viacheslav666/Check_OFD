package ru.ofd.agent.config;

import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import ru.ofd.marking.contract.OfdTime;

@ConfigurationProperties(prefix = "ofd")
public class OfdProperties {

    public enum Mode { mock, live }
    public enum FilterTimeField { DOC_DATE_TIME, C_DATE_UTC }

    private Mode mode = Mode.mock;
    private String baseUrl = "https://ofd.ru";
    /** Never log this value. */
    private volatile String apiKey = "";
    private volatile String inn = "";
    /** Assumption Q4: receipts-info returns all receipts. */
    private boolean assumeReceiptsInfoAll = true;
    private FilterTimeField filterTimeField = FilterTimeField.DOC_DATE_TIME;
    private long rateLimitMs = 2000;
    private int maxWindowDays = 30;
    private int maxDepthDays = 90;
    /** Перекрытие инкрементального окна, часы. */
    private int overlapHours = 1;
    /** Если receipts-info вернул больше — предупреждение «возможна обрезка». */
    private int truncationWarnThreshold = 5000;
    private int maxRetries = 5;
    private long retryBackoffMs = 2000;
    /** Таймаут установки TCP-соединения с ОФД, секунды. */
    private int connectTimeoutSeconds = 15;
    /** Таймаут ожидания ответа ОФД, секунды. */
    private int readTimeoutSeconds = 60;
    /** Потолок ожидания по заголовку Retry-After, секунды. */
    private int retryAfterCapSeconds = 120;
    /**
     * Паузы при HTTP 429, если заголовка Retry-After нет: столько повторных попыток, затем запрос
     * оставляется до следующего запуска. Секунды через запятую.
     */
    private String rateLimitBackoffSeconds = "5,15,60";
    /** Сторож одного запуска сбора. 0 — выключен. */
    private int maxRunSeconds = 600;
    /** Досрочный повтор после сетевой ошибки. 0 — только обычное расписание. */
    private int networkRetrySeconds = 90;
    /** Сбор сразу после старта агента. */
    private boolean syncOnStartup = false;
    private Scheduler scheduler = new Scheduler();
    /** Ручные названия юрлиц (ИНН → название) — важнее названий из ОФД. Обычно пусто. */
    private volatile java.util.Map<String, String> orgNames = new java.util.LinkedHashMap<>();
    /** Местное время кассы для наивного DocDateTime и для dateFrom/dateTo. */
    private String kktZone = "Europe/Samara";
    /** Пояс наивного CDateUtc. В данных ОФД это московское время, не UTC. */
    private String cdateZone = "Europe/Moscow";
    /** Необязательное переопределение пояса кассы по ИНН. */
    private Map<String, String> kktZoneByInn = new LinkedHashMap<>();
    /** Необязательное переопределение пояса CDateUtc по ИНН. */
    private Map<String, String> cdateZoneByInn = new LinkedHashMap<>();

    public java.util.Map<String, String> getOrgNames() { return orgNames; }
    public void setOrgNames(java.util.Map<String, String> orgNames) {
        this.orgNames = orgNames == null ? new java.util.LinkedHashMap<>() : orgNames;
    }

    public ZoneId kktZone(String inn) {
        return OfdTime.zone(lookup(kktZoneByInn, inn), kktZone, OfdTime.KKT_ZONE);
    }

    public ZoneId cdateZone(String inn) {
        return OfdTime.zone(lookup(cdateZoneByInn, inn), cdateZone, OfdTime.CDATE_ZONE);
    }

    private static String lookup(Map<String, String> byInn, String inn) {
        if (byInn == null || inn == null) return null;
        return byInn.get(inn.trim());
    }

    /** Сколько дней назад загружать ошибки ФНС при первом запуске агента. */
    private volatile int errorBackfillDays = 7;
    /** Перекрытие при инкрементальной проверке ошибок ФНС (часов). */
    private volatile int errorOverlapHours = 2;

    public int getErrorBackfillDays() { return errorBackfillDays; }
    public void setErrorBackfillDays(int errorBackfillDays) { this.errorBackfillDays = Math.max(1, errorBackfillDays); }
    public int getErrorOverlapHours() { return errorOverlapHours; }
    public void setErrorOverlapHours(int errorOverlapHours) { this.errorOverlapHours = Math.max(0, errorOverlapHours); }

    public String getKktZone() { return kktZone; }
    public void setKktZone(String kktZone) { this.kktZone = kktZone; }
    public String getCdateZone() { return cdateZone; }
    public void setCdateZone(String cdateZone) { this.cdateZone = cdateZone; }
    public Map<String, String> getKktZoneByInn() { return kktZoneByInn; }
    public void setKktZoneByInn(Map<String, String> kktZoneByInn) {
        this.kktZoneByInn = kktZoneByInn == null ? new LinkedHashMap<>() : kktZoneByInn;
    }
    public Map<String, String> getCdateZoneByInn() { return cdateZoneByInn; }
    public void setCdateZoneByInn(Map<String, String> cdateZoneByInn) {
        this.cdateZoneByInn = cdateZoneByInn == null ? new LinkedHashMap<>() : cdateZoneByInn;
    }

    public static class Scheduler {
        /** Периодический сбор из ОФД (настраивается в agent.yml). */
        private volatile boolean enabled = false;
        private volatile String cron = "0 */15 * * * *";
        /** Интервал, когда ОФД устойчиво отвечает 429. */
        private volatile String slowCron = "0 */30 * * * *";
        /** Сколько запусков подряд с HTTP 429 переводят сбор на slow-cron. Сдача на 429 переключает сразу. */
        private volatile int consecutive429Runs = 2;
        /** Сколько запусков без HTTP 429 возвращают обычный интервал. */
        private volatile int cleanRunsToRestore = 3;
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public String getCron() { return cron; }
        public void setCron(String cron) { this.cron = cron; }
        public String getSlowCron() { return slowCron; }
        public void setSlowCron(String slowCron) { this.slowCron = slowCron; }
        public int getConsecutive429Runs() { return consecutive429Runs; }
        public void setConsecutive429Runs(int consecutive429Runs) { this.consecutive429Runs = consecutive429Runs; }
        public int getCleanRunsToRestore() { return cleanRunsToRestore; }
        public void setCleanRunsToRestore(int cleanRunsToRestore) { this.cleanRunsToRestore = cleanRunsToRestore; }
    }

    public Mode getMode() { return mode; }
    public void setMode(Mode mode) { this.mode = mode; }
    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
    public String getApiKey() { return apiKey; }
    public void setApiKey(String apiKey) { this.apiKey = apiKey; }
    public String getInn() { return inn; }
    /** ИНН через запятую: один ключ API может обслуживать несколько организаций. */
    public java.util.List<String> getInns() {
        if (inn == null || inn.isBlank()) return java.util.List.of();
        return java.util.Arrays.stream(inn.split("[,;\\s]+")).map(String::trim).filter(x -> !x.isEmpty()).distinct().toList();
    }
    public void setInn(String inn) { this.inn = inn; }
    public boolean isAssumeReceiptsInfoAll() { return assumeReceiptsInfoAll; }
    public void setAssumeReceiptsInfoAll(boolean assumeReceiptsInfoAll) { this.assumeReceiptsInfoAll = assumeReceiptsInfoAll; }
    public FilterTimeField getFilterTimeField() { return filterTimeField; }
    public void setFilterTimeField(FilterTimeField filterTimeField) { this.filterTimeField = filterTimeField; }
    public long getRateLimitMs() { return rateLimitMs; }
    public void setRateLimitMs(long rateLimitMs) { this.rateLimitMs = rateLimitMs; }
    public int getMaxWindowDays() { return maxWindowDays; }
    public void setMaxWindowDays(int maxWindowDays) { this.maxWindowDays = maxWindowDays; }
    public int getMaxDepthDays() { return maxDepthDays; }
    public void setMaxDepthDays(int maxDepthDays) { this.maxDepthDays = maxDepthDays; }
    public int getOverlapHours() { return overlapHours; }
    public void setOverlapHours(int overlapHours) { this.overlapHours = overlapHours; }
    public int getTruncationWarnThreshold() { return truncationWarnThreshold; }
    public void setTruncationWarnThreshold(int truncationWarnThreshold) { this.truncationWarnThreshold = truncationWarnThreshold; }
    public int getMaxRetries() { return maxRetries; }
    public void setMaxRetries(int maxRetries) { this.maxRetries = maxRetries; }
    public long getRetryBackoffMs() { return retryBackoffMs; }
    public void setRetryBackoffMs(long retryBackoffMs) { this.retryBackoffMs = retryBackoffMs; }
    public int getConnectTimeoutSeconds() { return connectTimeoutSeconds; }
    public void setConnectTimeoutSeconds(int connectTimeoutSeconds) { this.connectTimeoutSeconds = connectTimeoutSeconds; }
    public int getReadTimeoutSeconds() { return readTimeoutSeconds; }
    public void setReadTimeoutSeconds(int readTimeoutSeconds) { this.readTimeoutSeconds = readTimeoutSeconds; }
    public int getRetryAfterCapSeconds() { return retryAfterCapSeconds; }
    public void setRetryAfterCapSeconds(int retryAfterCapSeconds) { this.retryAfterCapSeconds = retryAfterCapSeconds; }
    public String getRateLimitBackoffSeconds() { return rateLimitBackoffSeconds; }
    public void setRateLimitBackoffSeconds(String rateLimitBackoffSeconds) { this.rateLimitBackoffSeconds = rateLimitBackoffSeconds; }
    /** Паузы 429 в секундах. Пустое или неверное значение — 5, 15, 60. */
    public java.util.List<Integer> rateLimitBackoffSchedule() {
        java.util.List<Integer> parsed = new java.util.ArrayList<>();
        String raw = rateLimitBackoffSeconds == null ? "" : rateLimitBackoffSeconds;
        for (String part : raw.split("[,;\\s]+")) {
            if (part.isBlank()) continue;
            try {
                int n = Integer.parseInt(part.trim());
                if (n < 0) return java.util.List.of(5, 15, 60);
                parsed.add(n);
            } catch (NumberFormatException e) {
                return java.util.List.of(5, 15, 60);
            }
        }
        return parsed.isEmpty() ? java.util.List.of(5, 15, 60) : java.util.List.copyOf(parsed);
    }
    public int getMaxRunSeconds() { return maxRunSeconds; }
    public void setMaxRunSeconds(int maxRunSeconds) { this.maxRunSeconds = maxRunSeconds; }
    public int getNetworkRetrySeconds() { return networkRetrySeconds; }
    public void setNetworkRetrySeconds(int networkRetrySeconds) { this.networkRetrySeconds = networkRetrySeconds; }
    public boolean isSyncOnStartup() { return syncOnStartup; }
    public void setSyncOnStartup(boolean syncOnStartup) { this.syncOnStartup = syncOnStartup; }
    public Scheduler getScheduler() { return scheduler; }
    public void setScheduler(Scheduler scheduler) { this.scheduler = scheduler; }
}
