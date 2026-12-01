package ru.ofd.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import ru.ofd.agent.collect.CollectorService;
import ru.ofd.agent.config.OfdProperties;
import ru.ofd.agent.ofd.MockOfdClient;
import ru.ofd.agent.orgs.OrgNameService;
import ru.ofd.marking.contract.AgentApi;
import ru.ofd.marking.contract.AgentStatusDto;

/** Названия юрлиц вместо ИНН (статус, ККТ, локальное API для трея) и agent.id. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=agent",
        "spring.datasource.url=jdbc:h2:mem:agent-orgs;DB_CLOSE_DELAY=-1",
        "agent.data-dir=target/agent-orgs",
        "agent.id=0f8c1d2e-1111-2222-3333-444455556666",
        "agent.token=test-token-0123456789",
        // центр — не локальный адрес: локальное API всё равно должно открываться с 127.0.0.1
        "agent.allowed-ips=192.168.31.196",
        "ofd.mode=mock",
        "ofd.inn=635001808204,6316000000",
        "ofd.sync-on-startup=false",
        "ofd.scheduler.enabled=false"
})
class OrgNamesAndLocalApiTest {

    @Autowired TestRestTemplate rest;
    @Autowired CollectorService collector;
    @Autowired OrgNameService names;
    @Autowired OfdProperties props;

    @Test
    void namesComeFromReceiptsAndManualOverrideWins() {
        assertThat(names.label("6316000000")).isIn("ИНН 6316000000", MockOfdClient.mockOrgName("6316000000"));
        collector.collect();
        assertThat(names.name("635001808204")).isEqualTo(MockOfdClient.mockOrgName("635001808204"));
        assertThat(names.label("6316000000")).isEqualTo("ООО «Демо 0000»");

        AgentStatusDto st = collector.status();
        assertThat(st.agentId()).isEqualTo("0f8c1d2e-1111-2222-3333-444455556666");
        assertThat(st.orgs()).extracting(o -> o.displayName())
                .containsExactly("ООО «Демо 8204»", "ООО «Демо 0000»");

        props.setOrgNames(Map.of("6316000000", "АО Ручное"));
        try {
            assertThat(names.label("6316000000")).isEqualTo("АО Ручное");
        } finally {
            props.setOrgNames(Map.of());
        }
    }

    @Test
    void localStatusIsLoopbackOnlyWithoutSecretsAndAgentApiStillNeedsAllowlist() {
        collector.collect();
        JsonNode local = rest.getForObject("/local/v1/status", JsonNode.class);
        assertThat(local.get("agentId").asText()).isEqualTo("0f8c1d2e-1111-2222-3333-444455556666");
        assertThat(local.get("orgsText").asText()).contains("ООО «Демо 8204»");
        assertThat(local.get("orgs").get(0).get("inn").asText()).isEqualTo("635001808204");
        assertThat(local.toString()).doesNotContain("test-token-0123456789").doesNotContainIgnoringCase("\"apiKey\"");
        assertThat(local.get("cron").asText()).isNotBlank();

        // 127.0.0.1 не в белом списке: API для центра закрыто
        HttpHeaders h = new HttpHeaders();
        h.set(AgentApi.TOKEN_HEADER, "test-token-0123456789");
        assertThat(rest.exchange(AgentApi.STATUS, HttpMethod.GET, new HttpEntity<>(h), String.class)
                .getStatusCode().value()).isEqualTo(403);
    }

    @Autowired ru.ofd.agent.store.AgentStore store;

    @Test
    void kktsCarryOrgName() {
        collector.collect();
        // тот же список отдаёт центру /agent/v1/kkts
        assertThat(store.kkts()).isNotEmpty().allSatisfy(k -> assertThat(k.orgName()).startsWith("ООО «Демо"));
    }
}
