package ru.ofd.marking;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.util.StreamUtils;

/**
 * V10 уже выполнен Flyway на пустой базе (старт раньше приёма чеков).
 * Здесь вставляется строка в старом смысле «стена, помеченная как UTC» и тот же SQL прогоняется один раз.
 */
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:ofd-local-time;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"
})
class OfdLocalTimeMigrationTest extends IntegrationTestBase {

    @Autowired JdbcTemplate jdbc;

    @Test
    void shiftsStoredOfdTimesOnceAndLeavesCreatedAt() throws Exception {
        jdbc.update("INSERT INTO trade_point(key_hash, address, place, display_name) VALUES (?,?,?,?)",
                "legacy-hash", "адрес", "место", "точка");
        Long tradePointId = jdbc.queryForObject(
                "SELECT id FROM trade_point WHERE key_hash = ?", Long.class, "legacy-hash");
        Instant created = Instant.parse("2026-12-01T10:15:00Z");
        insert("legacy-1", tradePointId,
                Instant.parse("2026-12-07T12:29:00Z"),
                Instant.parse("2026-12-07T11:30:00Z"),
                10860L, created);
        insert("legacy-null-cdate", tradePointId,
                Instant.parse("2026-12-07T20:00:00Z"),
                null, 9999L, created);

        applyV10Once();

        assertRow("legacy-1",
                Instant.parse("2026-12-07T08:29:00Z"),
                Instant.parse("2026-12-07T08:30:00Z"),
                60L, created);
        assertRow("legacy-null-cdate",
                Instant.parse("2026-12-07T16:00:00Z"),
                null, null, created);
    }

    private void insert(String rawId, Long tradePointId, Instant doc, Instant cdate, Long lag, Instant created) {
        jdbc.update("INSERT INTO receipt(ofd_raw_id, doc_tag, kkt_reg_number, trade_point_id,"
                        + " doc_date_time, c_date_utc, ofd_lag_seconds, total_sum_kopecks, created_at)"
                        + " VALUES (?,?,?,?,?,?,?,?,?)",
                rawId, 3, "0000000000000001", tradePointId,
                Timestamp.from(doc), cdate == null ? null : Timestamp.from(cdate), lag, 0L, Timestamp.from(created));
    }

    private void assertRow(String rawId, Instant doc, Instant cdate, Long lag, Instant created) {
        jdbc.query("SELECT doc_date_time, c_date_utc, ofd_lag_seconds, created_at FROM receipt WHERE ofd_raw_id = ?",
                rs -> {
                    assertThat(rs.next()).isTrue();
                    assertThat(instant(rs.getObject("doc_date_time", OffsetDateTime.class))).isEqualTo(doc);
                    assertThat(instant(rs.getObject("c_date_utc", OffsetDateTime.class))).isEqualTo(cdate);
                    long storedLag = rs.getLong("ofd_lag_seconds");
                    if (lag == null) {
                        assertThat(rs.wasNull()).isTrue();
                    } else {
                        assertThat(storedLag).isEqualTo(lag);
                    }
                    assertThat(instant(rs.getObject("created_at", OffsetDateTime.class))).isEqualTo(created);
                    return null;
                }, rawId);
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    private void applyV10Once() throws Exception {
        String sql = StreamUtils.copyToString(
                new ClassPathResource("db/migration/V10__ofd_local_time.sql").getInputStream(), StandardCharsets.UTF_8);
        StringBuilder statements = new StringBuilder();
        for (String line : sql.split("\n")) {
            if (line.trim().startsWith("--")) {
                continue;
            }
            statements.append(line).append('\n');
        }
        for (String statement : statements.toString().split(";")) {
            if (!statement.isBlank()) {
                jdbc.execute(statement);
            }
        }
    }
}
