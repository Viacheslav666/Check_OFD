package ru.ofd.agent.store;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.ofd.agent.config.OfdProperties;
import ru.ofd.marking.contract.AgentKktDto;
import ru.ofd.marking.contract.AgentReceiptDto;
import ru.ofd.marking.contract.OfdLag;
import ru.ofd.marking.contract.OfdTime;
import ru.ofd.marking.ofd.dto.OfdKktDto;
import ru.ofd.marking.ofd.dto.OfdReceiptDto;

/**
 * Локальное хранилище агента (H2 в файле). Чеки хранятся «как пришли из ОФД» (JSON),
 * каждой новой записи присваивается монотонный seq — курсор синхронизации центра.
 */
@Repository
public class AgentStore {

    private static final Logger log = LoggerFactory.getLogger(AgentStore.class);

    private static final String[] DDL = {
        "CREATE TABLE IF NOT EXISTS agent_meta (meta_key VARCHAR(64) PRIMARY KEY, meta_value VARCHAR(1000))",
        "CREATE TABLE IF NOT EXISTS agent_kkt (reg_number VARCHAR(32) PRIMARY KEY, inn VARCHAR(12) NOT NULL,"
                + " payload CLOB NOT NULL, updated_at TIMESTAMP WITH TIME ZONE NOT NULL)",
        "CREATE TABLE IF NOT EXISTS agent_receipt (seq BIGINT AUTO_INCREMENT PRIMARY KEY,"
                + " raw_id VARCHAR(64) NOT NULL UNIQUE, inn VARCHAR(12) NOT NULL, kkt_reg_number VARCHAR(32) NOT NULL,"
                + " fn_number VARCHAR(64), doc_number BIGINT, ofd_lag_seconds BIGINT,"
                + " doc_date_time TIMESTAMP WITH TIME ZONE, collected_at TIMESTAMP WITH TIME ZONE NOT NULL, payload CLOB NOT NULL)",
        "ALTER TABLE agent_receipt ADD COLUMN IF NOT EXISTS fn_number VARCHAR(64)",
        "ALTER TABLE agent_receipt ADD COLUMN IF NOT EXISTS doc_number BIGINT",
        "ALTER TABLE agent_receipt ADD COLUMN IF NOT EXISTS ofd_lag_seconds BIGINT",
        "CREATE INDEX IF NOT EXISTS idx_agent_receipt_doc ON agent_receipt(doc_date_time)",
        "CREATE TABLE IF NOT EXISTS agent_collect_state (kkt_reg_number VARCHAR(32) PRIMARY KEY, inn VARCHAR(12) NOT NULL,"
                + " last_success_to TIMESTAMP WITH TIME ZONE, initial_done BOOLEAN DEFAULT FALSE NOT NULL,"
                + " last_attempt_at TIMESTAMP WITH TIME ZONE, last_error VARCHAR(2000))",
        // Кэш названий юрлиц из ОФД (тег 1048 «Пользователь»): показываем человеку название вместо ИНН.
        "CREATE TABLE IF NOT EXISTS agent_org (inn VARCHAR(12) PRIMARY KEY, name VARCHAR(500) NOT NULL,"
                + " source VARCHAR(32), updated_at TIMESTAMP WITH TIME ZONE NOT NULL)"
    };

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final OfdProperties ofdProps;
    private final TransactionTemplate tx;
    private String instanceId;

    public AgentStore(JdbcTemplate jdbc, ObjectMapper mapper, OfdProperties ofdProps, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.ofdProps = ofdProps;
        this.tx = new TransactionTemplate(transactions);
    }

    @PostConstruct
    void init() {
        for (String sql : DDL) {
            jdbc.execute(sql);
        }
        List<String> ids = jdbc.queryForList("SELECT meta_value FROM agent_meta WHERE meta_key = 'instance_id'", String.class);
        if (ids.isEmpty()) {
            instanceId = UUID.randomUUID().toString();
            jdbc.update("INSERT INTO agent_meta(meta_key, meta_value) VALUES ('instance_id', ?)", instanceId);
        } else {
            instanceId = ids.get(0);
        }
        upgradeTimeModel();
    }

