package ru.ofd.agentui;

import java.net.InetAddress;
import java.util.List;
import java.util.regex.Pattern;

/** Проверка белого списка IP (то же, что Assert-IpOrCidr в скриптах): IPv4/IPv6, можно с маской /N. */
public final class IpList {
    private IpList() {
    }

    private static final Pattern V4 = Pattern.compile("^(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}$");

    /** @return null — всё верно; иначе текст ошибки для человека */
    public static String validate(List<String> entries) {
        if (entries == null || entries.isEmpty()) return "Укажите хотя бы один IP центрального сервера";
        for (String e : entries) {
            String addr = e;
            Integer prefix = null;
            int slash = e.indexOf('/');
            if (slash >= 0) {
                addr = e.substring(0, slash);
                try {
                    prefix = Integer.parseInt(e.substring(slash + 1));
                } catch (NumberFormatException ex) {
                    return "Неверная маска: " + e;
                }
            }
            boolean v4 = V4.matcher(addr).matches();
            boolean v6 = !v4 && addr.contains(":") && addr.matches("^[0-9a-fA-F:.]+$") && parses(addr);
            if (!v4 && !v6) return "Неверный IP-адрес: " + e + " (пример: 192.168.31.196 или 10.10.50.0/24)";
            if (prefix != null && (prefix < 0 || prefix > (v4 ? 32 : 128))) return "Неверная маска: " + e;
        }
        return null;
    }

    private static boolean parses(String literal) {
        try {
            InetAddress.getByName(literal);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
