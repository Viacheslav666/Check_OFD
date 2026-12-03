package ru.ofd.marking.contract;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Проверка файла регистрации агента (общая для центра, установщика и тестов). */
public final class AgentRegistrations {
    private AgentRegistrations() {
    }

    private static final Pattern INN = Pattern.compile("^\\d{10}(\\d{2})?$");
    private static final Pattern HOST = Pattern.compile(
            "^(\\d{1,3}(\\.\\d{1,3}){3}|\\[?[0-9a-fA-F:]+\\]?|[A-Za-z0-9]([A-Za-z0-9-]{0,62})(\\.[A-Za-z0-9]([A-Za-z0-9-]{0,62}))*)$");
    private static final Pattern UUIDISH = Pattern.compile("^[A-Za-z0-9-]{8,64}$");

    /** Имена полей, по которым видно, что в файл попал ключ ОФД (такой файл отклоняем). */
    private static final List<String> FORBIDDEN_KEYS = List.of("apikey", "api-key", "api_key", "authtoken", "ofdkey",
            "ofd-api-key", "ofdapikey");

    /** @return пустой список — файл годится; иначе понятные человеку ошибки */
    public static List<String> validate(AgentRegistrationDto r) {
        List<String> err = new ArrayList<>();
        if (r == null) {
            err.add("Файл пустой или это не JSON");
            return err;
        }
        if (!AgentRegistrationDto.FORMAT.equals(r.format())) {
            err.add("Это не файл регистрации агента (format должен быть «" + AgentRegistrationDto.FORMAT + "»)");
            return err;
        }
        if (r.formatVersion() == null || r.formatVersion() < 1 || r.formatVersion() > AgentRegistrationDto.FORMAT_VERSION) {
            err.add("Неподдерживаемая версия файла: " + r.formatVersion() + " (поддерживается до "
                    + AgentRegistrationDto.FORMAT_VERSION + ")");
        }
        if (r.agentId() == null || !UUIDISH.matcher(r.agentId()).matches()) {
            err.add("Нет ID агента (agentId)");
        }
        if (r.agentName() == null || r.agentName().isBlank() || r.agentName().trim().length() > 100) {
            err.add("Имя агента: от 1 до 100 символов");
        }
        if (r.addresses() == null || r.addresses().isEmpty()) {
            err.add("Нет адреса агента (addresses)");
        } else {
            for (String a : r.addresses()) {
                if (a == null || !HOST.matcher(a.trim()).matches()) err.add("Неверный адрес агента: " + a);
            }
        }
        if (r.port() == null || r.port() < 1 || r.port() > 65535) err.add("Порт агента должен быть от 1 до 65535");
        if (r.token() == null || r.token().trim().length() < 16) err.add("Токен агента: не меньше 16 символов");
        if (r.orgs() != null) {
            for (AgentOrgDto o : r.orgs()) {
                if (o == null || o.inn() == null || !INN.matcher(o.inn()).matches()) {
                    err.add("Неверный ИНН юрлица: " + (o == null ? null : o.inn()));
                }
            }
        }
        return err;
    }

    /** true — в JSON есть поле, похожее на ключ API ОФД (на любом уровне вложенности). */
    public static boolean containsOfdKey(JsonNode node) {
        if (node == null) return false;
        if (node.isObject()) {
            Iterator<String> names = node.fieldNames();
            while (names.hasNext()) {
                String n = names.next();
                if (FORBIDDEN_KEYS.contains(n.toLowerCase(Locale.ROOT))) return true;
                if (containsOfdKey(node.get(n))) return true;
            }
        } else if (node.isArray()) {
            for (JsonNode c : node) if (containsOfdKey(c)) return true;
        }
        return false;
    }
}
