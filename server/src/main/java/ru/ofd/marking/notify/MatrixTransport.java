package ru.ofd.marking.notify;

import java.net.URI;

public interface MatrixTransport {
    /** HTTP-код ответа. Тело и заголовок авторизации наружу не возвращаются. */
    int post(URI uri, String accessToken, String jsonBody) throws Exception;
}
