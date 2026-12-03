package ru.ofd.marking.service;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import ru.ofd.marking.catalog.ParsedStore;
import ru.ofd.marking.catalog.StorePointMatcher;
import ru.ofd.marking.catalog.StoresByIpParser;
import ru.ofd.marking.domain.entity.Kkt;
import ru.ofd.marking.domain.entity.StorePoint;
import ru.ofd.marking.domain.entity.TradePoint;
import ru.ofd.marking.domain.repo.KktRepository;
import ru.ofd.marking.domain.repo.StorePointRepository;
import ru.ofd.marking.domain.repo.TradePointRepository;
import ru.ofd.marking.web.dto.StorePointDto;

@Service
public class StoreCatalogService implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StoreCatalogService.class);
    private static final String BUNDLED = "catalog/magaziny-po-ip.xlsx";

    private final StorePointRepository storePointRepository;
    private final TradePointRepository tradePointRepository;
    private final KktRepository kktRepository;
    private final StoresByIpParser parser = new StoresByIpParser();
    private final StorePointMatcher matcher = new StorePointMatcher();
    private final TransactionTemplate tx;

    private volatile List<ParsedStore> catalog = List.of();

    public StoreCatalogService(StorePointRepository storePointRepository,
                               TradePointRepository tradePointRepository,
                               KktRepository kktRepository,
                               PlatformTransactionManager transactionManager) {
        this.storePointRepository = storePointRepository;
        this.tradePointRepository = tradePointRepository;
        this.kktRepository = kktRepository;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Override
    public void run(ApplicationArguments args) {
        ClassPathResource resource = new ClassPathResource(BUNDLED);
        if (!resource.exists()) {
            log.warn("Каталог магазинов не найден: {}", BUNDLED);
            return;
        }
        try (InputStream in = resource.getInputStream()) {
            ImportResult result = importWorkbook(in);
            log.info("Каталог магазинов: {} точек, сопоставлено торговых точек ОФД: {}",
                    result.stores(), result.linkedTradePoints());
        } catch (Exception e) {
            log.error("Не удалось загрузить каталог магазинов", e);
        }
    }

    public ImportResult importWorkbook(InputStream in) throws IOException {
        byte[] bytes = in.readAllBytes();
        ImportResult result = tx.execute(status -> {
            try {
                return doImport(new ByteArrayInputStream(bytes));
            } catch (IOException e) {
                throw new IllegalStateException("Не удалось прочитать книгу магазинов", e);
            }
        });
        if (result == null) {
            throw new IllegalStateException("Импорт каталога не выполнен");
        }
        return result;
    }

    public StorePoint match(String address, String place, String kktName, String path) {
        return matcher.match(catalog, address, place, kktName, path)
                .map(ParsedStore::getId)
                .filter(id -> id != null)
                .map(storePointRepository::getReferenceById)
                .orElse(null);
    }

    @Transactional(readOnly = true)
    public List<StorePointDto> list() {
        Map<Long, List<String>> linked = new HashMap<>();
        for (TradePoint tp : tradePointRepository.findAll()) {
            if (tp.getStorePoint() != null && tp.getStorePoint().getId() != null) {
                linked.computeIfAbsent(tp.getStorePoint().getId(), id -> new ArrayList<>())
                        .add(tp.getDisplayName());
            }
        }
        return storePointRepository.findAll().stream()
                .sorted(Comparator.comparing(StorePoint::getSupervisorName).thenComparing(StorePoint::getLabel))
                .map(s -> new StorePointDto(
                        s.getId(),
                        s.getSupervisorName(),
                        s.getEntrepreneur(),
                        s.getLabel(),
                        s.getSettlement(),
                        s.getStoreNo(),
                        s.getHostCode(),
                        s.getHostName(),
                        List.copyOf(linked.getOrDefault(s.getId(), List.of()))))
                .toList();
    }

    private ImportResult doImport(InputStream in) throws IOException {
        List<ParsedStore> parsed = parser.parse(in);
        Map<String, StorePoint> existing = new HashMap<>();
        for (StorePoint point : storePointRepository.findAll()) {
            existing.put(point.getLabelKey(), point);
        }
        Map<String, StorePoint> byKey = new HashMap<>();
        for (ParsedStore parsedStore : parsed) {
            StorePoint entity = existing.get(parsedStore.getLabelKey());
            if (entity == null) {
                entity = new StorePoint();
                entity.setLabelKey(parsedStore.getLabelKey());
            }
            entity.setSupervisorName(parsedStore.getSupervisorName());
            entity.setEntrepreneur(parsedStore.getEntrepreneur());
            entity.setLabel(parsedStore.getLabel());
            entity.setSettlement(parsedStore.getSettlement());
            entity.setStoreNo(parsedStore.getStoreNo());
            entity.setHostCode(parsedStore.getHostCode());
            entity.setHostName(parsedStore.getHostName());
            entity.setAliases(parsedStore.getAliases());
            entity = storePointRepository.save(entity);
            parsedStore.setId(entity.getId());
            byKey.put(parsedStore.getLabelKey(), entity);
        }
        catalog = List.copyOf(parsed);

        int linked = 0;
        for (TradePoint tp : tradePointRepository.findAll()) {
            List<Kkt> kkts = kktRepository.findByTradePoint_Id(tp.getId());
            String names = join(kkts, true);
            String paths = join(kkts, false);
            Optional<ParsedStore> hit = matcher.match(catalog, tp.getAddress(), tp.getPlace(), names, paths);
            StorePoint linkedEntity = hit.map(h -> byKey.get(h.getLabelKey())).orElse(null);
            tp.setStorePoint(linkedEntity);
            if (linkedEntity != null) {
                linked++;
            }
        }
        tradePointRepository.flush();

        List<StorePoint> obsolete = existing.values().stream()
                .filter(point -> !byKey.containsKey(point.getLabelKey()))
                .toList();
        if (!obsolete.isEmpty()) {
            storePointRepository.deleteAll(obsolete);
        }
        return new ImportResult(parsed.size(), linked);
    }

    private static String join(List<Kkt> kkts, boolean names) {
        StringBuilder sb = new StringBuilder();
        for (Kkt kkt : kkts) {
            String value = names ? kkt.getName() : kkt.getLkPath();
            if (value == null || value.isBlank()) {
                continue;
            }
            if (!sb.isEmpty()) {
                sb.append(' ');
            }
            sb.append(value);
        }
        return sb.toString();
    }

    public record ImportResult(int stores, int linkedTradePoints) {
    }
}
