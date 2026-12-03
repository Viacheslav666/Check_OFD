package ru.ofd.marking.demo;

import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import ru.ofd.marking.OfdMarkingApplication;
import ru.ofd.marking.domain.entity.Kkt;
import ru.ofd.marking.domain.repo.KktRepository;
import ru.ofd.marking.supervisors.EsmImportService;
import ru.ofd.marking.supervisors.EsmPointRow;
import ru.ofd.marking.supervisors.SupervisorService;

import java.util.List;

/**
 * ДЕМО-центр для скриншотов вкладки «Супервайзеры»: данные {@link SampleRatingDemo} + выдуманные супервайзеры
 * и выдуманный список точек монитора ЕСМ. Matrix выключен — никаких сообщений не уходит.
 */
public final class SampleSupervisorDemo {

    public static void main(String[] args) {
        ConfigurableApplicationContext ctx = SpringApplication.run(OfdMarkingApplication.class,
                "--server.port=" + System.getProperty("demo.port", "18998"),
                "--spring.datasource.url=jdbc:h2:mem:demo-sup;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
                "--spring.datasource.username=sa", "--spring.datasource.password=",
                "--spring.datasource.driver-class-name=org.h2.Driver",
                "--central.poll-enabled=false", "--central.poll-on-startup=false",
                "--central.matrix-scheduler-enabled=false", "--logging.file.name=",
                "--central.secrets-key=ZGVtby1rZXktZGVtby1rZXktZGVtby1rZXktZGVtbyE=");
        SampleRatingDemo.seed(ctx);
        KktRepository kkts = ctx.getBean(KktRepository.class);
        int n = 0;
        for (Kkt k : kkts.findAll()) {
            k.setSerialNumber(String.format("0010999000%04d", ++n));
            kkts.save(k);
        }
        SupervisorService sup = ctx.getBean(SupervisorService.class);
        sup.create("Иванова А. (ДЕМО)", "@demo-ivanova:chsm.dir-sam.ru", true);
        sup.create("Петров С. (ДЕМО)", "@demo-petrov:chsm.dir-sam.ru", true);
        sup.create("Сидоров К. (ДЕМО)", "@demo-sidorov:chsm.dir-sam.ru", false);
        EsmImportService imp = ctx.getBean(EsmImportService.class);
        imp.importRows(List.of(
                row("ИП Образцов (ДЕМО)", "Пенное", "Самара, Примерная 1", "00109990000001", "@demo-ivanova:chsm.dir-sam.ru", "Иванова А. (ДЕМО)"),
                row("ИП Образцов (ДЕМО)", "Бочка", "Самара, Образцовая 7", "00109990000002", "@demo-ivanova:chsm.dir-sam.ru", "Иванова А. (ДЕМО)"),
                row("ИП Образцов (ДЕМО)", "Тольятти киоск", "Тольятти, пр-т Тестовый, д. 12", null, "@demo-petrov:chsm.dir-sam.ru", "Петров С. (ДЕМО)"),
                row("ООО Пример (ДЕМО)", "Хмель", "Сызрань, Учебная 3", "00109990000004", null, null),
                row("ООО Пример (ДЕМО)", "Павильон", "Новокуйбышевск, Макетная 5", "00109990000005", "@demo-petrov:chsm.dir-sam.ru", "Петров С. (ДЕМО)"),
                row("ИП Тестова (ДЕМО)", "Разлив", "Сергиевск, Шаблонная 2", "00109990000007", null, null),
                row("ИП Новый (ДЕМО)", "Касса 1", "Отрадный, ул. Демонстрационная, 8", "00109990009999", null, null),
                row("ИП Новый (ДЕМО)", "Касса 2", "Кинель, ул. Вымышленная, 4", null, null, null)), true);
        System.out.println("DEMO READY");
    }

    private static EsmPointRow row(String acc, String name, String addr, String zn, String mx, String supName) {
        return new EsmPointRow(acc, name, "АТОЛ 30Ф", addr, zn, null, name == null ? null
                : "demo-" + Math.abs(name.hashCode() % 1000) + ".netbird.selfhosted", supName, mx);
    }

}