    /**
     * Старая H2 писала last_success_to и doc_date_time так, будто стена UTC — это местное время кассы.
     * ОФД при этом читал dateFrom/dateTo как местные часы, поэтому агент отставал на пояс кассы.
     * Первый запуск новой версии сдвигает границы один раз (повтор закрыт меткой time_model);
     * чеки за пропуск запрашиваются снова, дубли отсекаются по raw_id.
     */
    public void upgradeTimeModel() {
        tx.executeWithoutResult(status -> {
            if (OfdTime.TIME_MODEL.equals(meta("time_model"))) {
                return;
            }
            int kkts = correctCollectBoundaries();
            int receipts = correctStoredReceipts();
            putMeta("time_model", OfdTime.TIME_MODEL);
            log.info("Модель времени ОФД {}: границы {} касс, чеки {}. Пропуск будет запрошен снова, дубли отсекаются по Id ОФД.",
                    OfdTime.TIME_MODEL, kkts, receipts);
        });
    }

    public String instanceId() {
        return instanceId;
    }

    // ---------- ККТ ----------

    public void upsertKkt(String inn, OfdKktDto kkt) {
        String json = write(kkt);
        int n = jdbc.update("UPDATE agent_kkt SET inn = ?, payload = ?, updated_at = ? WHERE reg_number = ?",
                inn, json, ts(Instant.now()), kkt.getKktRegId());
        if (n == 0) {
            jdbc.update("INSERT INTO agent_kkt(reg_number, inn, payload, updated_at) VALUES (?,?,?,?)",
                    kkt.getKktRegId(), inn, json, ts(Instant.now()));
        }
    }

    public List<AgentKktDto> kkts() {
        return jdbc.query("SELECT k.inn, k.payload, o.name FROM agent_kkt k LEFT JOIN agent_org o ON o.inn = k.inn"
                        + " ORDER BY k.inn, k.reg_number",
                (rs, i) -> new AgentKktDto(rs.getString("inn"), read(rs.getString("payload"), OfdKktDto.class),
                        rs.getString("name")));
    }

    // ---------- Названия юрлиц ----------

    /** ИНН → название (кэш из ОФД). */
    public java.util.Map<String, String> orgNames() {
        java.util.Map<String, String> m = new java.util.LinkedHashMap<>();
        jdbc.query("SELECT inn, name FROM agent_org ORDER BY inn", rs -> {
            m.put(rs.getString("inn"), rs.getString("name"));
        });
        return m;
    }

    /** @return true — название новое или изменилось */
    public boolean saveOrgName(String inn, String name, String source) {
        String v = name.length() > 500 ? name.substring(0, 500) : name;
        List<String> old = jdbc.queryForList("SELECT name FROM agent_org WHERE inn = ?", String.class, inn);
        if (!old.isEmpty() && v.equals(old.get(0))) return false;
        if (old.isEmpty()) {
            jdbc.update("INSERT INTO agent_org(inn, name, source, updated_at) VALUES (?,?,?,?)", inn, v, source, ts(Instant.now()));
        } else {
            jdbc.update("UPDATE agent_org SET name = ?, source = ?, updated_at = ? WHERE inn = ?", v, source, ts(Instant.now()), inn);
        }
        return true;
    }

    public int kktCount() {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM agent_kkt", Integer.class);
        return n == null ? 0 : n;
    }

    // ---------- Чеки ----------

