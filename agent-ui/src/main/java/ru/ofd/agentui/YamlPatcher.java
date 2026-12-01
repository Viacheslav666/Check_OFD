package ru.ofd.agentui;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Точечная правка agent.yml: меняет значение одного ключа и не трогает остальное (комментарии, порядок, другие
 * настройки). Те же правила, что у Set-AllowedIpsInYaml в AgentCommon.ps1: отступ 2 пробела, значения в одинарных кавычках.
 */
public final class YamlPatcher {
    private YamlPatcher() {
    }

    /** Значение в одинарных кавычках YAML. */
    public static String quote(String s) {
        return "'" + (s == null ? "" : s).replace("'", "''") + "'";
    }

    /**
     * @param text  содержимое файла
     * @param path  путь к ключу через точку: «agent.allowed-ips», «ofd.scheduler.cron»
     * @param value уже готовое YAML-значение (например, {@link #quote})
     */
    public static String set(String text, String path, String value) {
        String nl = text.contains("\r\n") ? "\r\n" : "\n";
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') text = text.substring(1);
        List<String> lines = new ArrayList<>(Arrays.asList(text.split("\r?\n", -1)));
        if (!lines.isEmpty() && lines.get(lines.size() - 1).isEmpty()) lines.remove(lines.size() - 1);
        String[] parts = path.split("\\.");
        int from = 0;
        int to = lines.size();
        for (int level = 0; level < parts.length; level++) {
            String indent = "  ".repeat(level);
            boolean last = level == parts.length - 1;
            int found = -1;
            for (int i = from; i < to; i++) {
                String l = lines.get(i);
                if (l.startsWith(indent + parts[level] + ":") && (level == 0 || !Character.isWhitespace(l.charAt(indent.length())))) {
                    found = i;
                    break;
                }
            }
            if (found < 0) {
                // ключа нет: дописываем недостающую ветку в конец текущего блока
                int insertAt = to;
                while (insertAt > from && lines.get(insertAt - 1).isBlank()) insertAt--;
                List<String> add = new ArrayList<>();
                for (int l2 = level; l2 < parts.length; l2++) {
                    String ind = "  ".repeat(l2);
                    add.add(l2 == parts.length - 1 ? ind + parts[l2] + ": " + value : ind + parts[l2] + ":");
                }
                lines.addAll(insertAt, add);
                return String.join(nl, lines) + nl;
            }
            if (last) {
                String l = lines.get(found);
                String comment = trailingComment(l.substring(l.indexOf(':') + 1));
                lines.set(found, indent + parts[level] + ": " + value + (comment.isEmpty() ? "" : "   " + comment));
                return String.join(nl, lines) + nl;
            }
            // границы блока этого раздела
            int end = found + 1;
            String childIndent = "  ".repeat(level + 1);
            while (end < to) {
                String l = lines.get(end);
                if (!l.isBlank() && !l.startsWith(childIndent) && !l.trim().startsWith("#")) break;
                end++;
            }
            from = found + 1;
            to = end;
        }
        return String.join(nl, lines) + nl;
    }

    /** Комментарий в конце строки (вне кавычек) или "". */
    static String trailingComment(String rest) {
        boolean sq = false;
        boolean dq = false;
        for (int i = 0; i < rest.length(); i++) {
            char c = rest.charAt(i);
            if (c == '\'' && !dq) sq = !sq;
            else if (c == '"' && !sq) dq = !dq;
            else if (c == '#' && !sq && !dq && (i == 0 || Character.isWhitespace(rest.charAt(i - 1)))) {
                return rest.substring(i).trim();
            }
        }
        return "";
    }
}
