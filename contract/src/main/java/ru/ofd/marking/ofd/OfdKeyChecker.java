package ru.ofd.marking.ofd;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import ru.ofd.marking.contract.OfdTime;
import ru.ofd.marking.ofd.dto.OfdEnvelope;
import ru.ofd.marking.ofd.dto.OfdKktDto;
import ru.ofd.marking.ofd.dto.OfdReceiptDto;

/**
 * Проверка ключа API ОФД.ру и поиск юрлиц, которые он обслуживает: ИНН, название (тег 1048 «Пользователь»
 * из последнего чека) и число касс. Используется установщиком, окном настроек и агентом (кэш названий).
 *
 * <p>Ключ передаётся только в запросах к ОФД и нигде не логируется; в тексте ошибок он замаскирован.
 * Между запросами выдерживается пауза (ограничение ОФД: не чаще 1 запроса в 1–2 с).
 */
public class OfdKeyChecker {

    /** Юрлицо, найденное по ключу. name == null — касс/чеков нет, название определить не удалось. */
    public record Org(String inn, String name, int kktCount) {
        public String displayName() {
            return name != null && !name.isBlank() ? name : "ИНН " + inn;
        }
    }

    /** Результат проверки. ok=false — error содержит понятное человеку описание. */
    public record Result(boolean ok, String error, List<Org> orgs) {
        public static Result fail(String error) {
            return new Result(false, error, List.of());
        }
    }

    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    private final String baseUrl;
    private final HttpClient http;
    private final ObjectMapper mapper;
    private final long pauseMs;
    private final Duration readTimeout;
    private long lastCallAt;

    public OfdKeyChecker(String baseUrl) {
        this(baseUrl, 2100);
    }

    public OfdKeyChecker(String baseUrl, long pauseMs) {
        this(baseUrl, pauseMs, Duration.ofSeconds(20), Duration.ofSeconds(60));
    }

    public OfdKeyChecker(String baseUrl, long pauseMs, Duration connectTimeout, Duration readTimeout) {
        this.baseUrl = (baseUrl == null || baseUrl.isBlank() ? "https://ofd.ru" : baseUrl).replaceAll("/+$", "");
        this.pauseMs = pauseMs;
        Duration connect = connectTimeout == null || connectTimeout.isZero() || connectTimeout.isNegative()
                ? Duration.ofSeconds(20) : connectTimeout;
        this.readTimeout = readTimeout == null || readTimeout.isZero() || readTimeout.isNegative()
                ? Duration.ofSeconds(60) : readTimeout;
        this.http = HttpClient.newBuilder().connectTimeout(connect)
                .followRedirects(HttpClient.Redirect.NORMAL).build();
        this.mapper = new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    }

    /**
     * @param apiKey ключ API из ЛК ОФД
     * @param inns   ИНН, которые надо проверить обязательно (можно пусто: тогда ИНН берутся из списка касс ключа)
     */
    public Result check(String apiKey, List<String> inns) {
        if (apiKey == null || apiKey.isBlank()) return Result.fail("Введите ключ API ОФД");
        String key = apiKey.trim();
        if (key.length() < 8 || key.contains(" ")) return Result.fail("Ключ выглядит неверно: проверьте, что скопирован целиком");
        for (String i : inns == null ? List.<String>of() : inns) {
            if (!i.matches("^\\d{10}(\\d{2})?$")) return Result.fail("Неверный ИНН: " + i + " (нужно 10 или 12 цифр)");
        }
        Map<String, List<OfdKktDto>> byInn = new LinkedHashMap<>();
        try {
            List<OfdKktDto> all = get("/api/integration/v2/kkts?AuthToken=" + enc(key), new TypeReference<>() {});
            for (OfdKktDto k : all) {
                String inn = k.getInn();
                if (inn != null && !inn.isBlank()) byInn.computeIfAbsent(inn.trim(), x -> new ArrayList<>()).add(k);
            }
        } catch (OfdHttpException e) {
            if (e.status == 401 || e.status == 403) return Result.fail(keyRejected(e.status));
            // Метод «все кассы» может быть недоступен — тогда работаем только по указанным ИНН.
            if (inns == null || inns.isEmpty()) return Result.fail(e.getMessage());
        } catch (Exception e) {
            return Result.fail(networkError(e));
        }
        for (String inn : inns == null ? List.<String>of() : inns) {
            if (byInn.containsKey(inn)) continue;
            try {
                byInn.put(inn, new ArrayList<>(get("/api/integration/v2/inn/" + enc(inn) + "/kkts?AuthToken=" + enc(key),
                        new TypeReference<>() {})));
            } catch (OfdHttpException e) {
                if (e.status == 401 || e.status == 403) return Result.fail(keyRejected(e.status) + " (ИНН " + inn + ")");
                return Result.fail("ИНН " + inn + ": " + e.getMessage());
            } catch (Exception e) {
                return Result.fail(networkError(e));
            }
        }
        if (byInn.isEmpty()) {
            return Result.fail("Ключ принят, но ОФД не вернул ни одной кассы. Проверьте, что ключ выпущен в ЛК нужной организации");
        }
        List<Org> orgs = new ArrayList<>();
        for (Map.Entry<String, List<OfdKktDto>> e : byInn.entrySet()) {
            orgs.add(new Org(e.getKey(), findName(key, e.getKey(), e.getValue()).orElse(null), e.getValue().size()));
        }
        return new Result(true, null, orgs);
    }

