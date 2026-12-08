package ru.ofd.marking.web.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import ru.ofd.marking.export.TaraReceiptsExport;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import ru.ofd.marking.domain.entity.DraftNameRule;
import ru.ofd.marking.domain.entity.PetVolumeRule;
import ru.ofd.marking.domain.repo.DraftNameRuleRepository;
import ru.ofd.marking.domain.repo.PetVolumeRuleRepository;
import ru.ofd.marking.domain.tara.NameNorm;
import ru.ofd.marking.notify.MatrixSender;
import ru.ofd.marking.security.SecretStore;
import ru.ofd.marking.service.SettingsService;
import ru.ofd.marking.service.ReceiptColumnFilter;
import ru.ofd.marking.service.TaraReportService;
import ru.ofd.marking.service.TaraService;

@RestController
@RequestMapping("/api")
public class TaraController {

    private static final Logger log = LoggerFactory.getLogger(TaraController.class);

    private final TaraReportService reports;
    private final TaraService tara;
    private final PetVolumeRuleRepository volumes;
    private final DraftNameRuleRepository drafts;
    private final SettingsService settings;
    private final SecretStore secrets;
    private final MatrixSender matrix;

    public TaraController(TaraReportService reports, TaraService tara, PetVolumeRuleRepository volumes,
                          DraftNameRuleRepository drafts, SettingsService settings, SecretStore secrets,
                          MatrixSender matrix) {
        this.reports = reports;
        this.tara = tara;
        this.volumes = volumes;
        this.drafts = drafts;
        this.settings = settings;
        this.secrets = secrets;
        this.matrix = matrix;
    }

