package ru.ofd.marking.security;

/** Вырезает известные секреты из строки, прежде чем она попадёт в лог или ответ. */
public final class SecretRedactor {
    private SecretRedactor() {
    }

    public static String redact(String message, String... secrets) {
        if (message == null || message.isEmpty() || secrets == null) {
            return message;
        }
        String out = message;
        for (String secret : secrets) {
            if (secret != null && secret.length() >= 4) {
                out = out.replace(secret, "***");
            }
        }
        return out;
    }
}
