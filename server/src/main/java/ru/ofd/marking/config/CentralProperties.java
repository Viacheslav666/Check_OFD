package ru.ofd.marking.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Настройки опроса агентов центральным приложением. */
@ConfigurationProperties(prefix = "central")
public class CentralProperties {
    /** Периодический опрос агентов. */
    private boolean pollEnabled = true;
    private String pollCron = "0 */5 * * * *";
    private boolean pollOnStartup = true;
    /** Размер страницы чеков при выгрузке с агента (≤ 1000). */
    private int pageSize = 500;
    /** Сколько агентов опрашивать параллельно. */
    private int parallelism = 6;
    private int connectTimeoutSeconds = 10;
    private int readTimeoutSeconds = 60;
    /** По кнопке «Синхронизация»: сколько ждать окончания сбора на агентах перед выгрузкой. */
    private int collectWaitSeconds = 180;
    /** Агент считается «не на связи», если успешного опроса не было дольше этого времени. */
    private int offlineAfterMinutes = 15;
    /**
     * Предзаполнение списка агентов при старте (для демо/docker): "имя|хост|порт|токен;имя2|...".
     * Агент добавляется, только если агента с таким именем ещё нет.
     */
    private String bootstrapAgents = "";
    /** Base64 от 32 байт. Пусто — ключ создаётся в файле службы и в репозиторий не пишется. */
    private String secretsKey = "";
    private String secretsKeyFile = "./data/center-secrets.key";
    /** Планировщик Matrix. В тестах выключается, чтобы не ходить в сеть. */
    private boolean matrixSchedulerEnabled = true;
    /**
     * Уведомления по таре в Matrix: часовой дайджест, срочные алерты по расхождениям тары,
     * дневная сводка по таре и дневной рейтинг ТТ супервайзерам в личку.
     * false — в Matrix уходит только ежедневный отчёт по возвратам и точкам без чеков в ОФД (23:0x по Самаре).
     * По умолчанию true (прежнее поведение); на сервере выключается через CENTRAL_MATRIX_TARA_ALERTS=false.
     */
    private boolean matrixTaraAlerts = true;
    /**
     * Сколько дней хранить чеки в центре (по дате документа). 0 — не чистить.
     * По умолчанию 90 дней (3 месяца).
     */
    private int receiptRetentionDays = 90;
    /** Ежедневный запуск очистки (по часовому поясу процесса). */
    private String receiptRetentionCron = "0 0 3 * * *";
    /**
     * On startup, move receipts from placeholder trade points onto the current KKT point.
     * Idempotent, batched. So production heals itself after deploy.
     */
    private boolean placeholderRebindOnStartup = true;
    /** Batch size for placeholder rebind (one transaction per batch). */
    private int placeholderRebindBatchSize = 2000;

    public boolean isPollEnabled() { return pollEnabled; }
    public void setPollEnabled(boolean pollEnabled) { this.pollEnabled = pollEnabled; }
    public String getPollCron() { return pollCron; }
    public void setPollCron(String pollCron) { this.pollCron = pollCron; }
    public boolean isPollOnStartup() { return pollOnStartup; }
    public void setPollOnStartup(boolean pollOnStartup) { this.pollOnStartup = pollOnStartup; }
    public int getPageSize() { return pageSize; }
    public void setPageSize(int pageSize) { this.pageSize = pageSize; }
    public int getParallelism() { return parallelism; }
    public void setParallelism(int parallelism) { this.parallelism = parallelism; }
    public int getConnectTimeoutSeconds() { return connectTimeoutSeconds; }
    public void setConnectTimeoutSeconds(int connectTimeoutSeconds) { this.connectTimeoutSeconds = connectTimeoutSeconds; }
    public int getReadTimeoutSeconds() { return readTimeoutSeconds; }
    public void setReadTimeoutSeconds(int readTimeoutSeconds) { this.readTimeoutSeconds = readTimeoutSeconds; }
    public int getCollectWaitSeconds() { return collectWaitSeconds; }
    public void setCollectWaitSeconds(int collectWaitSeconds) { this.collectWaitSeconds = collectWaitSeconds; }
    public int getOfflineAfterMinutes() { return offlineAfterMinutes; }
    public void setOfflineAfterMinutes(int offlineAfterMinutes) { this.offlineAfterMinutes = offlineAfterMinutes; }
    public String getBootstrapAgents() { return bootstrapAgents; }
    public void setBootstrapAgents(String bootstrapAgents) { this.bootstrapAgents = bootstrapAgents; }
    public String getSecretsKey() { return secretsKey; }
    public void setSecretsKey(String secretsKey) { this.secretsKey = secretsKey; }
    public String getSecretsKeyFile() { return secretsKeyFile; }
    public void setSecretsKeyFile(String secretsKeyFile) { this.secretsKeyFile = secretsKeyFile; }
    public boolean isMatrixSchedulerEnabled() { return matrixSchedulerEnabled; }
    public void setMatrixSchedulerEnabled(boolean matrixSchedulerEnabled) { this.matrixSchedulerEnabled = matrixSchedulerEnabled; }
    public boolean isMatrixTaraAlerts() { return matrixTaraAlerts; }
    public void setMatrixTaraAlerts(boolean matrixTaraAlerts) { this.matrixTaraAlerts = matrixTaraAlerts; }
    public int getReceiptRetentionDays() { return receiptRetentionDays; }
    public void setReceiptRetentionDays(int receiptRetentionDays) { this.receiptRetentionDays = receiptRetentionDays; }
    public String getReceiptRetentionCron() { return receiptRetentionCron; }
    public void setReceiptRetentionCron(String receiptRetentionCron) { this.receiptRetentionCron = receiptRetentionCron; }
    public boolean isPlaceholderRebindOnStartup() { return placeholderRebindOnStartup; }
    public void setPlaceholderRebindOnStartup(boolean placeholderRebindOnStartup) { this.placeholderRebindOnStartup = placeholderRebindOnStartup; }
    public int getPlaceholderRebindBatchSize() { return placeholderRebindBatchSize; }
    public void setPlaceholderRebindBatchSize(int placeholderRebindBatchSize) { this.placeholderRebindBatchSize = placeholderRebindBatchSize; }
}
