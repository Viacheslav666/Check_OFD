package ru.ofd.agent.ofd;

/** HTTP 429, повторы исчерпаны. Этот запрос в текущем запуске больше не повторяется. */
public class OfdRateLimitException extends OfdApiException {
    public OfdRateLimitException(String message) {
        super(429, message);
    }
}
