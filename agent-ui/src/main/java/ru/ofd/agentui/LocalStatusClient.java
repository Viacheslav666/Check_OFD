package ru.ofd.agentui;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** Состояние службы агента через локальное API http://127.0.0.1:порт/local/v1/status (без секретов). */
public class LocalStatusClient {

    public enum Health { OK, ERROR, UNKNOWN }

    /** Снимок состояния для трея. */
    public record Snapshot(Health health, String headline, String orgsText, Instant lastSuccess, String lastError,
                           JsonNode raw) {
    }

    private static final DateTimeFormatter HUMAN = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(ZoneId.systemDefault());

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final ObjectMapper mapper = new ObjectMapper();
    private final int port;

    public LocalStatusClient(int port) {
        this.port = port;
    }

    public JsonNode fetch() throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/local/v1/status"))
                .timeout(Duration.ofSeconds(5)).GET().build();
        HttpResponse<String> r = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() != 200) throw new IllegalStateException("HTTP " + r.statusCode());
        return mapper.readTree(r.body());
    }

    public Snapshot snapshot() {
        try {
            return interpret(fetch(), Instant.now());
        } catch (Exception e) {
            return new Snapshot(Health.ERROR, "Служба агента не отвечает (порт " + port + ")", "", null,
                    "Служба не запущена или ещё стартует", null);
        }
    }

    /**
     * Цвет значка: зелёный — последний сбор успешен и был недавно (не позже 3 интервалов);
     * красный — ошибка сбора или служба не отвечает; серый — данных ещё нет (первый сбор, служба стартует).
     */
    public static Snapshot interpret(JsonNode s, Instant now) {
        String orgs = s.path("orgsText").asText("");
        String err = s.hasNonNull("lastCollectError") ? s.get("lastCollectError").asText() : null;
        Instant last = s.hasNonNull("lastCollectSuccessAt") ? parse(s.get("lastCollectSuccessAt").asText()) : null;
        int interval = AgentConfig.intervalMinutes(s.path("cron").asText(AgentConfig.DEFAULT_CRON));
        long staleMin = 3L * (interval > 0 ? interval : 15) + 5;
        if (err != null && !err.isBlank()) {
            return new Snapshot(Health.ERROR, "Ошибка сбора чеков", orgs, last, err, s);
        }
        if (last == null) {
            return new Snapshot(Health.UNKNOWN, s.path("collecting").asBoolean() ? "Идёт первый сбор чеков…"
                    : "Сбор чеков ещё не выполнялся", orgs, null, null, s);
        }
        if (Duration.between(last, now).toMinutes() > staleMin) {
            return new Snapshot(Health.UNKNOWN, "Давно не было успешного сбора", orgs, last, null, s);
        }
        return new Snapshot(Health.OK, "Работает", orgs, last, null, s);
    }

    /** Подсказка значка (Windows обрезает до 127 символов). */
    public static String tooltip(Snapshot s) {
        StringBuilder b = new StringBuilder("Агент ОФД: ").append(s.headline());
        if (s.orgsText() != null && !s.orgsText().isBlank()) b.append("\n").append(s.orgsText());
        b.append("\nСинхронизация: ").append(s.lastSuccess() == null ? "ещё не было" : HUMAN.format(s.lastSuccess()));
        String t = b.toString();
        return t.length() > 127 ? t.substring(0, 126) + "…" : t;
    }

    public static String human(Instant i) {
        return i == null ? "—" : HUMAN.format(i);
    }

    static Instant parse(String v) {
        try {
            return Instant.parse(v);
        } catch (Exception e) {
            try {
                return Instant.ofEpochMilli((long) (Double.parseDouble(v) * 1000));
            } catch (Exception e2) {
                return null;
            }
        }
    }
}