    /** Название юрлица из последнего чека одной из касс (берём до двух касс с самыми свежими документами). */
    public Optional<String> findName(String apiKey, String inn, List<OfdKktDto> kkts) {
        List<OfdKktDto> sorted = kkts.stream()
                .filter(k -> k.getKktRegId() != null && !k.getKktRegId().isBlank())
                .sorted(Comparator.comparing((OfdKktDto k) -> parse(k.getLastDocOnKktDateTime()),
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(2).toList();
        for (OfdKktDto k : sorted) {
            LocalDateTime last = parse(k.getLastDocOnKktDateTime());
            LocalDateTime to = last != null ? last.plusDays(1) : LocalDateTime.now(OfdTime.KKT_ZONE).plusDays(1);
            LocalDateTime from = to.minusDays(last != null ? 3 : 30);
            try {
                List<OfdReceiptDto> rs = get("/api/integration/v2/inn/" + enc(inn) + "/kkt/" + enc(k.getKktRegId())
                        + "/receipts-info?dateFrom=" + enc(ISO.format(from)) + "&dateTo=" + enc(ISO.format(to))
                        + "&AuthToken=" + enc(apiKey), new TypeReference<>() {});
                Optional<String> n = rs.stream().map(OfdReceiptDto::getUser)
                        .filter(u -> u != null && !u.isBlank()).map(String::trim).findFirst();
                if (n.isPresent()) return n;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            } catch (Exception ignored) {
                if (Thread.currentThread().isInterrupted()) return Optional.empty();
                // название — не критично: без него покажем ИНН
            }
        }
        return Optional.empty();
    }

    private <T> List<T> get(String path, TypeReference<OfdEnvelope<List<T>>> type) throws Exception {
        pause();
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(readTimeout)
                .header("Accept", "application/json").GET().build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        int code = resp.statusCode();
        if (code != 200) {
            throw new OfdHttpException(code, code == 429 ? "ОФД просит подождать (HTTP 429), повторите через минуту"
                    : "ОФД ответил HTTP " + code);
        }
        OfdEnvelope<List<T>> env = mapper.readValue(resp.body(), type);
        if (env == null || !env.isSuccess()) {
            String msg = env != null && env.getErrors() != null && !env.getErrors().isEmpty()
                    ? String.join("; ", env.getErrors()) : "Status != Success";
            if (msg.toLowerCase().contains("token") || msg.toLowerCase().contains("auth")) {
                throw new OfdHttpException(401, keyRejected(401));
            }
            throw new OfdHttpException(400, "ОФД вернул ошибку: " + mask(msg));
        }
        return env.getData() == null ? List.of() : env.getData();
    }

    private void pause() throws InterruptedException {
        long wait = pauseMs - (System.currentTimeMillis() - lastCallAt);
        if (lastCallAt > 0 && wait > 0) Thread.sleep(wait);
        lastCallAt = System.currentTimeMillis();
    }

    private static String keyRejected(int status) {
        return "ОФД не принял ключ (HTTP " + status + "): ключ неверный, отозван или выпущен без доступа к API";
    }

    private static String networkError(Exception e) {
        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return "Нет связи с ОФД (" + mask(m) + "). Проверьте интернет и прокси на этой машине";
    }

    static String mask(String s) {
        return s == null ? null : s.replaceAll("AuthToken=[^&\\s]*", "AuthToken=***");
    }

    private static LocalDateTime parse(String v) {
        if (v == null || v.isBlank()) return null;
        try {
            return LocalDateTime.parse(v.length() > 19 ? v.substring(0, 19) : v);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String enc(String v) {
        return URLEncoder.encode(v, StandardCharsets.UTF_8);
    }

    static final class OfdHttpException extends Exception {
        final int status;

        OfdHttpException(int status, String message) {
            super(message);
            this.status = status;
        }
    }
}
