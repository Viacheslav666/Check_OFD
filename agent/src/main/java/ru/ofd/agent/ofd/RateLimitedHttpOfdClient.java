package ru.ofd.agent.ofd;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import ru.ofd.marking.contract.OfdTime;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import ru.ofd.agent.config.OfdProperties;
import ru.ofd.marking.ofd.dto.OfdEnvelope;
import ru.ofd.marking.ofd.dto.OfdKktDto;
import ru.ofd.marking.ofd.dto.OfdKktErrorSummaryDto;
import ru.ofd.marking.ofd.dto.OfdReceiptDto;
import ru.ofd.marking.ofd.dto.OfdReceiptErrorDto;

@Component
@ConditionalOnProperty(name = "ofd.mode", havingValue = "live")
public class RateLimitedHttpOfdClient implements OfdApiClient {

    private static final Logger log = LoggerFactory.getLogger(RateLimitedHttpOfdClient.class);

    private final OfdProperties props;
    private final ObjectMapper mapper;
    private final RateLimitEvents rateLimits;
    private final OfdSleeper sleeper;
    private volatile HttpClient http;
    private volatile int httpConnectSeconds = -1;
    private final AtomicLong lastReceiptsInfoAt = new AtomicLong(0);

    public RateLimitedHttpOfdClient(OfdProperties props, ObjectMapper mapper) {
        this(props, mapper, null, OfdSleeper.SYSTEM);
    }

    @Autowired
    public RateLimitedHttpOfdClient(OfdProperties props, ObjectMapper mapper, RateLimitEvents rateLimits) {
        this(props, mapper, rateLimits, OfdSleeper.SYSTEM);
    }

    public RateLimitedHttpOfdClient(OfdProperties props, ObjectMapper mapper, RateLimitEvents rateLimits,
                                    OfdSleeper sleeper) {
        this.props = props;
        this.mapper = mapper;
        this.rateLimits = rateLimits;
        this.sleeper = sleeper == null ? OfdSleeper.SYSTEM : sleeper;
        props.getInns().forEach(RateLimitedHttpOfdClient::validateInn);
        if (props.getApiKey() == null || props.getApiKey().isBlank()) {
            throw new IllegalStateException("OFD_API_KEY не задан: в режиме live агенту нужен ключ API ОФД");
        }
    }

    @Override
    public List<OfdKktDto> listKkts(String inn) {
        validateInn(inn);
        throttle();
        String url = props.getBaseUrl() + "/api/integration/v2/inn/" + enc(inn)
                + "/kkts?AuthToken=" + enc(props.getApiKey());
        return get(url, new TypeReference<OfdEnvelope<List<OfdKktDto>>>() {});
    }

    @Override
    public List<OfdReceiptDto> receiptsInfo(String inn, String rnm, Instant from, Instant to) {
        validateInn(inn);
        throttle();
        ZoneId zone = props.kktZone(inn);
        String url = props.getBaseUrl() + "/api/integration/v2/inn/" + enc(inn)
                + "/kkt/" + enc(rnm) + "/receipts-info"
                + "?dateFrom=" + enc(OfdTime.formatQuery(from, zone))
                + "&dateTo=" + enc(OfdTime.formatQuery(to, zone))
                + "&AuthToken=" + enc(props.getApiKey());
        List<OfdReceiptDto> data = get(url, new TypeReference<OfdEnvelope<List<OfdReceiptDto>>>() {});
        int threshold = props.getTruncationWarnThreshold();
        if (data != null && threshold > 0 && data.size() > threshold) {
            log.warn("ККТ {}: receipts-info вернул {} чеков — возможна обрезка (порог {})", rnm, data.size(), threshold);
        }
        return data == null ? List.of() : data;
    }

    @Override
    public List<OfdKktErrorSummaryDto> kktsErrors(Instant from, Instant to) {
        throttle();
        ZoneId zone = props.kktZone(null);
        String url = props.getBaseUrl() + "/api/integration/v2/kkts/errors"
                + "?DateFrom=" + enc(OfdTime.formatQuery(from, zone))
                + "&DateTo=" + enc(OfdTime.formatQuery(to, zone))
                + "&AuthToken=" + enc(props.getApiKey());
        List<OfdKktErrorSummaryDto> data = get(url, new TypeReference<OfdEnvelope<List<OfdKktErrorSummaryDto>>>() {});
        return data == null ? List.of() : data;
    }

    @Override
    public List<OfdReceiptErrorDto> receiptErrors(String rnm, Instant from, Instant to) {
        throttle();
        ZoneId zone = props.kktZone(null);
        String url = props.getBaseUrl() + "/api/integration/v2/kkt/" + enc(rnm) + "/receipts/errors"
                + "?DateFrom=" + enc(OfdTime.formatQuery(from, zone))
                + "&DateTo=" + enc(OfdTime.formatQuery(to, zone))
                + "&AuthToken=" + enc(props.getApiKey());
        List<OfdReceiptErrorDto> data = get(url, new TypeReference<OfdEnvelope<List<OfdReceiptErrorDto>>>() {});
        return data == null ? List.of() : data;
    }

    private void throttle() {
        long minGap = props.getRateLimitMs();
        while (true) {
            long now = System.currentTimeMillis();
            long last = lastReceiptsInfoAt.get();
            long wait = minGap - (now - last);
            if (wait <= 0 && lastReceiptsInfoAt.compareAndSet(last, now)) {
                return;
            }
            try {
                Thread.sleep(Math.max(wait, 50));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while rate-limiting", e);
            }
        }
    }

