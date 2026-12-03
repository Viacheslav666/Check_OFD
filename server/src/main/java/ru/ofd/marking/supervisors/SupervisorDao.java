package ru.ofd.marking.supervisors;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Таблицы супервайзеров (V6). JDBC, без JPA-сущностей: таблицы маленькие, запросы простые. */
@Repository
public class SupervisorDao {

    private static final RowMapper<Supervisor> SUPERVISOR = (rs, i) -> new Supervisor(rs.getLong("id"),
            rs.getString("name"), rs.getString("matrix_user_id"), rs.getBoolean("active"), rs.getString("dm_room_id"));

    private final JdbcTemplate jdbc;

    public SupervisorDao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---------- супервайзеры ----------

    public List<Supervisor> supervisors() {
        return jdbc.query("SELECT * FROM supervisor ORDER BY LOWER(name), id", SUPERVISOR);
    }

    public Optional<Supervisor> supervisor(long id) {
        return jdbc.query("SELECT * FROM supervisor WHERE id = ?", SUPERVISOR, id).stream().findFirst();
    }

    public Optional<Supervisor> byMatrixId(String matrixUserId) {
        return jdbc.query("SELECT * FROM supervisor WHERE LOWER(matrix_user_id) = LOWER(?)", SUPERVISOR, matrixUserId)
                .stream().findFirst();
    }

