package ru.ofd.marking.notify;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import ru.ofd.marking.security.SecretRedactor;

@Service
public class MatrixSender {

    private static final Logger log = LoggerFactory.getLogger(MatrixSender.class);

    private final MatrixTransport transport;
    private final ObjectMapper mapper;

    public MatrixSender(MatrixTransport transport, ObjectMapper mapper) {
        this.transport = transport;
        this.mapper = mapper;
    }

    /** До трёх попыток. В журнал пишется только HTTP-код, без токена и текста ошибки сети, если она может его содержать. */
    public boolean send(String homeserver, String roomId, String token, String text) {
        if (homeserver == null || homeserver.isBlank() || roomId == null || roomId.isBlank()
                || token == null || token.isBlank() || text == null) {
            log.warn("Matrix: отправка пропущена, не заданы адрес, комната или токен");
            return false;
        }
        String json;
        try {
            json = mapper.writeValueAsString(Map.of("msgtype", "m.text", "body", text));
        } catch (Exception e) {
            log.warn("Matrix: не удалось собрать сообщение");
            return false;
        }
        String base = homeserver.endsWith("/") ? homeserver.substring(0, homeserver.length() - 1) : homeserver;
        String url = base + "/_matrix/client/v3/rooms/"
                + URLEncoder.encode(roomId, StandardCharsets.UTF_8)
                + "/send/m.room.message/ofd-" + UUID.randomUUID();
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                int code = transport.post(URI.create(url), token, json);
                if (code >= 200 && code < 300) {
                    log.info("Matrix: отправлено, HTTP {}", code);
                    return true;
                }
                log.warn("Matrix: ошибка отправки, HTTP {}, попытка {}", code, attempt);
                if (code > 0 && code != 429 && code < 500) {
                    return false;
                }
            } catch (Exception e) {
                log.warn("Matrix: ошибка отправки, попытка {}, {}", attempt,
                        SecretRedactor.redact(e.getClass().getSimpleName(), token));
            }
            try {
                Thread.sleep(attempt * 200L);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }
}