    private HttpClient http() {
        int seconds = Math.max(1, props.getConnectTimeoutSeconds());
        HttpClient current = http;
        if (current != null && httpConnectSeconds == seconds) return current;
        synchronized (this) {
            if (http == null || httpConnectSeconds != seconds) {
                httpConnectSeconds = seconds;
                http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(seconds)).build();
            }
            return http;
        }
    }

    private Duration readTimeout() {
        int seconds = props.getReadTimeoutSeconds();
        if (seconds <= 0) seconds = 60;
        return Duration.ofSeconds(seconds);
    }

    private <T> T get(String url, TypeReference<OfdEnvelope<T>> type) {
        int serverAttempt = 0;
        int rateLimitAttempt = 0;
        while (true) {
            if (Thread.currentThread().isInterrupted()) {
                throw new IllegalStateException("Вызов ОФД прерван");
            }
            try {
                HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                        .timeout(readTimeout())
                        .GET()
                        .header("Accept", "application/json")
                        .build();
                HttpResponse<String> resp = http().send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                int code = resp.statusCode();
                if (code == 200) {
                    OfdEnvelope<T> env = mapper.readValue(resp.body(), type);
                    if (env != null && env.isSuccess()) {
                        return env.getData() == null ? empty(type) : env.getData();
                    }
                    throw new OfdApiException(400, "OFD Status!=Success: " + mask(url));
                }
                if (code == 429) {
                    if (rateLimits != null) rateLimits.mark429();
                    List<Integer> steps = props.rateLimitBackoffSchedule();
                    if (rateLimitAttempt >= steps.size()) {
                        if (rateLimits != null) rateLimits.markGiveUp();
                        String msg = "ОФД HTTP 429: повторы исчерпаны, запрос оставлен до следующего запуска: " + mask(url);
                        log.warn(msg);
                        throw new OfdRateLimitException(msg);
                    }
                    Duration wait = delayFor429(resp, steps.get(rateLimitAttempt));
                    rateLimitAttempt++;
                    log.warn("ОФД HTTP 429 — пауза {} с, повтор {}/{}", wait.toSeconds(), rateLimitAttempt, steps.size());
                    sleeper.sleep(wait);
                    continue;
                }
                if (code >= 500) {
                    serverAttempt++;
                    if (serverAttempt > props.getMaxRetries()) {
                        throw new OfdApiException(code, "OFD retries exhausted for " + mask(url));
                    }
                    long sleep = props.getRetryBackoffMs() * serverAttempt;
                    log.warn("OFD HTTP {} — retry {} in {} ms", code, serverAttempt, sleep);
                    sleeper.sleep(Duration.ofMillis(Math.max(0, sleep)));
                    continue;
                }
                throw new OfdApiException(code, "OFD HTTP " + code + " for " + mask(url));
            } catch (OfdApiException e) {
                throw e;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Вызов ОФД прерван", e);
            } catch (Exception e) {
                serverAttempt++;
                if (serverAttempt > props.getMaxRetries()) {
                    if (isTransport(e)) {
                        throw new OfdNetworkException("Не удалось связаться с ОФД: " + e.getMessage()
                                + " (" + mask(url) + ")", e);
                    }
                    throw new OfdApiException(0, "OFD call failed: " + e.getMessage(), e);
                }
                try {
                    sleeper.sleep(Duration.ofMillis(Math.max(0, props.getRetryBackoffMs()) * serverAttempt));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Вызов ОФД прерван", ie);
                }
            }
        }
    }

    private Duration delayFor429(HttpResponse<String> resp, int fallbackSeconds) {
        Duration fallback = Duration.ofSeconds(Math.max(0, fallbackSeconds));
        Optional<String> header = resp.headers().firstValue("Retry-After");
        if (header.isEmpty() || header.get().isBlank()) return fallback;
        Optional<Duration> parsed = RetryAfter.parse(header.get(), Instant.now());
        if (parsed.isEmpty()) {
            log.warn("Заголовок Retry-After не распознан, пауза по расписанию {} с", fallback.toSeconds());
            return fallback;
        }
        Duration cap = Duration.ofSeconds(Math.max(0, props.getRetryAfterCapSeconds()));
        Duration wait = RetryAfter.cap(parsed.get(), cap);
        if (parsed.get().compareTo(cap) > 0) {
            log.info("Retry-After {} с ограничен потолком {} с", parsed.get().toSeconds(), cap.toSeconds());
        }
        return wait;
    }

    private static boolean isTransport(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof HttpTimeoutException || current instanceof InterruptedException) return true;
            if (current instanceof IOException && !(current instanceof JsonProcessingException)) return true;
            current = current.getCause();
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private <T> T empty(TypeReference<OfdEnvelope<T>> type) {
        return (T) Collections.emptyList();
    }

    private static String enc(String v) {
        return URLEncoder.encode(v == null ? "" : v, StandardCharsets.UTF_8);
    }

    private String mask(String url) {
        return url.replaceAll("AuthToken=[^&]*", "AuthToken=***");
    }

    public static void validateInn(String inn) {
        if (inn == null || !inn.matches("^\\d{10}(\\d{2})?$")) {
            throw new IllegalArgumentException("ИНН должен содержать 10 или 12 цифр: " + inn);
        }
    }
}