    public long insert(String name, String matrixUserId, boolean active) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO supervisor (name, matrix_user_id, active) VALUES (?, ?, ?)", new String[] {"id"});
            ps.setString(1, name);
            ps.setString(2, matrixUserId);
            ps.setBoolean(3, active);
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }

    public void update(long id, String name, String matrixUserId, boolean active, boolean resetRoom) {
        jdbc.update("UPDATE supervisor SET name = ?, matrix_user_id = ?, active = ?, updated_at = ?"
                        + (resetRoom ? ", dm_room_id = NULL" : "") + " WHERE id = ?",
                name, matrixUserId, active, now(), id);
    }

    /** Отдельная транзакция: вызывается и из afterCommit записи чека. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void setRoom(long id, String roomId) {
        jdbc.update("UPDATE supervisor SET dm_room_id = ?, updated_at = ? WHERE id = ?", roomId, now(), id);
    }

    public void delete(long id) {
        jdbc.update("DELETE FROM supervisor WHERE id = ?", id);
    }

    // ---------- назначения ----------

    /** trade_point_id → [supervisor_id, source]. */
    public Map<Long, Object[]> assignments() {
        Map<Long, Object[]> out = new HashMap<>();
        jdbc.query("SELECT trade_point_id, supervisor_id, source FROM trade_point_supervisor", rs -> {
            out.put(rs.getLong(1), new Object[] {rs.getLong(2), rs.getString(3)});
        });
        return out;
    }

    public Optional<Long> supervisorIdFor(long tradePointId) {
        return jdbc.queryForList("SELECT supervisor_id FROM trade_point_supervisor WHERE trade_point_id = ?",
                Long.class, tradePointId).stream().findFirst();
    }

    public void assign(long tradePointId, long supervisorId, String source) {
        int n = jdbc.update("UPDATE trade_point_supervisor SET supervisor_id = ?, source = ?, assigned_at = ? "
                + "WHERE trade_point_id = ?", supervisorId, source, now(), tradePointId);
        if (n == 0) {
            jdbc.update("INSERT INTO trade_point_supervisor (trade_point_id, supervisor_id, source, assigned_at) "
                    + "VALUES (?, ?, ?, ?)", tradePointId, supervisorId, source, now());
        }
    }

    public void unassign(long tradePointId) {
        jdbc.update("DELETE FROM trade_point_supervisor WHERE trade_point_id = ?", tradePointId);
    }

    public Map<Long, Long> pointCounts() {
        Map<Long, Long> out = new HashMap<>();
        jdbc.query("SELECT supervisor_id, COUNT(*) FROM trade_point_supervisor GROUP BY supervisor_id",
                rs -> {
                    out.put(rs.getLong(1), rs.getLong(2));
                });
        return out;
    }

    // ---------- журнал сообщений ----------

    public boolean alreadySent(long supervisorId, String kind, String key) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM supervisor_notification "
                + "WHERE supervisor_id = ? AND kind = ? AND dedupe_key = ?", Integer.class, supervisorId, kind, key);
        return n != null && n > 0;
    }

    public int sentSince(long supervisorId, Instant since) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM supervisor_notification "
                + "WHERE supervisor_id = ? AND sent_at >= ?", Integer.class, supervisorId, Timestamp.from(since));
        return n == null ? 0 : n;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markSent(long supervisorId, String kind, String key) {
        try {
            jdbc.update("INSERT INTO supervisor_notification (supervisor_id, kind, dedupe_key, sent_at) VALUES (?, ?, ?, ?)",
                    supervisorId, kind, key, now());
        } catch (DuplicateKeyException ignored) {
            // уже отмечено параллельным потоком
        }
    }

    // ---------- точки монитора ЕСМ ----------

    public List<Map<String, Object>> esmPoints() {
        return jdbc.queryForList("SELECT * FROM esm_point ORDER BY present DESC, LOWER(account_name), LOWER(name), id");
    }

    public Optional<Map<String, Object>> esmPoint(long id) {
        return jdbc.queryForList("SELECT * FROM esm_point WHERE id = ?", id).stream().findFirst();
    }

    public Optional<Map<String, Object>> esmPointByKey(String key) {
        return jdbc.queryForList("SELECT * FROM esm_point WHERE esm_key = ?", key).stream().findFirst();
    }

    public long upsertEsmPoint(EsmPointRow row, Long tradePointId, String method, String note) {
        Optional<Map<String, Object>> existing = esmPointByKey(row.key());
        if (existing.isPresent()) {
            long id = ((Number) existing.get().get("id")).longValue();
            jdbc.update("UPDATE esm_point SET account_name = ?, name = ?, model = ?, address = ?, serial_number = ?, "
                            + "fn_number = ?, hostname = ?, supervisor_name = ?, supervisor_matrix_id = ?, "
                            + "trade_point_id = ?, match_method = ?, match_note = ?, present = TRUE, imported_at = ? "
                            + "WHERE id = ?",
                    row.accountName(), row.name(), row.model(), row.address(), row.serialNumber(), row.fnNumber(),
                    row.hostname(), row.supervisorName(), row.supervisorMatrixId(), tradePointId, method, note, now(), id);
            return id;
        }
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("INSERT INTO esm_point (esm_key, account_name, name, model, "
                    + "address, serial_number, fn_number, hostname, supervisor_name, supervisor_matrix_id, "
                    + "trade_point_id, match_method, match_note, present, imported_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, TRUE, ?)", new String[] {"id"});
            ps.setString(1, row.key());
            ps.setString(2, row.accountName());
            ps.setString(3, row.name());
            ps.setString(4, row.model());
            ps.setString(5, row.address());
            ps.setString(6, row.serialNumber());
            ps.setString(7, row.fnNumber());
            ps.setString(8, row.hostname());
            ps.setString(9, row.supervisorName());
            ps.setString(10, row.supervisorMatrixId());
            if (tradePointId == null) {
                ps.setNull(11, java.sql.Types.BIGINT);
            } else {
                ps.setLong(11, tradePointId);
            }
            ps.setString(12, method);
            ps.setString(13, note);
            ps.setTimestamp(14, now());
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }

    public void markAbsentExcept(java.util.Set<String> keys) {
        List<Map<String, Object>> all = jdbc.queryForList("SELECT id, esm_key FROM esm_point WHERE present = TRUE");
        for (Map<String, Object> r : all) {
            if (!keys.contains((String) r.get("esm_key"))) {
                jdbc.update("UPDATE esm_point SET present = FALSE WHERE id = ?", r.get("id"));
            }
        }
    }

    public void linkEsmPoint(long id, Long tradePointId) {
        jdbc.update("UPDATE esm_point SET trade_point_id = ?, match_method = ?, match_note = ? WHERE id = ?",
                tradePointId, "MANUAL",
                tradePointId == null ? "связь снята вручную" : "связано вручную", id);
    }

    /** Связи, поставленные вручную: при повторном импорте не пересчитываются. */
    public Map<String, Long> manualLinks() {
        Map<String, Long> out = new HashMap<>();
        jdbc.query("SELECT esm_key, trade_point_id FROM esm_point WHERE match_method = 'MANUAL'", rs -> {
            long tp = rs.getLong(2);
            out.put(rs.getString(1), rs.wasNull() ? null : tp);
        });
        return out;
    }

    /** trade_point_id → точка ЕСМ (первая по id). */
    /** Ручные привязки ЗН ККТ: trade_point_id → ЗН (в том числе ККТ, которые ещё не пришли из ОФД). */
    public Map<Long, List<String>> boundSerials() {
        Map<Long, List<String>> out = new HashMap<>();
        jdbc.query("SELECT trade_point_id, serial_number FROM trade_point_kkt_binding",
                rs -> { out.computeIfAbsent(rs.getLong(1), k -> new java.util.ArrayList<>()).add(rs.getString(2)); });
        return out;
    }

    public Map<Long, Map<String, Object>> esmByTradePoint() {
        Map<Long, Map<String, Object>> out = new HashMap<>();
        for (Map<String, Object> r : jdbc.queryForList(
                "SELECT * FROM esm_point WHERE trade_point_id IS NOT NULL AND present = TRUE ORDER BY id")) {
            out.putIfAbsent(((Number) r.get("trade_point_id")).longValue(), r);
        }
        return out;
    }

    private static Timestamp now() {
        return Timestamp.from(Instant.now());
    }
}
