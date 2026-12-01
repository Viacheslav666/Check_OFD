package ru.ofd.marking.supervisors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Чтение списка касс из веб-интерфейса монитора ЕСМ. ТОЛЬКО ЧТЕНИЕ: вход (POST /login) и GET-страницы
 * «Кассы» (/?size=100&page=N) и выгрузка «Интернет» (/internet/export). Никаких других POST, настройки
 * монитора не меняются. У монитора нет JSON API со списком касс, поэтому разбирается HTML таблицы.
 */
@Component
public class EsmMonitorClient {

    private static final Logger log = LoggerFactory.getLogger(EsmMonitorClient.class);
    private static final Pattern CSRF = Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"|value=\"([^\"]+)\"[^>]*name=\"_csrf\"");
    private static final Pattern PAGES = Pattern.compile("(\\d+) / (\\d+)\\s*</span>");
    private static final Pattern TBODY = Pattern.compile("<tbody[^>]*>(.*?)</tbody>", Pattern.DOTALL);
    private static final Pattern TR = Pattern.compile("<tr[^>]*>(.*?)</tr>", Pattern.DOTALL);
    private static final Pattern TD = Pattern.compile("<td[^>]*>(.*?)</td>", Pattern.DOTALL);
    private static final Pattern DIV = Pattern.compile("<div[^>]*>(.*?)</div>", Pattern.DOTALL);
    private static final Pattern SMALL = Pattern.compile("<small[^>]*>(.*?)</small>", Pattern.DOTALL);
    private static final Pattern HOST = Pattern.compile("data-host=\"([^\"]*)\"");
    private static final int MAX_PAGES = 50;

    public record Fetched(List<EsmPointRow> desks, byte[] internetXlsx) {
    }

    public Fetched fetch(String baseUrl, String login, String password) throws Exception {
        String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        HttpClient http = HttpClient.newBuilder()
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        String loginPage = get(http, base + "/login").body();
        Matcher m = CSRF.matcher(loginPage);
        String csrf = m.find() ? (m.group(1) != null ? m.group(1) : m.group(2)) : "";
        String form = "username=" + enc(login) + "&password=" + enc(password) + "&_csrf=" + enc(csrf);
        HttpResponse<String> resp = http.send(HttpRequest.newBuilder(URI.create(base + "/login"))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofString());
        String location = resp.headers().firstValue("Location").orElse("");
        if (resp.statusCode() / 100 != 3 || location.contains("/login")) {
            throw new IllegalStateException("Монитор ЕСМ не принял логин или пароль");
        }
        List<EsmPointRow> desks = new ArrayList<>();
        for (int page = 1; page <= MAX_PAGES; page++) {
            HttpResponse<String> p = get(http, base + "/?size=100&page=" + page);
            if (p.statusCode() != 200) {
                throw new IllegalStateException("Монитор ЕСМ: страница касс HTTP " + p.statusCode());
            }
            desks.addAll(parseDashboard(p.body()));
            Matcher pm = PAGES.matcher(p.body());
            if (!pm.find() || Integer.parseInt(pm.group(1)) >= Integer.parseInt(pm.group(2))) {
                break;
            }
        }
        byte[] internet = null;
        HttpResponse<byte[]> x = http.send(HttpRequest.newBuilder(URI.create(base + "/internet/export"))
                .timeout(Duration.ofSeconds(30)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        if (x.statusCode() == 200 && x.body().length > 4 && x.body()[0] == 'P') {
            internet = x.body();
        }
        log.info("Монитор ЕСМ: прочитано касс {}, выгрузка «Интернет» {}", desks.size(), internet == null ? "нет" : "есть");
        return new Fetched(desks, internet);
    }

    private static HttpResponse<String> get(HttpClient http, String url) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    /** Таблица «Кассы»: Кабинет | Модель (+ название) | Адрес | ЗН | … | Действия (data-host). */
    public static List<EsmPointRow> parseDashboard(String html) {
        List<EsmPointRow> out = new ArrayList<>();
        Matcher body = TBODY.matcher(html);
        if (!body.find()) {
            return out;
        }
        Matcher tr = TR.matcher(body.group(1));
        while (tr.find()) {
            List<String> tds = new ArrayList<>();
            Matcher td = TD.matcher(tr.group(1));
            while (td.find()) {
                tds.add(td.group(1));
            }
            if (tds.size() < 5) {
                continue;
            }
            String account = text(tds.get(0));
            Matcher div = DIV.matcher(tds.get(1));
            Matcher small = SMALL.matcher(tds.get(1));
            String model = div.find() ? text(div.group(1)) : text(tds.get(1));
            String name = small.find() ? text(small.group(1)) : null;
            String address = text(tds.get(2));
            String serial = text(tds.get(3));
            String host = null;
            Matcher h = HOST.matcher(tr.group(1));
            if (h.find()) {
                host = unescape(h.group(1)).trim();
            }
            out.add(new EsmPointRow(nz(account), nz(name), nz(model), nz(address), nz(serial), null,
                    nz(host), null, null));
        }
        return out;
    }

    static String text(String html) {
        return unescape(html.replaceAll("<[^>]+>", " ")).replaceAll("\\s+", " ").trim();
    }

    static String unescape(String s) {
        Matcher m = Pattern.compile("&#(x?)([0-9a-fA-F]+);").matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            int cp = Integer.parseInt(m.group(2), m.group(1).isEmpty() ? 10 : 16);
            m.appendReplacement(sb, Matcher.quoteReplacement(new String(Character.toChars(cp))));
        }
        m.appendTail(sb);
        return sb.toString().replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&nbsp;", " ").replace("&amp;", "&");
    }

    private static String nz(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }
}