    @GetMapping("/tara/summary")
    public Map<String, Object> summary(
            @RequestParam(value = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(value = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(value = "inn", required = false) String inn,
            @RequestParam(value = "tradePointId", required = false) Long tradePointId) {
        Period p = period(from, to);
        return reports.summary(p.from, p.to, inn, tradePointId);
    }

    /** Список чеков; общее число строк под фильтром — в заголовке X-Total-Count. class=pet_no_beer — ПЭТ без пива; marked/plain/all_receipts — с маркировкой / без / все, включая чеки без расхождения тары. */
    @GetMapping("/tara/receipts")
    public ResponseEntity<List<Map<String, Object>>> receipts(
            @RequestParam(value = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(value = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(value = "inn", required = false) String inn,
            @RequestParam(value = "tradePointId", required = false) Long tradePointId,
            @RequestParam(value = "class", required = false) String taraClass,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "100") int size,
            // column filters of the monitor (all optional, joined with AND)
            @RequestParam(value = "timeFrom", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant timeFrom,
            @RequestParam(value = "timeTo", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant timeTo,
            @RequestParam(value = "tp", required = false) String tp,
            @RequestParam(value = "innLike", required = false) String innLike,
            @RequestParam(value = "doc", required = false) String doc,
            @RequestParam(value = "beerMin", required = false) BigDecimal beerMin,
            @RequestParam(value = "beerMax", required = false) BigDecimal beerMax,
            @RequestParam(value = "petMin", required = false) BigDecimal petMin,
            @RequestParam(value = "petMax", required = false) BigDecimal petMax,
            @RequestParam(value = "saldoMin", required = false) BigDecimal saldoMin,
            @RequestParam(value = "saldoMax", required = false) BigDecimal saldoMax,
            @RequestParam(value = "classes", required = false) String classes,
            @RequestParam(value = "marked", required = false) String marked,
            @RequestParam(value = "itemNorm", required = false) String itemNorm) {
        Period p = period(from, to);
        ReceiptColumnFilter columns = new ReceiptColumnFilter(timeFrom, timeTo, tp, innLike, doc,
                beerMin, beerMax, petMin, petMax, saldoMin, saldoMax,
                ReceiptColumnFilter.csv(classes), ReceiptColumnFilter.markedSet(marked));
        TaraReportService.ReceiptsPage result =
                reports.receiptsPage(p.from, p.to, inn, tradePointId, taraClass, page, Math.min(size, 500), columns, itemNorm);
        return ResponseEntity.ok()
                .header("X-Total-Count", String.valueOf(result.total()))
                .header("Access-Control-Expose-Headers", "X-Total-Count")
                .body(result.items());
    }

    /**
     * Выгрузка расхождений: все строки по тем же фильтрам, что и список (не страница).
     * Не больше {@link TaraReceiptsExport#LIMIT} строк; при обрезке — предупреждение в файле и заголовок X-Export-Truncated.
     */
    @GetMapping("/tara/receipts/export")
    public ResponseEntity<byte[]> exportReceipts(
            @RequestParam(value = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(value = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(value = "inn", required = false) String inn,
            @RequestParam(value = "tradePointId", required = false) Long tradePointId,
            @RequestParam(value = "class", required = false) String taraClass,
            @RequestParam(value = "format", defaultValue = "xlsx") String format,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "timeFrom", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant timeFrom,
            @RequestParam(value = "timeTo", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant timeTo,
            @RequestParam(value = "tp", required = false) String tp,
            @RequestParam(value = "innLike", required = false) String innLike,
            @RequestParam(value = "doc", required = false) String doc,
            @RequestParam(value = "beerMin", required = false) BigDecimal beerMin,
            @RequestParam(value = "beerMax", required = false) BigDecimal beerMax,
            @RequestParam(value = "petMin", required = false) BigDecimal petMin,
            @RequestParam(value = "petMax", required = false) BigDecimal petMax,
            @RequestParam(value = "saldoMin", required = false) BigDecimal saldoMin,
            @RequestParam(value = "saldoMax", required = false) BigDecimal saldoMax,
            @RequestParam(value = "classes", required = false) String classes,
            @RequestParam(value = "marked", required = false) String marked) {
        Period p = period(from, to);
        int cap = TaraReceiptsExport.LIMIT;
        int take = limit == null ? cap : Math.max(1, Math.min(cap, limit));
        ReceiptColumnFilter columns = new ReceiptColumnFilter(timeFrom, timeTo, tp, innLike, doc,
                beerMin, beerMax, petMin, petMax, saldoMin, saldoMax,
                ReceiptColumnFilter.csv(classes), ReceiptColumnFilter.markedSet(marked));
        TaraReportService.ReceiptsPage result =
                reports.receiptsPage(p.from, p.to, inn, tradePointId, taraClass, 0, take, columns, null);
        boolean truncated = result.total() > result.items().size();
        String note = TaraReceiptsExport.warning(result.total(), take, truncated);
        ZoneId zone = reports.zoneId();
        String fromDay = p.from.atZone(zone).toLocalDate().toString();
        String toDay = p.to.atZone(zone).minusNanos(1).toLocalDate().toString();
        String periodLabel = fromDay + " – " + toDay + " (" + zone.getId() + ")";
        String base = "ofd-mismatches-" + fromDay + "_" + toDay;
        byte[] body;
        String filename;
        MediaType type;
        if ("csv".equalsIgnoreCase(format)) {
            body = TaraReceiptsExport.csv(result.items(), note, zone);
            filename = base + ".csv";
            type = MediaType.parseMediaType("text/csv; charset=UTF-8");
        } else if ("xlsx".equalsIgnoreCase(format)) {
            body = TaraReceiptsExport.xlsx(result.items(), periodLabel, note, zone);
            filename = base + ".xlsx";
            type = MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        } else {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "format: xlsx или csv");
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString())
                .header("X-Export-Total", String.valueOf(result.total()))
                .header("X-Export-Limit", String.valueOf(take))
                .header("X-Export-Truncated", truncated ? "true" : "false")
                .header("Access-Control-Expose-Headers", "X-Export-Total, X-Export-Limit, X-Export-Truncated")
                .contentType(type)
                .body(body);
    }

    /** Почасовая сводка за день (часовой пояс центра): 24 строки и итог. */
    @GetMapping("/tara/hourly")
    public Map<String, Object> hourly(
            @RequestParam(value = "date", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(value = "inn", required = false) String inn) {
        LocalDate day = date == null ? LocalDate.now(reports.zoneId()) : date;
        return reports.hourly(day, inn);
    }

    @GetMapping("/tara/by-trade-point")
    public List<Map<String, Object>> byPoint(
            @RequestParam(value = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(value = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(value = "inn", required = false) String inn) {
        Period p = period(from, to);
        return reports.byTradePoint(p.from, p.to, inn);
    }

    @GetMapping("/tara/unknown")
    public List<Map<String, Object>> unknown() {
        return reports.unknown();
    }

    @GetMapping("/pet-volumes")
    public List<PetVolumeRule> volumes() {
        return volumes.findAllByOrderByInnAscNameNormAscPriceRublesAsc();
    }

    @PostMapping("/admin/pet-volumes")
    @ResponseStatus(HttpStatus.CREATED)
    public PetVolumeRule createVolume(@RequestBody PetVolumeRule body) {
        body.setId(null);
        return saveVolume(body);
    }

    @PutMapping("/admin/pet-volumes/{id}")
    public PetVolumeRule updateVolume(@PathVariable Long id, @RequestBody PetVolumeRule body) {
        if (!volumes.existsById(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Правило объёма не найдено");
        }
        body.setId(id);
        return saveVolume(body);
    }

    @DeleteMapping("/admin/pet-volumes/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteVolume(@PathVariable Long id) {
        volumes.deleteById(id);
        log.info("Справочник объёмов: правило удалено");
    }

    @PostMapping("/admin/pet-volumes/recompute")
    public Map<String, Object> recompute() {
        int n = tara.recomputeAll();
        return Map.of("recomputed", n);
    }

    @GetMapping("/draft-rules")
    public List<DraftNameRule> draftRules() {
        return drafts.findAllByOrderByPriorityAscIdAsc();
    }

    @PostMapping("/admin/draft-rules")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public DraftNameRule createDraft(@RequestBody DraftNameRule body) {
        body.setId(null);
        body.setUpdatedAt(Instant.now());
        if (body.getPattern() != null && !"DRAFT_REGEX".equals(body.getMatchKind())) {
            body.setPattern(NameNorm.normalize(body.getPattern()));
        }
        log.info("Правила разлива: добавлено");
        return drafts.save(body);
    }

    @PutMapping("/admin/draft-rules/{id}")
    @Transactional
    public DraftNameRule updateDraft(@PathVariable Long id, @RequestBody DraftNameRule body) {
        DraftNameRule row = drafts.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Правило разлива не найдено"));
        row.setMatchKind(body.getMatchKind());
        row.setPattern("DRAFT_REGEX".equals(body.getMatchKind()) ? body.getPattern() : NameNorm.normalize(body.getPattern()));
        row.setPriority(body.getPriority());
        row.setActive(body.isActive());
        row.setComment(body.getComment());
        row.setInn(body.getInn());
        row.setUpdatedAt(Instant.now());
        log.info("Правила разлива: изменено");
        return drafts.save(row);
    }

    @DeleteMapping("/admin/draft-rules/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteDraft(@PathVariable Long id) {
        drafts.deleteById(id);
        log.info("Правила разлива: удалено");
    }

    @GetMapping("/admin/integrations")
    public Map<String, Object> integrations() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("matrixEnabled", settings.flag("matrix_enabled", false));
        body.put("matrixHomeserver", settings.get("matrix_homeserver", ""));
        body.put("matrixRoomId", settings.get("matrix_room_id", ""));
        body.put("matrixTokenSet", secrets.present(SecretStore.MATRIX_TOKEN));
        body.put("digestMinute", settings.integer("matrix_digest_minute", 4));
        body.put("eodHour", settings.integer("matrix_eod_hour", 23));
        body.put("zone", settings.get("matrix_zone", "Europe/Samara"));
        body.put("alertLiters", settings.decimal("tara_alert_liters", "10"));
        body.put("toleranceLiters", settings.decimal("tara_tolerance_liters", "0.1"));
        body.put("underfillAsOk", settings.flag("tara_underfill_as_ok", false));
        body.put("includeReturns", settings.flag("tara_include_returns", false));
        body.put("kafkaEnabled", settings.flag("kafka_enabled", false));
        body.put("kafkaBootstrap", settings.get("kafka_bootstrap", ""));
        body.put("kafkaSecurityProtocol", settings.get("kafka_security_protocol", "PLAINTEXT"));
        body.put("kafkaSaslUsername", settings.get("kafka_sasl_username", ""));
        body.put("kafkaPasswordSet", secrets.present(SecretStore.KAFKA_PASSWORD));
        return body;
    }

    @PutMapping("/admin/integrations")
    public Map<String, Object> saveIntegrations(@RequestBody Map<String, Object> body) {
        Map<String, String> plain = new LinkedHashMap<>();
        put(plain, "matrix_enabled", bool(body.get("matrixEnabled")));
        put(plain, "matrix_homeserver", str(body.get("matrixHomeserver")));
        put(plain, "matrix_room_id", str(body.get("matrixRoomId")));
        put(plain, "matrix_digest_minute", str(body.get("digestMinute")));
        put(plain, "matrix_eod_hour", str(body.get("eodHour")));
        put(plain, "matrix_zone", str(body.get("zone")));
        put(plain, "tara_alert_liters", str(body.get("alertLiters")));
        put(plain, "tara_tolerance_liters", str(body.get("toleranceLiters")));
        put(plain, "tara_underfill_as_ok", bool(body.get("underfillAsOk")));
        put(plain, "tara_include_returns", bool(body.get("includeReturns")));
        put(plain, "kafka_enabled", bool(body.get("kafkaEnabled")));
        put(plain, "kafka_bootstrap", str(body.get("kafkaBootstrap")));
        put(plain, "kafka_security_protocol", str(body.get("kafkaSecurityProtocol")));
        put(plain, "kafka_sasl_username", str(body.get("kafkaSaslUsername")));
        settings.update(plain);
        if (Boolean.TRUE.equals(body.get("clearMatrixToken"))) {
            secrets.clear(SecretStore.MATRIX_TOKEN);
        } else if (str(body.get("matrixToken")) != null && !str(body.get("matrixToken")).isBlank()) {
            secrets.put(SecretStore.MATRIX_TOKEN, str(body.get("matrixToken")).trim());
        }
        if (Boolean.TRUE.equals(body.get("clearKafkaPassword"))) {
            secrets.clear(SecretStore.KAFKA_PASSWORD);
        } else if (str(body.get("kafkaSaslPassword")) != null && !str(body.get("kafkaSaslPassword")).isBlank()) {
            secrets.put(SecretStore.KAFKA_PASSWORD, str(body.get("kafkaSaslPassword")).trim());
        }
        log.info("Настройки Matrix/Kafka обновлены");
        return integrations();
    }

    @GetMapping("/admin/integrations/digest-preview")
    public Map<String, String> preview(
            @RequestParam(value = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(value = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        Period p = period(from, to);
        return Map.of("hourly", reports.hourlyText(p.from, p.to), "endOfDay", reports.endOfDayText(p.from, p.to));
    }

    @PostMapping("/admin/integrations/matrix-test")
    public Map<String, Object> matrixTest() {
        String token = secrets.get(SecretStore.MATRIX_TOKEN);
        boolean ok = matrix.send(settings.get("matrix_homeserver", ""), settings.get("matrix_room_id", ""), token,
                "Проверка связи центра ОФД. Секреты в это сообщение не входят.");
        return Map.of("ok", ok);
    }

    private PetVolumeRule saveVolume(PetVolumeRule body) {
        if (body.getInn() == null || !body.getInn().matches("\\d{10}|\\d{12}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Укажите ИНН из 10 или 12 цифр");
        }
        body.setNameNorm(NameNorm.normalize(body.getNameNorm()));
        if (body.getNameNorm() == null || body.getNameNorm().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Укажите наименование");
        }
        if (body.getPriceRubles() == null || body.getLiters() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Укажите цену и объём");
        }
        body.setPriceRubles(body.getPriceRubles().setScale(2, java.math.RoundingMode.HALF_UP));
        body.setUpdatedAt(Instant.now());
        log.info("Справочник объёмов обновлён, ИНН {}", body.getInn());
        return volumes.save(body);
    }

    private static void put(Map<String, String> target, String key, String value) {
        if (value != null) {
            target.put(key, value);
        }
    }

    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static String bool(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Boolean b) {
            return Boolean.toString(b);
        }
        return String.valueOf(value);
    }

    private Period period(Instant from, Instant to) {
        Instant end = to == null ? Instant.now() : to;
        Instant start = from == null ? end.minus(30, ChronoUnit.DAYS) : from;
        return new Period(start, end);
    }

    private record Period(Instant from, Instant to) {
    }
}
