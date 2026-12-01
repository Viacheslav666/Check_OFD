package ru.ofd.marking.service;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import ru.ofd.marking.contract.AgentOrgDto;
import ru.ofd.marking.domain.entity.OrgName;
import ru.ofd.marking.domain.repo.OrgNameRepository;

/**
 * Названия юрлиц для людей: везде, где центр показывает юрлицо, — название из ОФД (присылают агенты в статусе и
 * в файле регистрации), а ИНН — только если названия ещё нет. Кэш в памяти + таблица org_name.
 */
@Service
public class OrgNameRegistry {
    private static final Logger log = LoggerFactory.getLogger(OrgNameRegistry.class);

    private final OrgNameRepository repo;
    private final Map<String, String> cache = new ConcurrentHashMap<>();
    private volatile boolean loaded;

    public OrgNameRegistry(OrgNameRepository repo) {
        this.repo = repo;
    }

    private void ensureLoaded() {
        if (loaded) return;
        synchronized (this) {
            if (loaded) return;
            try {
                repo.findAll().forEach(o -> cache.put(o.getInn(), o.getName()));
            } catch (Exception e) {
                log.warn("Названия юрлиц не загружены: {}", e.getMessage());
            }
            loaded = true;
        }
    }

    public String name(String inn) {
        if (inn == null) return null;
        ensureLoaded();
        return cache.get(inn);
    }

    /** Название, а без него — «ИНН …». */
    public String label(String inn) {
        return AgentOrgDto.label(inn, name(inn));
    }

    public List<AgentOrgDto> withNames(Collection<AgentOrgDto> orgs) {
        if (orgs == null) return List.of();
        return orgs.stream().map(o -> new AgentOrgDto(o.inn(),
                o.name() != null && !o.name().isBlank() ? o.name() : name(o.inn()))).toList();
    }

    /** Запомнить названия, присланные агентом. */
    public void rememberAll(Collection<AgentOrgDto> orgs) {
        if (orgs == null) return;
        ensureLoaded();
        for (AgentOrgDto o : orgs) {
            if (o == null || o.inn() == null || o.name() == null || o.name().isBlank()) continue;
            String n = o.name().trim();
            if (n.length() > 500) n = n.substring(0, 500);
            if (n.equals(cache.get(o.inn()))) continue;
            try {
                OrgName e = repo.findById(o.inn()).orElseGet(() -> new OrgName(o.inn(), null));
                e.setName(n);
                e.setUpdatedAt(Instant.now());
                repo.save(e);
                cache.put(o.inn(), n);
                log.info("Юрлицо ИНН {}: «{}»", o.inn(), n);
            } catch (Exception ex) {
                log.warn("Не удалось сохранить название юрлица ИНН {}: {}", o.inn(), ex.getMessage());
            }
        }
    }
}
