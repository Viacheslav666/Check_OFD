package ru.ofd.marking.supervisors;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/** Поддельный Matrix-сервер для тестов: никакие сообщения реальным людям не уходят. */
public class FakeHomeserver implements AutoCloseable {

    public record Call(String method, String path, String body, String auth) {
    }

    public static final String BOT = "@bot_ofd:fake.local";

    private final HttpServer server;
    public final List<Call> calls = new CopyOnWriteArrayList<>();
    public volatile String direct;
    public final Set<String> forbiddenRooms = ConcurrentHashMap.newKeySet();
    /** Все личные комнаты (!dm…) отвечают 403. */
    public volatile boolean forbiddenAll;
    private final AtomicInteger rooms = new AtomicInteger();

    public FakeHomeserver() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public void reset() {
        calls.clear();
        direct = null;
        forbiddenRooms.clear();
        forbiddenAll = false;
    }

    /** Сообщения, отправленные в комнату (тело JSON). */
    public List<String> messagesTo(String roomId) {
        String enc = java.net.URLEncoder.encode(roomId, StandardCharsets.UTF_8);
        return calls.stream()
                .filter(c -> c.path().contains("/rooms/") && c.path().contains("/send/"))
                .filter(c -> c.path().contains("/rooms/" + enc + "/") || c.path().contains("/rooms/" + roomId + "/"))
                .map(Call::body).toList();
    }

    public List<Call> calls(String method, String pathPart) {
        return calls.stream().filter(c -> c.method().equals(method) && c.path().contains(pathPart)).toList();
    }

    private void handle(HttpExchange ex) throws IOException {
        String method = ex.getRequestMethod();
        String path = ex.getRequestURI().getRawPath();
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        calls.add(new Call(method, path, body, ex.getRequestHeaders().getFirst("Authorization")));
        String decoded = URLDecoder.decode(path, StandardCharsets.UTF_8);
        int code = 200;
        String out = "{}";
        if (path.endsWith("/account/whoami")) {
            out = "{\"user_id\":\"" + BOT + "\"}";
        } else if (decoded.contains("/account_data/m.direct")) {
            if ("GET".equals(method)) {
                if (direct == null) {
                    code = 404;
                    out = "{\"errcode\":\"M_NOT_FOUND\"}";
                } else {
                    out = direct;
                }
            } else {
                direct = body;
            }
        } else if (path.endsWith("/createRoom")) {
            out = "{\"room_id\":\"!dm" + rooms.incrementAndGet() + ":fake.local\"}";
        } else if (decoded.contains("/send/")) {
            String room = decoded.substring(decoded.indexOf("/rooms/") + 7, decoded.indexOf("/send/"));
            if ((forbiddenAll && room.startsWith("!dm")) || forbiddenRooms.contains(room)) {
                code = 403;
                out = "{\"errcode\":\"M_FORBIDDEN\"}";
            } else {
                out = "{\"event_id\":\"$e" + calls.size() + "\"}";
            }
        } else {
            code = 404;
        }
        byte[] bytes = out.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(code, bytes.length);
        ex.getResponseBody().write(bytes);
        ex.close();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
