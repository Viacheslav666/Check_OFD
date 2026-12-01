package ru.ofd.marking.agents;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import ru.ofd.marking.IntegrationTestBase;
import ru.ofd.marking.TestAgents;
import ru.ofd.marking.contract.AgentOrgDto;
import ru.ofd.marking.contract.AgentRegistrationDto;
import ru.ofd.marking.domain.repo.AgentRepository;

/** «Добавить агента из файла»: проверка файла, создание/обновление записи, выбор адреса и проверка связи. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestPropertySource(properties = {"spring.datasource.url=jdbc:h2:mem:central-import;MODE=PostgreSQL;"
        + "DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1", "central.connect-timeout-seconds=2"})
class AgentRegistrationImportTest extends IntegrationTestBase {

    private static final String UID = "5b1e7c3a-9d42-4f0e-8a61-2c3d4e5f6a7b";

    @Autowired TestRestTemplate rest;
    @Autowired AgentRepository agents;
    @Autowired AgentSyncService sync;
    final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    TestAgents.Running agent;

    @BeforeAll
    void start() {
        agent = TestAgents.get("import-samara", "635001808204", "127.0.0.1,::1");
    }

    private AgentRegistrationDto file(String uid, String name, String token, List<String> addresses) {
        return new AgentRegistrationDto(AgentRegistrationDto.FORMAT, AgentRegistrationDto.FORMAT_VERSION, uid, name,
                "RDP-SAMARA-01", addresses, agent.port(), false, token, null,
                List.of(new AgentOrgDto("635001808204", "ООО «Северный ветер»")), "2.2.0", "v1",
                List.of("127.0.0.1"), "2026-12-01T21:29:03+04:00");
    }

    private ResponseEntity<JsonNode> post(Object body) {
        return rest.postForEntity("/api/admin/agents/import", body, JsonNode.class);
    }

    @Test
    @Order(1)
    void importCreatesAgentPicksReachableAddressAndChecksConnection() {
        // 192.0.2.1 (TEST-NET) недоступен -> берём следующий адрес из файла
        ResponseEntity<JsonNode> r = post(file(UID, "РДП Самара", agent.token(), List.of("192.0.2.1", "127.0.0.1")));
        assertThat(r.getStatusCode().value()).isEqualTo(200);
        JsonNode b = r.getBody();
        assertThat(b.path("created").asBoolean()).isTrue();
        assertThat(b.path("chosenAddress").asText()).isEqualTo("127.0.0.1");
        assertThat(b.path("triedAddresses")).hasSize(2);
        assertThat(b.path("triedAddresses").get(0).path("reachable").asBoolean()).isFalse();
        assertThat(b.path("test").path("ok").asBoolean()).isTrue();
        assertThat(b.path("agent").path("agentUid").asText()).isEqualTo(UID);
        assertThat(b.path("agent").path("baseUrl").asText()).isEqualTo("http://127.0.0.1:" + agent.port());
        assertThat(b.path("agent").path("comment").asText()).contains("Добавлен из файла регистрации");
        // Юрлица — названием, не ИНН (агент в mock-режиме называет юрлицо «ООО «Демо 8204»»)
        assertThat(b.path("agent").path("orgsText").asText()).isEqualTo("ООО «Демо 8204»");
        assertThat(b.toString()).doesNotContain(agent.token());

        sync.pollAgent(b.path("agent").path("id").asLong());
        JsonNode view = rest.getForObject("/api/agents/" + b.path("agent").path("id").asLong(), JsonNode.class);
        assertThat(view.path("state").asText()).isEqualTo("ONLINE");
        assertThat(view.path("orgs").get(0).path("name").asText()).isEqualTo("ООО «Демо 8204»");
        assertThat(view.path("orgs").get(0).path("inn").asText()).isEqualTo("635001808204");
    }

    @Test
    @Order(2)
    void reimportSameAgentUpdatesInsteadOfDuplicating() {
        long before = agents.count();
        ResponseEntity<JsonNode> r = post(file(UID, "РДП Самара другое имя", agent.token(), List.of("127.0.0.1")));
        assertThat(r.getStatusCode().value()).isEqualTo(200);
        assertThat(r.getBody().path("created").asBoolean()).isFalse();
        assertThat(r.getBody().path("updated").asBoolean()).isTrue();
        assertThat(r.getBody().path("agent").path("name").asText()).isEqualTo("РДП Самара");
        assertThat(agents.count()).isEqualTo(before);
    }

    @Test
    @Order(3)
    void sameNameDifferentAgentGetsUniqueName() {
        ResponseEntity<JsonNode> r = post(file("another-agent-0001", "РДП Самара", "wrong-token-0000000000",
                List.of("127.0.0.1")));
        assertThat(r.getStatusCode().value()).isEqualTo(200);
        JsonNode b = r.getBody();
        assertThat(b.path("created").asBoolean()).isTrue();
        assertThat(b.path("agent").path("name").asText()).isEqualTo("РДП Самара (RDP-SAMARA-01)");
        // адрес отвечает, но токен не тот -> проверка связи показывает ошибку
        assertThat(b.path("test").path("reachable").asBoolean()).isTrue();
        assertThat(b.path("test").path("ok").asBoolean()).isFalse();
    }

    @Test
    @Order(4)
    void fileWithOfdKeyIsRejected() {
        ObjectNode n = mapper.valueToTree(file("with-key-0001", "С ключом", agent.token(), List.of("127.0.0.1")));
        ((ObjectNode) n.withArray("orgs").get(0)).put("apiKey", "00000000-0000-0000-0000-000000000000");
        long before = agents.count();
        ResponseEntity<JsonNode> r = post(n);
        assertThat(r.getStatusCode().value()).isEqualTo(400);
        assertThat(r.getBody().path("message").asText()).contains("ключ API ОФД");
        assertThat(agents.count()).isEqualTo(before);
    }

    @Test
    @Order(5)
    void invalidFileExplainsWhatIsWrong() {
        ObjectNode n = mapper.valueToTree(file("bad-0001", "Плохой", "short", List.of("http://x y")));
        n.put("port", 0);
        ResponseEntity<JsonNode> r = post(n);
        assertThat(r.getStatusCode().value()).isEqualTo(400);
        String msg = r.getBody().path("message").asText();
        assertThat(msg).contains("Файл регистрации не прошёл проверку").contains("Токен агента").contains("Порт агента").contains("Неверный адрес агента");

        ObjectNode other = mapper.valueToTree(file("bad-0002", "Чужой", agent.token(), List.of("127.0.0.1")));
        other.put("format", "something-else");
        ResponseEntity<JsonNode> r2 = post(other);
        assertThat(r2.getStatusCode().value()).isEqualTo(400);
        assertThat(r2.getBody().path("message").asText()).contains("Это не файл регистрации агента");
    }

    @Test
    @Order(6)
    void multipartUploadWithBomWorksAndUnreachableAgentIsStillCreatedWithWarning() throws Exception {
        byte[] json = mapper.writeValueAsBytes(file("upload-0001", "Агент без связи", agent.token(),
                List.of("192.0.2.2")));
        byte[] withBom = new byte[json.length + 3];
        withBom[0] = (byte) 0xEF;
        withBom[1] = (byte) 0xBB;
        withBom[2] = (byte) 0xBF;
        System.arraycopy(json, 0, withBom, 3, json.length);
        LinkedMultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new ByteArrayResource(withBom) {
            @Override
            public String getFilename() {
                return "agent-registration.json";
            }
        });
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.MULTIPART_FORM_DATA);
        ResponseEntity<JsonNode> r = rest.postForEntity("/api/admin/agents/import-file", new HttpEntity<>(form, h),
                JsonNode.class);
        assertThat(r.getStatusCode().value()).isEqualTo(200);
        assertThat(r.getBody().path("created").asBoolean()).isTrue();
        assertThat(r.getBody().path("reachable").asBoolean()).isFalse();
        assertThat(r.getBody().path("warnings").get(0).asText()).contains("не ответил");

        LinkedMultiValueMap<String, Object> junk = new LinkedMultiValueMap<>();
        junk.add("file", new ByteArrayResource("не json".getBytes(StandardCharsets.UTF_8)) {
            @Override
            public String getFilename() {
                return "x.json";
            }
        });
        ResponseEntity<JsonNode> bad = rest.postForEntity("/api/admin/agents/import-file", new HttpEntity<>(junk, h),
                JsonNode.class);
        assertThat(bad.getStatusCode().value()).isEqualTo(400);
        assertThat(bad.getBody().path("message").asText()).contains("Это не JSON");
    }
}
