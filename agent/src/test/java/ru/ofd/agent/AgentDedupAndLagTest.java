package ru.ofd.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import ru.ofd.agent.store.AgentStore;
import ru.ofd.marking.ofd.dto.OfdReceiptDto;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.config.name=agent",
        "spring.datasource.url=jdbc:h2:mem:agent-dedup;DB_CLOSE_DELAY=-1",
        "agent.data-dir=target/agent-dedup",
        "agent.token=test-token-0123456789",
        "agent.allowed-ips=127.0.0.1",
        "ofd.mode=mock",
        "ofd.inn=631227730400",
        "ofd.sync-on-startup=false",
        "ofd.scheduler.enabled=false"
})
class AgentDedupAndLagTest {

    @Autowired AgentStore store;

    @Test
    void skipsDuplicateRawIdAndFiscalPairAndStoresLag() {
        OfdReceiptDto first = receipt("raw-1", "FN-1", 10L);
        Instant doc = Instant.parse("2026-11-24T12:42:00Z");
        assertThat(store.insertReceiptIfAbsent("631227730400", "RNM1", "raw-1", doc, first)).isTrue();
        assertThat(store.insertReceiptIfAbsent("631227730400", "RNM1", "raw-1", doc, first)).isFalse();
        OfdReceiptDto second = receipt("raw-2", "FN-1", 10L);
        assertThat(store.insertReceiptIfAbsent("631227730400", "RNM1", "raw-2", doc, second)).isFalse();
        OfdReceiptDto other = receipt("raw-3", "FN-1", 11L);
        assertThat(store.insertReceiptIfAbsent("631227730400", "RNM1", "raw-3", doc, other)).isTrue();
        assertThat(store.lagSecondsSince(Instant.parse("2026-11-24T00:00:00Z"))).contains(30L);
    }

    private static OfdReceiptDto receipt(String raw, String fn, long doc) {
        OfdReceiptDto dto = new OfdReceiptDto();
        dto.setDocRawId(raw);
        dto.setFnNumber(fn);
        dto.setDocNumber(doc);
        dto.setDocDateTime("2026-11-24T16:42:00");
        dto.setCDateUtc("2026-11-24T15:42:30");
        return dto;
    }
}
