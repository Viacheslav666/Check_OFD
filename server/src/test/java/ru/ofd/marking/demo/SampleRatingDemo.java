package ru.ofd.marking.demo;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import ru.ofd.marking.OfdMarkingApplication;
import ru.ofd.marking.contract.OfdTime;
import ru.ofd.marking.domain.TradePointKey;
import ru.ofd.marking.domain.entity.Kkt;
import ru.ofd.marking.domain.entity.TradePoint;
import ru.ofd.marking.domain.repo.KktRepository;
import ru.ofd.marking.domain.repo.TradePointRepository;
import ru.ofd.marking.ofd.dto.OfdReceiptDto;
import ru.ofd.marking.service.ReceiptIngestService;
import ru.ofd.marking.service.SettingsService;

/**
 * ДЕМО-центр с ВЫДУМАННЫМИ данными для скриншотов сводки «По ТТ» (H2 в памяти, порт 18999).
 * Юрлица, ИНН, адреса и чеки — образец, к реальным клиентам отношения не имеют.
 * Запуск: mvn -pl server test-compile, затем java -cp target/test-classes:target/classes:$(deps) ru.ofd.marking.demo.SampleRatingDemo
 */
public final class SampleRatingDemo {

    private static final DateTimeFormatter LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    record Point(String inn, String address, String place, String kkt, int receipts, double beerMarked,
                 double tobaccoMarked, int petOver) {
    }

    public static void main(String[] args) {
        ConfigurableApplicationContext ctx = SpringApplication.run(OfdMarkingApplication.class,
                "--server.port=" + System.getProperty("demo.port", "18999"),
                "--spring.datasource.url=jdbc:h2:mem:demo;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
                "--spring.datasource.username=sa", "--spring.datasource.password=",
                "--spring.datasource.driver-class-name=org.h2.Driver",
                "--central.poll-enabled=false", "--central.poll-on-startup=false",
                "--central.matrix-scheduler-enabled=false", "--logging.file.name=",
                "--central.secrets-key=ZGVtby1rZXktZGVtby1rZXktZGVtby1rZXktZGVtbyE=");
        seed(ctx);
        System.out.println("DEMO READY");
    }

    static void seed(ConfigurableApplicationContext ctx) {
        TradePointRepository tps = ctx.getBean(TradePointRepository.class);
        KktRepository kkts = ctx.getBean(KktRepository.class);
        ReceiptIngestService ingest = ctx.getBean(ReceiptIngestService.class);
        ctx.getBean(SettingsService.class).update(Map.of(
                "org_name_000000000001", "ИП Образцов (ДЕМО)",
                "org_name_000000000002", "ООО «Пример» (ДЕМО)",
                "org_name_000000000003", "ИП Тестова (ДЕМО)"));
        List<Point> points = List.of(
                new Point("000000000001", "ДЕМО г. Самара, ул. Примерная, 1", "Магазин «Пенное»", "0000000000900001", 120, 0.55, 0.9, 4),
                new Point("000000000001", "ДЕМО г. Самара, ул. Образцовая, 7", "Магазин «Бочка»", "0000000000900002", 95, 0.97, 1.0, 0),
                new Point("000000000001", "ДЕМО г. Тольятти, пр. Тестовый, 12", "Киоск", "0000000000900003", 60, 0.80, 0.7, 2),
                new Point("000000000002", "ДЕМО г. Сызрань, ул. Учебная, 3", "Магазин «Хмель»", "0000000000900004", 140, 0.99, 0.98, 1),
                new Point("000000000002", "ДЕМО г. Новокуйбышевск, ул. Макетная, 5", "Павильон", "0000000000900005", 70, 0.35, 0.6, 6),
                new Point("000000000002", "ДЕМО г. Чапаевск, ул. Пробная, 9", "Магазин", "0000000000900006", 50, 0.90, 0.95, 0),
                new Point("000000000003", "ДЕМО с. Сергиевск, ул. Шаблонная, 2", "Магазин «Разлив»", "0000000000900007", 85, 0.72, 0.85, 3),
                new Point("000000000003", "ДЕМО п. Безенчук, ул. Черновая, 4", "Хлебный", "0000000000900008", 40, 1.0, 1.0, 0));
        Random rnd = new Random(42);
        LocalDateTime base = LocalDateTime.now(OfdTime.KKT_ZONE).minusDays(6).withHour(9).withMinute(0);
        int seq = 0;
        for (Point p : points) {
            TradePoint tp = new TradePoint();
            tp.setKeyHash(TradePointKey.hash(p.address(), p.place()));
            tp.setAddress(p.address());
            tp.setPlace(p.place());
            tp.setDisplayName(TradePointKey.displayName(p.address(), p.place()));
            tp = tps.save(tp);
            Kkt k = new Kkt();
            k.setRegNumber(p.kkt());
            k.setTradePoint(tp);
            k.setInn(p.inn());
            k = kkts.save(k);
            boolean hasBeer = !p.place().equals("Хлебный");
            for (int i = 0; i < p.receipts(); i++) {
                seq++;
                List<OfdReceiptDto.OfdItemDto> items = new ArrayList<>();
                if (hasBeer && rnd.nextDouble() < 0.7) {
                    items.add(item("Пиво Жигулевское бут 0,5", 9900L, rnd.nextDouble() < p.beerMarked()));
                }
                if (rnd.nextDouble() < 0.3) {
                    items.add(item("Сигареты Winston Blue", 24000L, rnd.nextDouble() < p.tobaccoMarked()));
                }
                if (i < p.petOver()) {
                    items.add(item("пэт бут 1,5л", 2400L, false));
                    items.add(item("пэт бут 1,5л", 2400L, false));
                }
                items.add(item("Хлеб Бородинский", 5500L, false));
                OfdReceiptDto dto = new OfdReceiptDto();
                dto.setDocRawId("demo-" + seq);
                dto.setUserInn(p.inn());
                dto.setKktRegNumber(p.kkt());
                dto.setFnNumber("99990000900" + p.kkt().substring(12));
                dto.setDocNumber((long) seq);
                LocalDateTime when = base.plusMinutes((long) i * 67 % (6 * 24 * 60));
                dto.setDocDateTime(LOCAL.format(when));
                dto.setCDateUtc(LOCAL.format(when.atZone(OfdTime.KKT_ZONE).plusSeconds(60)
                        .withZoneSameInstant(OfdTime.CDATE_ZONE)));
                dto.setOperationType("Income");
                dto.setTotalSumm(items.stream().mapToLong(OfdReceiptDto.OfdItemDto::getTotal).sum());
                dto.setItems(items);
                ingest.ingest(dto, k, null);
            }
        }
    }

    private static OfdReceiptDto.OfdItemDto item(String name, long price, boolean marked) {
        OfdReceiptDto.OfdItemDto i = new OfdReceiptDto.OfdItemDto();
        i.setName(name);
        i.setPrice(price);
        i.setQuantity(1d);
        i.setTotal(price);
        if (marked) {
            i.setSubjectType(33);
        }
        return i;
    }
}
