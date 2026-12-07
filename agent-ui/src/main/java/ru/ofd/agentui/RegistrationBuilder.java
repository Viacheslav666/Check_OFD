package ru.ofd.agentui;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import ru.ofd.marking.contract.AgentApi;
import ru.ofd.marking.contract.OfdTime;
import ru.ofd.marking.contract.AgentOrgDto;
import ru.ofd.marking.contract.AgentRegistrationDto;

/**
 * Файл регистрации агента для центра (agent-registration.json). Ключа API ОФД в нём нет — только адрес, порт,
 * токен агента, ID и юрлица (ИНН + название).
 */
public final class RegistrationBuilder {
    private RegistrationBuilder() {
    }

    public static final String UI_VERSION = OfdTime.ZONED_AGENT_VERSION;

    /**
     * @param names ИНН → название (из локального API агента или из проверки ключа); может быть пустым
     */
    public static AgentRegistrationDto build(AgentConfig c, Map<String, String> names, List<String> addresses,
                                             String hostName, String agentVersion) {
        if (c.token == null || c.token.isBlank()) {
            throw new IllegalStateException("В agent.yml нет токена агента (agent.token) — переустановите агента или задайте токен");
        }
        List<AgentOrgDto> orgs = new ArrayList<>();
        for (String inn : c.inns) orgs.add(new AgentOrgDto(inn, names == null ? null : names.get(inn)));
        return new AgentRegistrationDto(AgentRegistrationDto.FORMAT, AgentRegistrationDto.FORMAT_VERSION,
                c.agentId == null || c.agentId.isBlank() ? fallbackId(c, hostName) : c.agentId,
                c.agentName == null || c.agentName.isBlank() ? hostName : c.agentName,
                hostName, sortForCentral(addresses, c.allowedIps), c.port, false, c.token, null, orgs,
                agentVersion == null ? UI_VERSION : agentVersion, AgentApi.VERSION, c.allowedIps,
                OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString());
    }

    /**
     * Агент, установленный до v2.2, может не иметь agent.id: тогда ID выводится из имени компьютера, порта и папки —
     * он одинаков при каждом сохранении файла, и центр узнаёт агента при повторном импорте.
     */
    static String fallbackId(AgentConfig c, String hostName) {
        String seed = "ofd-agent:" + (hostName == null ? "" : hostName.toLowerCase()) + ":" + c.port + ":"
                + c.installDir.toAbsolutePath().toString().toLowerCase();
        return java.util.UUID.nameUUIDFromBytes(seed.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }

    /** Адреса из той же /24-сети, что и IP центра, — первыми (центр достучится до них вернее). */
    static List<String> sortForCentral(List<String> addresses, List<String> centralIps) {
        List<String> out = new ArrayList<>(addresses);
        out.sort(Comparator.comparingInt((String a) -> -sharedPrefix(a, centralIps)));
        return out;
    }

    private static int sharedPrefix(String addr, List<String> central) {
        int best = 0;
        String[] a = addr.split("\\.");
        for (String c : central == null ? List.<String>of() : central) {
            String[] b = c.split("/")[0].split("\\.");
            int n = 0;
            while (n < Math.min(a.length, b.length) && n < 4 && a[n].equals(b[n])) n++;
            best = Math.max(best, n);
        }
        return best;
    }

    /** IPv4-адреса этой машины без loopback/APIPA. */
    public static List<String> localAddresses() {
        List<String> out = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && !a.isLoopbackAddress() && !a.isLinkLocalAddress()) {
                        out.add(a.getHostAddress());
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return out.stream().distinct().toList();
    }

    public static String hostName() {
        String h = System.getenv("COMPUTERNAME");
        if (h != null && !h.isBlank()) return h;
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return "agent";
        }
    }

    /** Названия юрлиц из локального API агента (если служба уже работает). */
    public static Map<String, String> namesFromStatus(JsonNode status) {
        Map<String, String> m = new LinkedHashMap<>();
        if (status == null) return m;
        for (JsonNode o : status.path("orgs")) {
            if (o.hasNonNull("name") && !o.get("name").asText().isBlank()) m.put(o.path("inn").asText(), o.get("name").asText());
        }
        return m;
    }

    public static void write(AgentRegistrationDto r, Path file) throws Exception {
        ObjectMapper m = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
        Files.createDirectories(file.toAbsolutePath().getParent());
        Files.writeString(file, m.writeValueAsString(r), StandardCharsets.UTF_8);
    }
}
