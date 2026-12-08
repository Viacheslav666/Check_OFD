package ru.ofd.agent.ofd;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import ru.ofd.agent.config.OfdProperties;

@WireMockTest
class RateLimitHandlingTest {

    private static final String INN = "7707083893";
    private static final String PATH = "/api/integration/v2/inn/" + INN + "/kkts";

    private OfdProperties props;
    private ObjectMapper mapper;
    private RecordingSleeper sleeper;
    private RateLimitEvents events;

    @BeforeEach
    void setUp(WireMockRuntimeInfo wm) {
        props = new OfdProperties();
        props.setMode(OfdProperties.Mode.live);
        props.setBaseUrl(wm.getHttpBaseUrl());
        props.setApiKey("test-secret-key");
        props.setInn(INN);
        props.setRateLimitMs(0);
        props.setMaxRetries(0);
        props.setRetryBackoffMs(0);
        props.setRateLimitBackoffSeconds("5,15,60");
        props.setRetryAfterCapSeconds(120);
        props.setConnectTimeoutSeconds(1);
        props.setReadTimeoutSeconds(60);
        mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        sleeper = new RecordingSleeper();
        events = new RateLimitEvents();
    }

    @Test
    void retryAfterSecondsIsHonouredInsteadOfTheDefaultPause() {
        pauseThenOk("retry-after-seconds", aResponse().withStatus(429).withHeader("Retry-After", "12"));
        assertThat(client().listKkts(INN)).isEmpty();
        assertThat(sleeper.sleeps).containsExactly(Duration.ofSeconds(12));
    }

    @Test
    void retryAfterHttpDateIsHonoured() {
        String soon = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(40));
        pauseThenOk("retry-after-date", aResponse().withStatus(429).withHeader("Retry-After", soon));
        assertThat(client().listKkts(INN)).isEmpty();
        assertThat(sleeper.sleeps).hasSize(1);
        assertThat(sleeper.sleeps.get(0).getSeconds()).isBetween(35L, 41L);
    }

    @Test
    void retryAfterAboveTheCapIsLimited() {
        pauseThenOk("retry-after-cap", aResponse().withStatus(429).withHeader("Retry-After", "500"));
        assertThat(client().listKkts(INN)).isEmpty();
        assertThat(sleeper.sleeps).containsExactly(Duration.ofSeconds(120));
    }

    @Test
    void missingRetryAfterUsesBackoffSequenceThenSucceeds() {
        stub429("backoff", "Started", "s2", null);
        stub429("backoff", "s2", "s3", null);
        stub429("backoff", "s3", "ok", null);
        stubFor(get(urlPathEqualTo(PATH)).inScenario("backoff").whenScenarioStateIs("ok")
                .willReturn(okJson("{\"Status\":\"Success\",\"Data\":[]}")));

        assertThat(client().listKkts(INN)).isEmpty();
        assertThat(sleeper.sleeps).containsExactly(Duration.ofSeconds(5), Duration.ofSeconds(15), Duration.ofSeconds(60));
        verify(4, getRequestedFor(urlPathEqualTo(PATH)));
    }

    @Test
    void givesUpAfterBackoffSequenceAndLogsIt() {
        stub429("give-up", "Started", "s2", null);
        stub429("give-up", "s2", "s3", null);
        stub429("give-up", "s3", "s4", null);
        stub429("give-up", "s4", null, null);

        Logger logger = (Logger) LoggerFactory.getLogger(RateLimitedHttpOfdClient.class);
        ListAppender<ILoggingEvent> app = new ListAppender<>();
        app.start();
        logger.addAppender(app);
        RateLimitedHttpOfdClient http = client();
        RateLimitEvents.State state = events.begin();
        try {
            assertThatThrownBy(() -> http.listKkts(INN)).isInstanceOf(OfdRateLimitException.class)
                    .hasMessageContaining("запрос оставлен до следующего запуска");
            assertThat(state.saw429()).isTrue();
            assertThat(state.gaveUp()).isTrue();
        } finally {
            events.end();
            logger.detachAppender(app);
        }
        assertThat(sleeper.sleeps).containsExactly(Duration.ofSeconds(5), Duration.ofSeconds(15), Duration.ofSeconds(60));
        verify(4, getRequestedFor(urlPathEqualTo(PATH)));
        assertThat(app.list).extracting(ILoggingEvent::getFormattedMessage)
                .anyMatch(m -> m.contains("429") && m.contains("оставлен до следующего запуска"));
        assertThat(String.join("\n", app.list.stream().map(ILoggingEvent::getFormattedMessage).toList()))
                .doesNotContain("test-secret-key");
    }

    @Test
    void readTimeoutOnHangingServerFailsFast() {
        props.setReadTimeoutSeconds(1);
        stubFor(get(urlPathEqualTo(PATH)).willReturn(okJson("{\"Status\":\"Success\",\"Data\":[]}")
                .withFixedDelay(15_000)));
        assertThatThrownBy(() -> assertTimeoutPreemptively(Duration.ofSeconds(8), () -> client().listKkts(INN)))
                .isInstanceOf(OfdNetworkException.class)
                .hasMessageContaining("timed out");
    }

    @Test
    void recoversAfterConnectFailure(WireMockRuntimeInfo wm) throws Exception {
        int closed;
        try (ServerSocket socket = new ServerSocket(0)) {
            closed = socket.getLocalPort();
        }
        props.setBaseUrl("http://127.0.0.1:" + closed);
        RateLimitedHttpOfdClient http = client();
        assertThatThrownBy(() -> http.listKkts(INN)).isInstanceOf(OfdNetworkException.class);

        props.setBaseUrl(wm.getHttpBaseUrl());
        stubFor(get(urlPathEqualTo(PATH)).willReturn(okJson("{\"Status\":\"Success\",\"Data\":[]}")));
        assertThat(http.listKkts(INN)).isEmpty();
    }

    @Test
    void connectTimeoutToUnreachableHostFailsFast() {
        props.setBaseUrl("http://192.0.2.1:81");
        props.setConnectTimeoutSeconds(1);
        assertThatThrownBy(() -> assertTimeoutPreemptively(Duration.ofSeconds(8), () -> client().listKkts(INN)))
                .isInstanceOf(OfdNetworkException.class);
    }

    private RateLimitedHttpOfdClient client() {
        return new RateLimitedHttpOfdClient(props, mapper, events, sleeper);
    }

    private static void pauseThenOk(String scenario, ResponseDefinitionBuilder tooMany) {
        stubFor(get(urlPathEqualTo(PATH)).inScenario(scenario).whenScenarioStateIs("Started")
                .willSetStateTo("ok").willReturn(tooMany));
        stubFor(get(urlPathEqualTo(PATH)).inScenario(scenario).whenScenarioStateIs("ok")
                .willReturn(okJson("{\"Status\":\"Success\",\"Data\":[]}")));
    }

    private static void stub429(String scenario, String from, String to, String retryAfter) {
        var spec = get(urlPathEqualTo(PATH)).inScenario(scenario).whenScenarioStateIs(from);
        if (to != null) spec = spec.willSetStateTo(to);
        ResponseDefinitionBuilder body = aResponse().withStatus(429).withBody("{\"Status\":\"Failed\"}");
        if (retryAfter != null) body = body.withHeader("Retry-After", retryAfter);
        stubFor(spec.willReturn(body));
    }

    private static final class RecordingSleeper implements OfdSleeper {
        private final List<Duration> sleeps = new ArrayList<>();

        @Override
        public void sleep(Duration duration) {
            sleeps.add(duration);
        }
    }
}
