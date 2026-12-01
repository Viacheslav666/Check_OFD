package ru.ofd.agentui;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** Настройки агента из agent.yml (только чтение; запись — {@link #save}). */
public final class AgentConfig {
    public static final int DEFAULT_PORT = 18500;
    public static final String DEFAULT_CRON = "0 */15 * * * *";

    public final Path installDir;
    public String agentId = "";
    public String agentName = "";
    public String token = "";
    public int port = DEFAULT_PORT;
    public List<String> allowedIps = new ArrayList<>();
    public String apiKey = "";
    public List<String> inns = new ArrayList<>();
    public String cron = DEFAULT_CRON;
    public String mode = "live";
    public String baseUrl = "https://ofd.ru";

    public AgentConfig(Path installDir) {
        this.installDir = installDir;
    }

    public Path yml() {
        return installDir.resolve("agent.yml");
    }

    public Path dataDir() {
        return installDir.resolve("data");
    }

    public Path logFile() {
        return dataDir().resolve("ofd-agent.log");
    }

    public static AgentConfig load(Path installDir) throws Exception {
        AgentConfig c = new AgentConfig(installDir);
        Path f = c.yml();
        if (!Files.isRegularFile(f)) return c;
        String text = Files.readString(f, StandardCharsets.UTF_8);
        c.parse(text);
        if (c.token.isBlank()) {
            Path t = c.dataDir().resolve("agent-token.txt");
            if (Files.isRegularFile(t)) c.token = Files.readString(t, StandardCharsets.UTF_8).trim();
        }
        return c;
    }

    void parse(String text) {
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') text = text.substring(1);
        Object root = new Yaml(new SafeConstructor(new LoaderOptions())).load(text);
        if (!(root instanceof Map<?, ?> m)) return;
        Map<?, ?> server = map(m.get("server"));
        Map<?, ?> agent = map(m.get("agent"));
        Map<?, ?> ofd = map(m.get("ofd"));
        Object port = server.get("port");
        if (port != null && port.toString().matches("\\d+")) this.port = Integer.parseInt(port.toString());
        agentId = str(agent.get("id"));
        agentName = str(agent.get("name"));
        token = str(agent.get("token"));
        allowedIps = split(str(agent.containsKey("allowed-ips") ? agent.get("allowed-ips") : agent.get("allowedIps")));
        apiKey = str(ofd.containsKey("api-key") ? ofd.get("api-key") : ofd.get("apiKey"));
        inns = split(str(ofd.get("inn")));
        String cr = str(map(ofd.get("scheduler")).get("cron"));
        if (!cr.isBlank()) cron = cr;
        if (!str(ofd.get("mode")).isBlank()) mode = str(ofd.get("mode"));
        if (!str(ofd.get("base-url")).isBlank()) baseUrl = str(ofd.get("base-url"));
        if (token.contains("${")) token = "";
        if (apiKey.contains("${")) apiKey = "";
    }

    /**
     * Сохраняет ключ, ИНН, белый список и расписание в agent.yml точечной правкой (остальное не трогает).
     * Служба применяет изменения сама за ~10 секунд (горячая перезагрузка).
     */
    public static String patch(String text, String apiKey, List<String> inns, List<String> allowedIps, String cron) {
        String t = text;
        if (apiKey != null) t = YamlPatcher.set(t, "ofd.api-key", YamlPatcher.quote(apiKey.trim()));
        if (inns != null) t = YamlPatcher.set(t, "ofd.inn", YamlPatcher.quote(String.join(",", inns)));
        if (allowedIps != null) t = YamlPatcher.set(t, "agent.allowed-ips", YamlPatcher.quote(String.join(",", allowedIps)));
        if (cron != null) t = YamlPatcher.set(t, "ofd.scheduler.cron", YamlPatcher.quote(cron));
        return t;
    }

    public void save(String apiKey, List<String> inns, List<String> allowedIps, String cron) throws Exception {
        Path f = yml();
        String text = Files.isRegularFile(f) ? Files.readString(f, StandardCharsets.UTF_8) : "";
        String out = patch(text, apiKey, inns, allowedIps, cron);
        Path tmp = f.resolveSibling("agent.yml.tmp");
        Files.writeString(tmp, out, StandardCharsets.UTF_8);
        Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    /** Интервал в минутах для простых расписаний «каждые N минут/часов»; -1 — своё расписание. */
    public static int intervalMinutes(String cron) {
        if (cron == null) return -1;
        String c = cron.trim();
        var m = java.util.regex.Pattern.compile("^0 \\*/(\\d{1,2}) \\* \\* \\* \\*$").matcher(c);
        if (m.matches()) return Integer.parseInt(m.group(1));
        m = java.util.regex.Pattern.compile("^0 0 \\*/(\\d{1,2}) \\* \\* \\*$").matcher(c);
        if (m.matches()) return Integer.parseInt(m.group(1)) * 60;
        if (c.equals("0 * * * * *")) return 1;
        if (c.equals("0 0 * * * *")) return 60;
        return -1;
    }

    public static String cronForMinutes(int minutes) {
        if (minutes <= 0) throw new IllegalArgumentException("Интервал должен быть больше нуля");
        if (minutes < 60) return "0 */" + minutes + " * * * *";
        if (minutes % 60 != 0 || minutes / 60 > 23) throw new IllegalArgumentException("Интервал: до 59 минут или целое число часов до 23");
        return minutes == 60 ? "0 0 * * * *" : "0 0 */" + (minutes / 60) + " * * *";
    }

    static Map<?, ?> map(Object o) {
        return o instanceof Map<?, ?> m ? m : Map.of();
    }

    static String str(Object o) {
        return o == null ? "" : o.toString().trim();
    }

    public static List<String> split(String s) {
        if (s == null || s.isBlank()) return new ArrayList<>();
        return new ArrayList<>(Arrays.stream(s.split("[,;\\s]+")).map(String::trim).filter(x -> !x.isEmpty()).distinct().toList());
    }
}
