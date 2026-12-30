package ru.ofd.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import ru.ofd.agent.collect.CollectorService;
import ru.ofd.agent.store.AgentStore;
import ru.ofd.marking.contract.AgentReceiptDto;
import ru.ofd.marking.contract.OfdTime;
import ru.ofd.marking.ofd.dto.OfdReceiptDto;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.config.name=agent",
        "spring.datasource.url=jdbc:h2:mem:agent-time;DB_CLOSE_DELAY=-1",
        "agent.data-dir=target/agent-time",
        "agent.token=test-token-0123456789",
        "agent.allowed-ips=127.0.0.1",
        "ofd.mode=mock",
        "ofd.inn=631227730400",
        "ofd.sync-on-startup=false",
        "ofd.scheduler.enabled=false"
})
class AgentTimeUpgradeTest {

    @Autowired AgentStore store;
    @Autowired JdbcTemplate jdbc;

    @Test
    void parseKeepsExplicitOffset() {
        assertThat(CollectorService.parseDocDate("2026-12-07T12:29:00"))
                .isEqualTo(Instant.parse("2026-12-07T08:29:00Z"));
        assertThat(CollectorService.parseDocDate("2026-12-07T08:29:00Z"))
                .isEqualTo(Instant.parse("2026-12-07T08:29:00Z"));
        assertThat(CollectorService.parseDocDate("2026-12-07T12:29:00+04:00"))
                .isEqualTo(Instant.parse("2026-12-07T08:29:00Z"));
    }

    @Test
    void upgradesStoredBoundariesOnceAndRewritesPayload() {
        jdbc.update("DELETE FROM agent_meta WHERE meta_key = ?", "time_model");
        store.saveCollectState(new AgentStore.CollectState("RNM1", "631227730400",
                Instant.parse("2026-12-07T16:00:00Z"), true, Instant.parse("2026-12-07T16:05:00Z"), null));
        OfdReceiptDto dto = new OfdReceiptDto();
        dto.setDocRawId("raw-legacy");
        dto.setFnNumber("FN-1");
        dto.setDocNumber(1L);
        dto.setDocDateTime("2026-12-07T12:29:00");
        dto.setCDateUtc("2026-12-07T11:30:00");
        assertThat(store.insertReceiptIfAbsent("631227730400", "RNM1", "raw-legacy",
                Instant.parse("2026-12-07T12:29:00Z"), dto)).isTrue();

        store.upgradeTimeModel();

        assertThat(store.collectState("RNM1").orElseThrow().lastSuccessTo())
                .isEqualTo(Instant.parse("2026-12-07T12:00:00Z"));
        AgentReceiptDto stored = store.receiptsAfter(0, 10).get(0);
        assertThat(stored.receipt().getDocDateTime()).isEqualTo("2026-12-07T12:29:00+04:00");
        assertThat(stored.receipt().getCDateUtc()).isEqualTo("2026-12-07T11:30:00+03:00");
        assertThat(stored.ofdLagSeconds()).isEqualTo(60L);
        assertThat(stored.agentVersion()).isEqualTo(ru.ofd.agent.collect.CollectorService.VERSION);
        assertThat(stored.timeModel()).isEqualTo(OfdTime.TIME_MODEL);
        Instant column = jdbc.queryForObject("SELECT doc_date_time FROM agent_receipt WHERE raw_id = ?",
                (rs, i) -> rs.getObject(1, OffsetDateTime.class).toInstant(), "raw-legacy");
        assertThat(column).isEqualTo(Instant.parse("2026-12-07T08:29:00Z"));

        store.upgradeTimeModel();
        assertThat(store.collectState("RNM1").orElseThrow().lastSuccessTo())
                .isEqualTo(Instant.parse("2026-12-07T12:00:00Z"));
        assertThat(jdbc.queryForObject("SELECT meta_value FROM agent_meta WHERE meta_key = ?",
                String.class, "time_model")).isEqualTo(OfdTime.TIME_MODEL);
    }
}
