package ru.ofd.marking.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.ofd.marking.client.ApiClient;

class SupervisorsPaneTest {

    @Test
    void labels() {
        Map<String, Object> p = new HashMap<>();
        assertEquals("— общий чат", SupervisorsPane.supervisorLabel(p));
        p.put("supervisorName", "Иванова А.");
        p.put("supervisorActive", true);
        p.put("assignSource", "ESM");
        assertEquals("Иванова А. · из ЕСМ", SupervisorsPane.supervisorLabel(p));
        p.put("supervisorActive", false);
        assertTrue(SupervisorsPane.supervisorLabel(p).contains("выключен"));
        assertEquals("не найдена", SupervisorsPane.esmLabel(p));
        p.put("esmPointId", 5);
        p.put("esmName", "Пенное");
        p.put("esmMatch", "SERIAL");
        assertEquals("Пенное (по ЗН)", SupervisorsPane.esmLabel(p));
    }

    @Test
    void importStatus() throws Exception {
        ObjectMapper m = new ObjectMapper();
        assertEquals("Импорт ещё не запускался", SupervisorsPane.importStatusText(m.readTree("{}"), 0));
        assertTrue(SupervisorsPane.importStatusText(m.readTree("{\"lastAt\":\"x\",\"lastError\":\"Монитор ЕСМ не принял логин\"}"), 0)
                .contains("не принял"));
        assertEquals("Последний импорт: точек 8, сопоставлено 6, без пары 2", SupervisorsPane.importStatusText(
                m.readTree("{\"lastAt\":\"x\",\"lastError\":\"\",\"lastResult\":{\"total\":8,\"matched\":6}}"), 2));
    }

    @Test
    void supervisorFilterOnlyForTradePointView() {
        assertEquals("&supervisorId=3", ApiClient.supervisorParam("trade-points", 3L));
        assertEquals("", ApiClient.supervisorParam("legal-entities", 3L));
        assertEquals("", ApiClient.supervisorParam("trade-points", null));
    }
}
