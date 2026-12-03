package ru.ofd.marking.agents;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import ru.ofd.marking.contract.AgentOrgDto;
import ru.ofd.marking.contract.AgentRegistrationDto;
import ru.ofd.marking.contract.AgentRegistrations;
import ru.ofd.marking.contract.AgentStatusDto;
import ru.ofd.marking.domain.entity.Agent;
import ru.ofd.marking.domain.repo.AgentRepository;
import ru.ofd.marking.service.OrgNameRegistry;

/**
 * «Добавить агента из файла»: файл agent-registration.json, который установщик агента кладёт в папку агента и на
 * рабочий стол (или кнопка «Сохранить файл регистрации» в трее / настройках агента).
 *
 * <p>Файл проверяется (формат, адреса, порт, токен, ИНН), файл с ключом ОФД отклоняется. Агент ищется по постоянному
 * ID (agentId): найден — обновляем адрес/порт/токен (переустановка), нет — по адресу и порту среди агентов, добавленных
 * вручную до v2.2, иначе создаём новую запись. Адрес выбирается первым отвечающим из списка файла, затем — проверка
 * связи (health + status с токеном).
 */
@Service
public class AgentRegistrationImportService {
    private static final Logger log = LoggerFactory.getLogger(AgentRegistrationImportService.class);
    private static final int MAX_ADDRESSES_TO_TRY = 4;

    private final AgentRepository repo;
    private final AgentHttpClient client;
    private final AgentAdminService admin;
    private final OrgNameRegistry orgNames;
    private final ObjectMapper mapper;

    public AgentRegistrationImportService(AgentRepository repo, AgentHttpClient client, AgentAdminService admin,
                                          OrgNameRegistry orgNames, ObjectMapper mapper) {
        this.repo = repo;
        this.client = client;
        this.admin = admin;
        this.orgNames = orgNames;
        this.mapper = mapper;
    }

    public Map<String, Object> importBytes(byte[] content) {
        if (content == null || content.length == 0) throw bad("Файл пустой");
        if (content.length > 64 * 1024) throw bad("Файл слишком большой для файла регистрации агента");
        JsonNode raw;
        try {
            String text = new String(content, java.nio.charset.StandardCharsets.UTF_8);
            if (text.startsWith("\uFEFF")) text = text.substring(1);
            raw = mapper.readTree(text);
        } catch (Exception e) {
            throw bad("Это не JSON. Нужен файл agent-registration.json с компьютера агента");
        }
        return importRegistration(raw);
    }

