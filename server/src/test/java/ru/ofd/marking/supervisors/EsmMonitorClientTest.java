package ru.ofd.marking.supervisors;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Разбор страницы «Кассы» монитора ЕСМ и проверка, что клиент монитора только читает. */
class EsmMonitorClientTest {

    HttpServer server;
    final List<String> calls = new CopyOnWriteArrayList<>();

    /** Как рендерит шаблон dashboard.html монитора (Thymeleaf). */
    static String dashboard(int page, int pages, String... rows) {
        return "<html><body><div class=\"btn-group\"><span class=\"btn btn-outline-secondary disabled\">" + page
                + " / " + pages + "</span></div><table><thead><tr><th>Кабинет</th><th>Модель</th></tr>"
                + "<tr class=\"table-filters\"><th><input name=\"q\"/></th></tr></thead><tbody>"
                + String.join("", rows) + "</tbody></table></body></html>";
    }

    static String row(String account, String model, String name, String address, String zn, String host) {
        return "<tr>\n<td>" + account + "</td>\n<td>\n<div>" + model + "</div>\n<small class=\"text-muted\">" + name
                + "</small>\n</td>\n<td>" + address + "</td>\n<td>" + zn + "</td>\n"
                + "<td><span class=\"status-ONLINE\">В сети</span></td><td></td><td></td><td></td><td>0</td><td>0</td>"
                + "<td></td><td class=\"cell-nowrap\">01.12.2026 21:00</td>\n<td class=\"cell-nowrap\">"
                + (host == null ? "<span class=\"badge text-bg-secondary\">Нет хоста</span>"
                : "<button type=\"button\" data-host=\"" + host + "\">Хост</button>"
                + "<form action=\"/repair/start/9b1c\" method=\"post\"><input type=\"hidden\" name=\"_csrf\" value=\"x\"/></form>")
                + "</td>\n</tr>";
    }

    @Test
    void parsesDashboardRows() {
        String html = dashboard(1, 1,
                row("ИП Малахов", "АТОЛ 30Ф", "Касса 1", "Самарская обл, г. Кинель, ул. Мира, д. 7&quot;а&quot;",
                        "00109321097812", "malakhov-kin.netbird.selfhosted"),
                row("ООО &laquo;Ромашка&raquo;", "Эвотор", "", "Отрадный, Гагарина 3", "0010", null));
        List<EsmPointRow> rows = EsmMonitorClient.parseDashboard(html);
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).accountName()).isEqualTo("ИП Малахов");
        assertThat(rows.get(0).model()).isEqualTo("АТОЛ 30Ф");
        assertThat(rows.get(0).name()).isEqualTo("Касса 1");
        assertThat(rows.get(0).address()).isEqualTo("Самарская обл, г. Кинель, ул. Мира, д. 7\"а\"");
        assertThat(rows.get(0).serialNumber()).isEqualTo("00109321097812");
        assertThat(rows.get(0).hostname()).isEqualTo("malakhov-kin.netbird.selfhosted");
        assertThat(rows.get(1).hostname()).isNull();
        assertThat(rows.get(1).name()).isNull();
    }

    @Test
    void fetchOnlyLogsInAndReads() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            String q = ex.getRequestURI().getRawQuery();
            String call = ex.getRequestMethod() + " " + ex.getRequestURI().getPath() + (q == null ? "" : "?" + q);
            calls.add(call);
            byte[] body;
            int code = 200;
            if (call.equals("GET /login")) {
                body = "<form><input type=\"hidden\" name=\"_csrf\" value=\"tok123\"/></form>".getBytes(StandardCharsets.UTF_8);
            } else if (call.equals("POST /login")) {
                String form = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                boolean ok = form.contains("_csrf=tok123") && form.contains("password=secret%21");
                ex.getResponseHeaders().add("Set-Cookie", "JSESSIONID=s1; Path=/");
                ex.getResponseHeaders().add("Location", ok ? "/" : "/login?error");
                ex.sendResponseHeaders(302, -1);
                ex.close();
                return;
            } else if (call.startsWith("GET /?size=100&page=1")) {
                body = dashboard(1, 2, row("ИП А", "АТОЛ", "К1", "Кинель, Мира 7а", "111", null)).getBytes(StandardCharsets.UTF_8);
            } else if (call.startsWith("GET /?size=100&page=2")) {
                body = dashboard(2, 2, row("ИП Б", "АТОЛ", "К2", "Отрадный, Гагарина 3", "222", "h2")).getBytes(StandardCharsets.UTF_8);
            } else if (call.equals("GET /internet/export")) {
                code = 404;
                body = new byte[0];
            } else {
                code = 500;
                body = new byte[0];
            }
            ex.sendResponseHeaders(code, body.length == 0 ? -1 : body.length);
            if (body.length > 0) {
                ex.getResponseBody().write(body);
            }
            ex.close();
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        var fetched = new EsmMonitorClient().fetch(base, "admin", "secret!");
        assertThat(fetched.desks()).extracting(EsmPointRow::serialNumber).containsExactly("111", "222");
        assertThat(calls).filteredOn(c -> !c.startsWith("GET ")).containsExactly("POST /login");
        assertThatThrownBy(() -> new EsmMonitorClient().fetch(base, "admin", "wrong"))
                .hasMessageContaining("не принял");
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }
}
