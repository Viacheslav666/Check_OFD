package ru.ofd.agent.ofd;

/** Сеть или таймаут: сбор этого запуска останавливается, следующий тик заберёт пропущенное окно. */
public class OfdNetworkException extends OfdApiException {
    public OfdNetworkException(String message, Throwable cause) {
        super(0, message, cause);
    }
}