    /**
     * @return true, если чек новый и сохранён; false — повтор по raw_id или по паре ФН+ФД в пределах ИНН/РНМ.
     * Повтор — пропуск, не ошибка.
     */
    public boolean insertReceiptIfAbsent(String inn, String kktRegNumber, String rawId, Instant docDateTime,
                                         OfdReceiptDto receipt) {
        Integer exists = jdbc.queryForObject("SELECT COUNT(*) FROM agent_receipt WHERE raw_id = ?", Integer.class, rawId);
        if (exists != null && exists > 0) {
            return false;
        }
        String fn = receipt == null ? null : receipt.getFnNumber();
        Long doc = receipt == null ? null : receipt.getDocNumber();
        if (fn != null && !fn.isBlank() && doc != null) {
            Integer fiscal = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM agent_receipt WHERE inn = ? AND kkt_reg_number = ? AND fn_number = ? AND doc_number = ?",
                    Integer.class, inn, kktRegNumber, fn, doc);
            if (fiscal != null && fiscal > 0) {
                return false;
            }
        }
        Long lag = receipt == null ? null : OfdLag.seconds(receipt.getCDateUtc(), receipt.getDocDateTime());
        try {
            jdbc.update("INSERT INTO agent_receipt(raw_id, inn, kkt_reg_number, fn_number, doc_number, ofd_lag_seconds,"
                            + " doc_date_time, collected_at, payload) VALUES (?,?,?,?,?,?,?,?,?)",
                    rawId, inn, kktRegNumber, fn, doc, lag,
                    docDateTime == null ? null : ts(docDateTime), ts(Instant.now()), write(receipt));
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    public List<Long> lagSecondsSince(Instant border) {
        return jdbc.query("SELECT ofd_lag_seconds FROM agent_receipt WHERE doc_date_time >= ? AND ofd_lag_seconds IS NOT NULL",
                (rs, i) -> rs.getLong("ofd_lag_seconds"), ts(border));
    }

    public List<AgentReceiptDto> receiptsAfter(long after, int limit) {
        return jdbc.query("SELECT seq, inn, kkt_reg_number, collected_at, ofd_lag_seconds, payload FROM agent_receipt"
                        + " WHERE seq > ? ORDER BY seq LIMIT ?",
                (rs, i) -> new AgentReceiptDto(rs.getLong("seq"), rs.getString("inn"), rs.getString("kkt_reg_number"),
                        instant(rs, "collected_at"), read(rs.getString("payload"), OfdReceiptDto.class),
                        rs.getObject("ofd_lag_seconds") == null ? null : rs.getLong("ofd_lag_seconds"),
                        OfdTime.ZONED_AGENT_VERSION, OfdTime.TIME_MODEL),
                after, limit);
    }

    public long maxSeq() {
        Long v = jdbc.queryForObject("SELECT COALESCE(MAX(seq), 0) FROM agent_receipt", Long.class);
        return v == null ? 0 : v;
    }

    public long receiptCount() {
        Long v = jdbc.queryForObject("SELECT COUNT(*) FROM agent_receipt", Long.class);
        return v == null ? 0 : v;
    }

    public int purgeOlderThan(Instant border) {
        return jdbc.update("DELETE FROM agent_receipt WHERE doc_date_time < ?", ts(border));
    }

    // ---------- Состояние сбора по ККТ ----------

    public record CollectState(String kktRegNumber, String inn, Instant lastSuccessTo, boolean initialDone,
                               Instant lastAttemptAt, String lastError) {}

    public Optional<CollectState> collectState(String rnm) {
        return jdbc.query("SELECT * FROM agent_collect_state WHERE kkt_reg_number = ?",
                (rs, i) -> new CollectState(rs.getString("kkt_reg_number"), rs.getString("inn"),
                        instant(rs, "last_success_to"), rs.getBoolean("initial_done"),
                        instant(rs, "last_attempt_at"), rs.getString("last_error")), rnm).stream().findFirst();
    }

    public void saveCollectState(CollectState s) {
        String err = s.lastError() == null ? null : s.lastError().substring(0, Math.min(1900, s.lastError().length()));
        int n = jdbc.update("UPDATE agent_collect_state SET inn=?, last_success_to=?, initial_done=?, last_attempt_at=?,"
                        + " last_error=? WHERE kkt_reg_number=?",
                s.inn(), ts(s.lastSuccessTo()), s.initialDone(), ts(s.lastAttemptAt()), err, s.kktRegNumber());
        if (n == 0) {
            jdbc.update("INSERT INTO agent_collect_state(kkt_reg_number, inn, last_success_to, initial_done,"
                            + " last_attempt_at, last_error) VALUES (?,?,?,?,?,?)",
                    s.kktRegNumber(), s.inn(), ts(s.lastSuccessTo()), s.initialDone(), ts(s.lastAttemptAt()), err);
        }
    }

    /** Минимальная граница, до которой собраны данные по всем ККТ (отставание агента от ОФД). */
    public Instant collectedUpTo() {
        List<Timestamp> v = jdbc.queryForList("SELECT MIN(last_success_to) FROM agent_collect_state", Timestamp.class);
        return v.isEmpty() || v.get(0) == null ? null : v.get(0).toInstant();
    }

    private int correctCollectBoundaries() {
        List<CollectState> states = jdbc.query("SELECT * FROM agent_collect_state",
                (rs, i) -> new CollectState(rs.getString("kkt_reg_number"), rs.getString("inn"),
                        instant(rs, "last_success_to"), rs.getBoolean("initial_done"),
                        instant(rs, "last_attempt_at"), rs.getString("last_error")));
        int n = 0;
        for (CollectState state : states) {
            if (state.lastSuccessTo() == null) continue;
            Instant corrected = OfdTime.reinterpretUtcWall(state.lastSuccessTo(), ofdProps.kktZone(state.inn()));
            saveCollectState(new CollectState(state.kktRegNumber(), state.inn(), corrected,
                    state.initialDone(), state.lastAttemptAt(), state.lastError()));
            n++;
        }
        return n;
    }

    private int correctStoredReceipts() {
        int updated = 0;
        long after = 0;
        while (true) {
            List<StoredReceipt> page = jdbc.query("SELECT seq, inn, payload FROM agent_receipt WHERE seq > ?"
                            + " ORDER BY seq LIMIT 400",
                    (rs, i) -> new StoredReceipt(rs.getLong("seq"), rs.getString("inn"), rs.getString("payload")),
                    after);
            if (page.isEmpty()) return updated;
            for (StoredReceipt row : page) {
                after = row.seq();
                OfdReceiptDto dto = read(row.payload(), OfdReceiptDto.class);
                ZoneId kkt = ofdProps.kktZone(row.inn());
                ZoneId cdate = ofdProps.cdateZone(row.inn());
                OfdTime.normalize(dto, kkt, cdate);
                Instant doc = OfdTime.parse(dto.getDocDateTime(), kkt);
                Long lag = OfdLag.seconds(dto.getCDateUtc(), dto.getDocDateTime(), cdate, kkt, null, null);
                jdbc.update("UPDATE agent_receipt SET doc_date_time = ?, ofd_lag_seconds = ?, payload = ? WHERE seq = ?",
                        doc == null ? null : ts(doc), lag, write(dto), row.seq());
                updated++;
            }
        }
    }

    private String meta(String key) {
        List<String> values = jdbc.queryForList("SELECT meta_value FROM agent_meta WHERE meta_key = ?", String.class, key);
        return values.isEmpty() ? null : values.get(0);
    }

    private void putMeta(String key, String value) {
        int n = jdbc.update("UPDATE agent_meta SET meta_value = ? WHERE meta_key = ?", value, key);
        if (n == 0) {
            jdbc.update("INSERT INTO agent_meta(meta_key, meta_value) VALUES (?,?)", key, value);
        }
    }

    private record StoredReceipt(long seq, String inn, String payload) {}

    // ---------- утилиты ----------

    private static Timestamp ts(Instant i) {
        return i == null ? null : Timestamp.from(i);
    }

    private static Instant instant(ResultSet rs, String col) throws SQLException {
        OffsetDateTime odt = rs.getObject(col, OffsetDateTime.class);
        return odt == null ? null : odt.toInstant();
    }

    private String write(Object o) {
        try {
            return mapper.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private <T> T read(String json, Class<T> type) {
        try {
            return mapper.readValue(json, type);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
