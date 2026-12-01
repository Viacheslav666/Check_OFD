package ru.ofd.marking.supervisors;

import java.net.URI;

/**
 * Запрос к Matrix Client-Server API с телом ответа (нужно для createRoom, whoami, m.direct).
 * Токен уходит только в заголовок Authorization; в журнал и исключения не попадает.
 */
public interface MatrixHttp {

    record Response(int status, String body) {
        public boolean ok() {
            return status >= 200 && status < 300;
        }
    }

    Response exchange(String method, URI uri, String accessToken, String jsonBody) throws Exception;
}
