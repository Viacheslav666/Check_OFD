package ru.ofd.marking.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import ru.ofd.marking.config.CentralProperties;

/**
 * При деплое один раз (и при каждом старте — идемпотентно) переносит чеки с заглушек
 * на текущие точки касс. Нужен, если справочник ККТ пришёл позже истории чеков.
 */
@Component
@Order(40)
public class PlaceholderReceiptRebindStartup implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(PlaceholderReceiptRebindStartup.class);

    private final PlaceholderReceiptRebindService rebind;
    private final CentralProperties props;

    public PlaceholderReceiptRebindStartup(PlaceholderReceiptRebindService rebind, CentralProperties props) {
        this.rebind = rebind;
        this.props = props;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!props.isPlaceholderRebindOnStartup()) {
            return;
        }
        int moved = rebind.rebindAll();
        if (moved == 0) {
            log.debug("Перепривязка чеков с заглушек: нечего переносить");
        }
    }
}