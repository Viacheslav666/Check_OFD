package ru.ofd.marking.security;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import ru.ofd.marking.IntegrationTestBase;
import ru.ofd.marking.agents.AgentAdminService;
import ru.ofd.marking.domain.TradePointKey;
import ru.ofd.marking.domain.entity.Kkt;
import ru.ofd.marking.domain.entity.TradePoint;
import ru.ofd.marking.domain.repo.KktRepository;
import ru.ofd.marking.domain.repo.ReceiptRepository;
import ru.ofd.marking.domain.repo.ReceiptTaraRepository;
import ru.ofd.marking.domain.repo.TradePointRepository;
import ru.ofd.marking.domain.tara.YakovlevCatalog;
import ru.ofd.marking.notify.MatrixSender;
import ru.ofd.marking.notify.MatrixTransport;
import ru.ofd.marking.ofd.dto.OfdReceiptDto;
import ru.ofd.marking.service.ReceiptIngestService;
import ru.ofd.marking.service.TaraReportService;

/** Своя H2: общая mem:central живёт на весь процесс и ломает счётчики агентов в соседнем тесте. */
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:rdp-matrix;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"
})
class RdpAndMatrixApiTest extends IntegrationTestBase {

    @Autowired TestRestTemplate rest;
    @Autowired JdbcTemplate jdbc;
    @Autowired TradePointRepository tradePoints;
    @Autowired KktRepository kkts;
    @Autowired ReceiptIngestService ingest;
    @Autowired ReceiptRepository receipts;
    @Autowired ReceiptTaraRepository tara;
    @Autowired TaraReportService reports;

    @Test
    void rdpPasswordIsEncryptedAndAbsentFromApiAndLogs() {
        String password = "rdp-sample-not-a-real-password";
        Logger logger = (Logger) LoggerFactory.getLogger(AgentAdminService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            Map<String, Object> body = Map.of(
                    "name", "RDP card",
                    "host", "10.0.0.8",
                    "port", 18500,
                    "token", "token-0123456789abcd",
                    "enabled", true,
                    "rdpHost", "10.1.1.8",
                    "rdpLogin", "operator",
                    "rdpPassword", password);
            ResponseEntity<String> created = rest.postForEntity("/api/admin/agents", body, String.class);
            assertThat(created.getStatusCode().value()).isEqualTo(201);
            assertThat(created.getBody()).doesNotContain(password).contains("\"rdpPasswordSet\":true").contains("10.1.1.8");
            String enc = jdbc.queryForObject("select rdp_password_enc from agent where name = 'RDP card'", String.class);
            assertThat(enc).startsWith("v1:").doesNotContain(password);
            String listed = rest.getForObject("/api/agents", String.class);
            assertThat(listed).doesNotContain(password).doesNotContain(enc);
            assertThat(appender.list).anyMatch(e -> e.getFormattedMessage().contains("реквизиты RDP обновлены"));
            assertThat(appender.list).noneMatch(e -> e.getFormattedMessage().contains(password));
            assertThat(appender.list).noneMatch(e -> e.getFormattedMessage().contains("operator"));
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void matrixTokenIsNotReturnedAndDigestContainsFd31782() {
        String token = "syt_sample_not_a_real_matrix_token";
        ResponseEntity<String> saved = rest.exchange("/api/admin/integrations", org.springframework.http.HttpMethod.PUT,
                new org.springframework.http.HttpEntity<>(Map.of(
                        "matrixEnabled", false,
                        "matrixHomeserver", "https://matrix.example",
                        "matrixRoomId", "!room:example",
                        "matrixToken", token,
                        "kafkaEnabled", false)),
                String.class);
        assertThat(saved.getStatusCode().value()).isEqualTo(200);
        assertThat(saved.getBody()).doesNotContain(token).contains("\"matrixTokenSet\":true");
        String enc = jdbc.queryForObject("select cipher_text from app_secret where secret_key = 'matrix_token'", String.class);
        assertThat(enc).doesNotContain(token).startsWith("v1:");

        TradePoint tp = new TradePoint();
        tp.setKeyHash(TradePointKey.hash("Ленина 95", "Сергиевск"));
        tp.setAddress("Сергиевск, Ленина 95");
        tp.setPlace("магазин");
        tp.setDisplayName("Сергиевск, Ленина 95");
        tp = tradePoints.save(tp);
        Kkt kkt = new Kkt();
        kkt.setRegNumber("00000000000031782");
        kkt.setTradePoint(tp);
        kkt.setInn(YakovlevCatalog.INN);
        kkt.setLastSeenAt(Instant.parse("2026-11-24T12:42:00Z"));
        kkt = kkts.save(kkt);

        OfdReceiptDto dto = new OfdReceiptDto();
        dto.setDocRawId("raw-fd-31782");
        dto.setUserInn(YakovlevCatalog.INN);
        dto.setKktRegNumber(kkt.getRegNumber());
        dto.setFnNumber("9999073178200001");
        dto.setDocNumber(31782L);
        dto.setDocDateTime("2026-11-24T16:42:00");
        dto.setCDateUtc("2026-11-24T12:42:30");
        dto.setOperationType("Income");
        dto.setTotalSumm(192000L);
        OfdReceiptDto.OfdItemDto item = new OfdReceiptDto.OfdItemDto();
        item.setName("пэт бут");
        item.setPrice(2400L);
        item.setQuantity(80d);
        item.setTotal(192000L);
        dto.setItems(java.util.List.of(item));
        assertThat(ingest.ingest(dto, kkt, null)).isTrue();
        assertThat(ingest.ingest(dto, kkt, null)).isFalse();

        var row = tara.findById(receipts.findByOfdRawId("raw-fd-31782").orElseThrow().getId()).orElseThrow();
        assertThat(row.getTaraClass()).isEqualTo("pet_over");
        assertThat(row.getPetCapacityLiters()).isEqualByComparingTo("240");
        assertThat(row.getBeerLiters()).isEqualByComparingTo("0");

        Instant from = Instant.parse("2026-11-24T16:00:00Z");
        Instant to = Instant.parse("2026-11-24T17:00:00Z");
        String digest = reports.hourlyText(from, to);
        assertThat(digest).contains("31782").contains("240").contains("pet_over").doesNotContain(token);

        MatrixTransport transport = (uri, accessToken, json) -> {
            assertThat(json).doesNotContain(accessToken);
            assertThat(uri.toString()).doesNotContain(accessToken);
            return 200;
        };
        assertThat(new MatrixSender(transport, new com.fasterxml.jackson.databind.ObjectMapper())
                .send("https://matrix.example", "!room:example", token, digest)).isTrue();
        assertThat(new BigDecimal("240")).isEqualByComparingTo("240");
    }
}
