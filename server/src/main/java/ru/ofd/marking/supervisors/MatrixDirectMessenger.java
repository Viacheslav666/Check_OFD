package ru.ofd.marking.supervisors;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import ru.ofd.marking.security.SecretRedactor;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

/**
 * Личные сообщения супервайзеру от бота: находит или создаёт личную комнату (is_direct, приглашение
 * супервайзеру, отметка в m.direct бота), запоминает её id у супервайзера и отправляет текст (PUT /send).
 * Комната создаётся без шифрования — бот не умеет E2EE.
 */
@Service
public class MatrixDirectMessenger {

    private static final Logger log = LoggerFactory.getLogger(MatrixDirectMessenger.class);
    static final String ROOM_NAME = "ОФД: проблемные точки";

    private final MatrixHttp http;
    private final SupervisorDao dao;
    private final ObjectMapper mapper;
    private volatile String botUserId;
    private volatile String botUserFor;

    public MatrixDirectMessenger(MatrixHttp http, SupervisorDao dao, ObjectMapper mapper) {
        this.http = http;
        this.dao = dao;
        this.mapper = mapper;
    }

    /** true — сервер принял сообщение. */
    public boolean send(String homeserver, String token, Supervisor supervisor, String text) {
        if (blank(homeserver) || blank(token) || supervisor == null || text == null) {
            log.warn("Matrix ЛС: не заданы адрес сервера, токен или супервайзер");
            return false;
        }
        String base = homeserver.endsWith("/") ? homeserver.substring(0, homeserver.length() - 1) : homeserver;
        try {
            String room = supervisor.dmRoomId();
            if (blank(room)) {
                room = findOrCreateRoom(base, token, supervisor);
                if (room == null) {
                    return false;
                }
            }
            int code = sendText(base, token, room, text);
            if (code >= 200 && code < 300) {
                log.info("Matrix ЛС: отправлено супервайзеру id={}, HTTP {}", supervisor.id(), code);
                return true;
            }
            if (code == 403 || code == 404) {
                // бот выгнан или комната удалена — создаём новую один раз
                log.warn("Matrix ЛС: комната супервайзера id={} недоступна (HTTP {}), создаю новую", supervisor.id(), code);
                dao.setRoom(supervisor.id(), null);
                String fresh = createRoom(base, token, supervisor);
                if (fresh == null) {
                    return false;
                }
                code = sendText(base, token, fresh, text);
                return code >= 200 && code < 300;
            }
            log.warn("Matrix ЛС: ошибка отправки супервайзеру id={}, HTTP {}", supervisor.id(), code);
            return false;
        } catch (Exception e) {
            log.warn("Matrix ЛС: ошибка, {}", SecretRedactor.redact(e.getClass().getSimpleName(), token));
            return false;
        }
    }

    String findOrCreateRoom(String base, String token, Supervisor supervisor) throws Exception {
        String me = whoami(base, token);
        if (me != null) {
            JsonNode direct = directMap(base, token, me);
            JsonNode rooms = direct == null ? null : direct.get(supervisor.matrixUserId());
            if (rooms != null && rooms.isArray() && !rooms.isEmpty()) {
                String room = rooms.get(rooms.size() - 1).asText();
                dao.setRoom(supervisor.id(), room);
                log.info("Matrix ЛС: найдена личная комната супервайзера id={}", supervisor.id());
                return room;
            }
        }
        return createRoom(base, token, supervisor);
    }

    String createRoom(String base, String token, Supervisor supervisor) throws Exception {
        ObjectNode body = mapper.createObjectNode();
        body.put("preset", "trusted_private_chat");
        body.put("is_direct", true);
        body.put("name", ROOM_NAME);
        body.put("topic", "Уведомления центра ОФД по вашим торговым точкам");
        body.putArray("invite").add(supervisor.matrixUserId());
        MatrixHttp.Response r = http.exchange("POST", URI.create(base + "/_matrix/client/v3/createRoom"), token,
                mapper.writeValueAsString(body));
        if (!r.ok()) {
            log.warn("Matrix ЛС: не удалось создать комнату для супервайзера id={}, HTTP {}", supervisor.id(), r.status());
            return null;
        }
        String room = mapper.readTree(r.body()).path("room_id").asText("");
        if (room.isBlank()) {
            return null;
        }
        dao.setRoom(supervisor.id(), room);
        log.info("Matrix ЛС: создана личная комната для супервайзера id={}", supervisor.id());
        String me = whoami(base, token);
        if (me != null) {
            rememberDirect(base, token, me, supervisor.matrixUserId(), room);
        }
        return room;
    }

    private int sendText(String base, String token, String room, String text) throws Exception {
        String url = base + "/_matrix/client/v3/rooms/" + enc(room) + "/send/m.room.message/ofd-dm-" + UUID.randomUUID();
        String json = mapper.writeValueAsString(Map.of("msgtype", "m.text", "body", text));
        return http.exchange("PUT", URI.create(url), token, json).status();
    }

    private String whoami(String base, String token) throws Exception {
        if (botUserId != null && token.equals(botUserFor)) {
            return botUserId;
        }
        MatrixHttp.Response r = http.exchange("GET", URI.create(base + "/_matrix/client/v3/account/whoami"), token, null);
        if (!r.ok()) {
            log.warn("Matrix ЛС: whoami HTTP {}", r.status());
            return null;
        }
        String id = mapper.readTree(r.body()).path("user_id").asText("");
        if (id.isBlank()) {
            return null;
        }
        botUserId = id;
        botUserFor = token;
        return id;
    }

    private JsonNode directMap(String base, String token, String me) throws Exception {
        MatrixHttp.Response r = http.exchange("GET", directUri(base, me), token, null);
        if (r.status() == 404) {
            return mapper.createObjectNode();
        }
        if (!r.ok()) {
            return null;
        }
        return mapper.readTree(r.body());
    }

    private void rememberDirect(String base, String token, String me, String user, String room) throws Exception {
        JsonNode current = directMap(base, token, me);
        ObjectNode map = current instanceof ObjectNode o ? o : mapper.createObjectNode();
        ArrayNode rooms = map.has(user) && map.get(user).isArray() ? (ArrayNode) map.get(user) : map.putArray(user);
        boolean present = false;
        for (JsonNode n : rooms) {
            present |= room.equals(n.asText());
        }
        if (!present) {
            rooms.add(room);
        }
        MatrixHttp.Response r = http.exchange("PUT", directUri(base, me), token, mapper.writeValueAsString(map));
        if (!r.ok()) {
            log.warn("Matrix ЛС: m.direct не обновлён, HTTP {}", r.status());
        }
    }

    private static URI directUri(String base, String me) {
        return URI.create(base + "/_matrix/client/v3/user/" + enc(me) + "/account_data/m.direct");
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
