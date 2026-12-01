package ru.ofd.marking.client;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public class ApiClient {

    private final ClientConfig config;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    public ApiClient(ClientConfig config) {
        this.config = config;
    }

    public Instant from() {
        return Instant.now().minusSeconds(config.getPeriodDays() * 86400L);
    }

    public Instant to() {
        return Instant.now().plusSeconds(3600);
    }

    public List<Map<String, Object>> tradePoints() {
        return getList("/api/trade-points?from=" + enc(from()) + "&to=" + enc(to()));
    }

    public List<Map<String, Object>> worst(double threshold) {
        return getList("/api/trade-points/worst?from=" + enc(from()) + "&to=" + enc(to())
                + "&threshold=" + threshold);
    }

    public List<Map<String, Object>> groups() {
        return getList("/api/groups?from=" + enc(from()) + "&to=" + enc(to()));
    }

    public List<Map<String, Object>> matrix() {
        return getList("/api/matrix?from=" + enc(from()) + "&to=" + enc(to()));
    }

    public JsonNode receipts(Long tpId, boolean markedOnly, String name, int page) {
        StringBuilder q = new StringBuilder("/api/receipts?from=" + enc(from()) + "&to=" + enc(to())
                + "&markedOnly=" + markedOnly + "&page=" + page + "&size=50");
        if (tpId != null) q.append("&tradePointId=").append(tpId);
        if (name != null && !name.isBlank()) q.append("&nameContains=").append(encRaw(name));
        return getJson(q.toString());
    }

    public JsonNode receipt(long id) {
        return getJson("/api/receipts/" + id);
    }

    public Map<String, String> settings() {
        return get(new TypeReference<>() {}, "/api/settings");
    }

    public Map<String, String> updateSettings(Map<String, String> body) {
        return put(new TypeReference<>() {}, "/api/settings", body);
    }

    public JsonNode syncStatus() {
        return getJson("/api/sync/status");
    }

    public void triggerSync() {
        post("/api/sync/trigger", "{}");
    }

    // ---------- Агенты (ЛК приложения) ----------

    public List<Map<String, Object>> agents() {
        return getList("/api/agents");
    }

    public JsonNode createAgent(Map<String, Object> body) {
        return send("POST", "/api/admin/agents", body);
    }

    public JsonNode updateAgent(long id, Map<String, Object> body) {
        return send("PUT", "/api/admin/agents/" + id, body);
    }

    public void deleteAgent(long id) {
        send("DELETE", "/api/admin/agents/" + id, null);
    }

    /** «Добавить агента из файла»: содержимое agent-registration.json (центр проверит файл и связь с агентом). */
    public JsonNode importAgent(JsonNode registration) {
        return send("POST", "/api/admin/agents/import", registration);
    }

    public JsonNode testAgent(long id) {
        return send("POST", "/api/admin/agents/" + id + "/test", null);
    }

    public JsonNode pollAgent(long id) {
        return send("POST", "/api/admin/agents/" + id + "/poll", null);
    }

    public JsonNode resetAgentCursor(long id) {
        return send("POST", "/api/admin/agents/" + id + "/reset-cursor", null);
    }

    public JsonNode taraSummary() {
        return getJson("/api/tara/summary?from=" + enc(from()) + "&to=" + enc(to()));
    }

    public List<Map<String, Object>> taraByPoint() {
        return getList("/api/tara/by-trade-point?from=" + enc(from()) + "&to=" + enc(to()));
    }

    public JsonNode taraReceipts(String inn, String taraClass) {
        StringBuilder q = new StringBuilder("/api/tara/receipts?from=" + enc(from()) + "&to=" + enc(to()) + "&size=200");
        if (inn != null && !inn.isBlank()) q.append("&inn=").append(encRaw(inn.trim()));
        if (taraClass != null && !taraClass.isBlank()) q.append("&class=").append(encRaw(taraClass.trim()));
        return getJson(q.toString());
    }

    public List<Map<String, Object>> petVolumes() {
        return getList("/api/pet-volumes");
    }

    public List<Map<String, Object>> unknownPet() {
        return getList("/api/tara/unknown");
    }

    public JsonNode savePetVolume(Map<String, Object> body, Long id) {
        return id == null ? send("POST", "/api/admin/pet-volumes", body) : send("PUT", "/api/admin/pet-volumes/" + id, body);
    }

    public void recomputeTara() {
        send("POST", "/api/admin/pet-volumes/recompute", Map.of());
    }

    public JsonNode integrations() {
        return getJson("/api/admin/integrations");
    }

    public JsonNode saveIntegrations(Map<String, Object> body) {
        return send("PUT", "/api/admin/integrations", body);
    }

    public JsonNode matrixTest() {
        return send("POST", "/api/admin/integrations/matrix-test", Map.of());
    }

    private JsonNode send(String method, String path, Object body) {
        try {
            String json = body == null ? "{}" : mapper.writeValueAsString(body);
            HttpResponse<String> resp = http.send(request(method, path, json), HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) {
                String msg = resp.body();
                try {
                    JsonNode err = mapper.readTree(resp.body());
                    if (err.hasNonNull("message") && !err.get("message").asText().isBlank()) {
                        msg = err.get("message").asText();
                    }
                } catch (Exception ignored) {
                }
                throw new IllegalStateException("HTTP " + resp.statusCode() + ": " + msg);
            }
            return resp.body() == null || resp.body().isBlank() ? mapper.createObjectNode() : mapper.readTree(resp.body());
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Ошибка запроса " + path + ": " + e.getMessage(), e);
        }
    }

    // ---------- Сводка «По юрлицам / По ТТ» ----------

    /** view: trade-points | legal-entities. Пустые параметры не передаются. */
    public List<Map<String, Object>> summary(String view, Instant from, Instant to, String inn, String sort, String dir) {
        return getList("/api/summary/" + view + "?" + summaryQuery(from, to, inn, sort, dir));
    }

    public byte[] summaryExport(String view, String format, Instant from, Instant to, String inn, String sort, String dir) {
        return summaryExport(view, format, from, to, inn, sort, dir, null);
    }

    /** supervisorId: null — все, 0 — без супервайзера (только для разреза «По ТТ»). */
    public List<Map<String, Object>> summary(String view, Instant from, Instant to, String inn, String sort, String dir,
                                             Long supervisorId) {
        return getList("/api/summary/" + view + "?" + summaryQuery(from, to, inn, sort, dir) + supervisorParam(view, supervisorId));
    }

    public byte[] summaryExport(String view, String format, Instant from, Instant to, String inn, String sort, String dir,
                                Long supervisorId) {
        return getBytes("/api/summary/export?view=" + view + "&format=" + format + "&"
                + summaryQuery(from, to, inn, sort, dir) + supervisorParam(view, supervisorId));
    }

    public static String supervisorParam(String view, Long supervisorId) {
        return supervisorId == null || !"trade-points".equals(view) ? "" : "&supervisorId=" + supervisorId;
    }

    // ---------- Супервайзеры и точки монитора ЕСМ ----------

    public List<Map<String, Object>> supervisors() {
        return getList("/api/supervisors");
    }

    public JsonNode saveSupervisor(Long id, Map<String, Object> body) {
        return id == null ? send("POST", "/api/supervisors", body) : send("PUT", "/api/supervisors/" + id, body);
    }

    public void deleteSupervisor(long id) {
        send("DELETE", "/api/supervisors/" + id, null);
    }

    public JsonNode testSupervisorDm(long id) {
        return send("POST", "/api/supervisors/" + id + "/test-dm", Map.of());
    }

    public JsonNode supervisorSettings() {
        return getJson("/api/supervisors/settings");
    }

    public JsonNode saveSupervisorSettings(Map<String, Object> body) {
        return send("PUT", "/api/supervisors/settings", body);
    }

    /** supervisorId: null — все ТТ, 0 — без супервайзера. */
    public List<Map<String, Object>> pointAssignments(Long supervisorId) {
        return getList("/api/trade-points/assignments" + (supervisorId == null ? "" : "?supervisorId=" + supervisorId));
    }

    public JsonNode assignPoints(List<Long> tradePointIds, Long supervisorId) {
        Map<String, Object> body = new java.util.HashMap<>();
        body.put("tradePointIds", tradePointIds);
        body.put("supervisorId", supervisorId);
        return send("POST", "/api/trade-points/assign", body);
    }

    public JsonNode esmImportStatus() {
        return getJson("/api/trade-points/esm-import");
    }

    public JsonNode saveEsmImportSettings(Map<String, Object> body) {
        return send("PUT", "/api/trade-points/esm-import/settings", body);
    }

    public JsonNode runEsmImport() {
        return send("POST", "/api/trade-points/esm-import/run", Map.of());
    }

    public List<Map<String, Object>> esmPoints(boolean unmatchedOnly) {
        return getList("/api/trade-points/esm-points" + (unmatchedOnly ? "?unmatched=true" : ""));
    }

    public JsonNode linkEsmPoint(long esmPointId, Long tradePointId) {
        Map<String, Object> body = new java.util.HashMap<>();
        body.put("tradePointId", tradePointId);
        return send("POST", "/api/trade-points/esm-points/" + esmPointId + "/link", body);
    }

    /** Файл со списком точек (xlsx/csv) — multipart «file». */
    public JsonNode importEsmFile(String filename, byte[] data) {
        try {
            String boundary = "----ofd" + java.util.UUID.randomUUID().toString().replace("-", "");
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            String safe = filename.replaceAll("[\\r\\n\"]", "_");
            out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + safe
                    + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            out.write(data);
            out.write(("\r\n--" + boundary + "--\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(trimSlash(config.getServerUrl())
                            + "/api/trade-points/esm-import?full=false"))
                    .timeout(Duration.ofSeconds(120))
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray()));
            if (config.getApiKey() != null && !config.getApiKey().isBlank()) {
                b.header("X-Api-Key", config.getApiKey());
            }
            HttpResponse<String> resp = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) {
                String msg = resp.body();
                try {
                    JsonNode err = mapper.readTree(resp.body());
                    if (err.hasNonNull("message")) {
                        msg = err.get("message").asText();
                    }
                } catch (Exception ignored) {
                }
                throw new IllegalStateException("HTTP " + resp.statusCode() + ": " + msg);
            }
            return mapper.readTree(resp.body());
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Ошибка загрузки файла: " + e.getMessage(), e);
        }
    }

    public JsonNode summaryMethod() {
        return getJson("/api/summary/method");
    }

    public static String summaryQuery(Instant from, Instant to, String inn, String sort, String dir) {
        StringBuilder q = new StringBuilder("from=" + enc(from) + "&to=" + enc(to));
        if (inn != null && !inn.isBlank()) q.append("&inn=").append(encRaw(inn.trim()));
        if (sort != null && !sort.isBlank()) q.append("&sort=").append(encRaw(sort));
        if (dir != null && !dir.isBlank()) q.append("&dir=").append(encRaw(dir));
        return q.toString();
    }

    public byte[] export(String type) {
        return getBytes("/api/export/" + type + "?from=" + enc(from()) + "&to=" + enc(to()));
    }

    private List<Map<String, Object>> getList(String path) {
        return get(new TypeReference<>() {}, path);
    }

    private <T> T get(TypeReference<T> type, String path) {
        try {
            HttpResponse<String> resp = http.send(request("GET", path, null), HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) {
                throw new IllegalStateException("HTTP " + resp.statusCode() + ": " + resp.body());
            }
            return mapper.readValue(resp.body(), type);
        } catch (Exception e) {
            throw new IllegalStateException("Ошибка запроса " + path + ": " + e.getMessage(), e);
        }
    }

    private JsonNode getJson(String path) {
        try {
            HttpResponse<String> resp = http.send(request("GET", path, null), HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) {
                throw new IllegalStateException("HTTP " + resp.statusCode() + ": " + resp.body());
            }
            return mapper.readTree(resp.body());
        } catch (Exception e) {
            throw new IllegalStateException("Ошибка запроса " + path + ": " + e.getMessage(), e);
        }
    }

    private <T> T put(TypeReference<T> type, String path, Object body) {
        try {
            String json = mapper.writeValueAsString(body);
            HttpResponse<String> resp = http.send(request("PUT", path, json), HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) {
                throw new IllegalStateException("HTTP " + resp.statusCode() + ": " + resp.body());
            }
            return mapper.readValue(resp.body(), type);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void post(String path, String body) {
        try {
            HttpResponse<String> resp = http.send(request("POST", path, body), HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 400) {
                throw new IllegalStateException("HTTP " + resp.statusCode() + ": " + resp.body());
            }
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private byte[] getBytes(String path) {
        try {
            HttpResponse<byte[]> resp = http.send(request("GET", path, null), HttpResponse.BodyHandlers.ofByteArray());
            if (resp.statusCode() >= 400) {
                throw new IllegalStateException("HTTP " + resp.statusCode());
            }
            return resp.body();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private HttpRequest request(String method, String path, String body) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(trimSlash(config.getServerUrl()) + path))
                .timeout(Duration.ofSeconds(60));
        if (config.getApiKey() != null && !config.getApiKey().isBlank()) {
            b.header("X-Api-Key", config.getApiKey());
        }
        if ("GET".equals(method)) {
            return b.GET().build();
        }
        if ("DELETE".equals(method)) {
            return b.DELETE().build();
        }
        if ("PUT".equals(method)) {
            return b.header("Content-Type", "application/json")
                    .PUT(HttpRequest.BodyPublishers.ofString(body == null ? "{}" : body)).build();
        }
        return b.header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body == null ? "{}" : body)).build();
    }

    private static String trimSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private static String enc(Instant i) {
        return encRaw(i.toString());
    }

    private static String encRaw(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