    public Map<String, Object> importRegistration(JsonNode raw) {
        if (raw == null || !raw.isObject()) throw bad("Это не файл регистрации агента (ожидается JSON-объект)");
        if (AgentRegistrations.containsOfdKey(raw)) {
            throw bad("В файле есть ключ API ОФД — такой файл не принимаем: ключ ОФД должен оставаться только на "
                    + "компьютере агента. Сохраните файл заново кнопкой «Сохранить файл регистрации» в агенте.");
        }
        AgentRegistrationDto dto;
        try {
            dto = mapper.treeToValue(raw, AgentRegistrationDto.class);
        } catch (Exception e) {
            throw bad("Не удалось прочитать файл регистрации: поля не того типа");
        }
        List<String> errors = AgentRegistrations.validate(dto);
        if (!errors.isEmpty()) {
            throw bad("Файл регистрации не прошёл проверку: " + String.join("; ", errors));
        }
        orgNames.rememberAll(dto.orgs());

        // 1. Какой из адресов агента отвечает центру
        List<Map<String, Object>> tried = new ArrayList<>();
        String chosen = null;
        for (String addr : dto.addresses()) {
            if (tried.size() >= MAX_ADDRESSES_TO_TRY) break;
            Agent probe = probe(dto, addr);
            Map<String, Object> t = new LinkedHashMap<>();
            t.put("address", addr);
            try {
                client.health(probe);
                t.put("reachable", true);
                tried.add(t);
                chosen = addr;
                break;
            } catch (Exception e) {
                t.put("reachable", false);
                t.put("error", e.getMessage());
                tried.add(t);
            }
        }
        List<String> warnings = new ArrayList<>();
        String host = chosen != null ? chosen : dto.addresses().get(0);
        if (chosen == null) {
            warnings.add("Агент не ответил ни по одному адресу из файла. Запись создана с адресом " + host
                    + " — проверьте, что служба запущена, а IP центра есть в списке разрешённых у агента"
                    + " (сейчас там: " + (dto.allowedIps() == null ? "—" : String.join(", ", dto.allowedIps())) + ").");
        }

        // 2. Создать или обновить запись
        boolean created;
        Agent a;
        Optional<Agent> byUid = repo.findByAgentUid(dto.agentId());
        Optional<Agent> byAddress = byUid.isPresent() ? Optional.empty() : repo.findAll().stream()
                .filter(x -> x.getAgentUid() == null && x.getPort() == dto.port()
                        && dto.addresses().stream().anyMatch(h -> h.equalsIgnoreCase(x.getHost())))
                .findFirst();
        if (byUid.isPresent() || byAddress.isPresent()) {
            a = byUid.orElseGet(byAddress::get);
            created = false;
            String oldUrl = a.baseUrl();
            a.setAgentUid(dto.agentId());
            a.setHost(host);
            a.setPort(dto.port());
            a.setUseTls(Boolean.TRUE.equals(dto.useTls()));
            a.setToken(dto.token().trim());
            if (!oldUrl.equals(a.baseUrl())) {
                a.setLastCursor(0);
                a.setAgentInstanceId(null);
            }
            a.setLastError(null);
            a.setUpdatedAt(Instant.now());
            log.info("Агент «{}» обновлён из файла регистрации: {}", a.getName(), a.baseUrl());
        } else {
            a = new Agent();
            created = true;
            a.setAgentUid(dto.agentId());
            a.setName(uniqueName(dto));
            a.setHost(host);
            a.setPort(dto.port());
            a.setUseTls(Boolean.TRUE.equals(dto.useTls()));
            a.setToken(dto.token().trim());
            a.setEnabled(true);
            a.setComment(comment(dto));
            log.info("Агент «{}» добавлен из файла регистрации: {}", a.getName(), a.baseUrl());
        }
        a = repo.save(a);

        // 3. Проверка связи (как кнопка «Проверить»)
        Map<String, Object> test = admin.test(a.getId());
        if (Boolean.TRUE.equals(test.get("ok")) && test.get("status") instanceof AgentStatusDto st) {
            // Юрлица и версия агента видны в списке сразу, до первого опроса
            orgNames.rememberAll(st.orgs());
            try {
                Agent fresh = repo.findById(a.getId()).orElseThrow();
                fresh.setLastStatusJson(mapper.writeValueAsString(st));
                repo.save(fresh);
            } catch (Exception e) {
                log.debug("Статус агента не сохранён: {}", e.getMessage());
            }
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("created", created);
        res.put("updated", !created);
        res.put("reachable", chosen != null);
        res.put("chosenAddress", host);
        res.put("triedAddresses", tried);
        res.put("orgs", dto.orgs() == null ? List.of() : orgNames.withNames(dto.orgs()));
        res.put("orgsText", AgentOrgDto.joinNames(dto.orgs() == null ? List.of() : orgNames.withNames(dto.orgs())));
        res.put("test", test);
        res.put("warnings", warnings);
        res.put("agent", admin.get(a.getId()));
        return res;
    }

    private static Agent probe(AgentRegistrationDto dto, String addr) {
        Agent p = new Agent();
        p.setName(dto.agentName());
        p.setHost(addr);
        p.setPort(dto.port());
        p.setUseTls(Boolean.TRUE.equals(dto.useTls()));
        p.setToken(dto.token());
        return p;
    }

    private String uniqueName(AgentRegistrationDto dto) {
        String base = dto.agentName().trim();
        if (repo.findByName(base).isEmpty()) return base;
        if (dto.hostName() != null && !dto.hostName().isBlank()) {
            String withHost = cut(base + " (" + dto.hostName().trim() + ")");
            if (repo.findByName(withHost).isEmpty()) return withHost;
        }
        for (int i = 2; i < 1000; i++) {
            String n = cut(base + " " + i);
            if (repo.findByName(n).isEmpty()) return n;
        }
        throw bad("Не удалось подобрать имя агента");
    }

    private static String cut(String s) {
        return s.length() <= 100 ? s : s.substring(0, 100);
    }

    private static String comment(AgentRegistrationDto dto) {
        StringBuilder sb = new StringBuilder("Добавлен из файла регистрации");
        if (dto.hostName() != null) sb.append(", компьютер ").append(dto.hostName());
        if (dto.orgs() != null && !dto.orgs().isEmpty()) sb.append(", ").append(AgentOrgDto.joinNames(dto.orgs()));
        sb.append(", ").append(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(ZoneId.systemDefault())
                .format(Instant.now()));
        return sb.toString();
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }
}
