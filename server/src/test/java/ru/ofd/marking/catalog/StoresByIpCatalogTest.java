package ru.ofd.marking.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

class StoresByIpCatalogTest {

    private static List<ParsedStore> stores;
    private static final StorePointMatcher MATCHER = new StorePointMatcher();

    @BeforeAll
    static void load() throws Exception {
        try (InputStream in = new ClassPathResource("catalog/magaziny-po-ip.xlsx").getInputStream()) {
            stores = new StoresByIpParser().parse(in);
        }
    }

    @Test
    void parsesNinetyFiveStoresBySupervisor() {
        Map<String, Long> counts = stores.stream()
                .collect(Collectors.groupingBy(ParsedStore::getSupervisorName, Collectors.counting()));
        assertThat(stores).hasSize(95);
        assertThat(counts).containsExactlyInAnyOrderEntriesOf(Map.of(
                "Галяткин", 12L,
                "Гарчев", 16L,
                "Колчин", 15L,
                "Малиновский", 10L,
                "Яковлев", 8L,
                "Малахов", 34L));
        assertThat(stores).allSatisfy(s -> {
            assertThat(s.getEntrepreneur()).startsWith("ИП ");
            assertThat(s.getHostName()).endsWith(".netbird.selfhosted");
            assertThat(s.getHostName()).startsWith(TextNorm.translit(s.getSupervisorName()) + "-");
        });
        assertThat(stores).extracting(ParsedStore::getHostName).doesNotHaveDuplicates();
        assertThat(stores).extracting(ParsedStore::getLabelKey).doesNotHaveDuplicates();
    }

    @Test
    void hostNamesFollowNetbirdDns() {
        assertThat(store("galyatkin-neft1.netbird.selfhosted").getLabel()).contains("Нефтегорск").contains("Ленина");
        assertThat(store("galyatkin-neft2.netbird.selfhosted").getSupervisorName()).isEqualTo("Галяткин");
        assertThat(store("galyatkin-petrd.netbird.selfhosted").getLabel()).containsIgnoringCase("Петра");
        assertThat(store("galyatkin-podb.netbird.selfhosted").getLabel()).contains("Подбельск");
        assertThat(store("galyatkin-shi1.netbird.selfhosted").getLabel()).contains("СХИ");
        assertThat(store("galyatkin-utevka3.netbird.selfhosted").getLabel()).contains("Утевка");
        assertThat(store("galyatkin-chap4.netbird.selfhosted").getLabel()).contains("Чапаевск");
        assertThat(store("garchev-avg.netbird.selfhosted").getLabel()).contains("Августовка");
        assertThat(store("garchev-aleks1.netbird.selfhosted").getLabel()).contains("Алексеевка");
        assertThat(store("garchev-bez3.netbird.selfhosted").getLabel()).contains("Безенчук");
        assertThat(store("garchev-glush3.netbird.selfhosted").getLabel()).contains("Глушица");
        assertThat(store("garchev-glush4.netbird.selfhosted").getLabel()).contains("Кировская");
        assertThat(store("garchev-lop.netbird.selfhosted").getLabel()).contains("Лопатино");
        assertThat(store("garchev-neft4.netbird.selfhosted").getLabel()).contains("Нефтянников");
        assertThat(store("garchev-neft5.netbird.selfhosted").getLabel()).contains("Зеленая");
        assertThat(store("garchev-novok.netbird.selfhosted").getLabel()).contains("Новокуйбышевск");
        assertThat(store("garchev-novok.netbird.selfhosted").getHostCode()).isEqualTo("novok");
        assertThat(store("garchev-nps.netbird.selfhosted").getLabel()).contains("НПС");
        assertThat(store("garchev-privoj1.netbird.selfhosted").getLabel()).contains("Приволжье");
        assertThat(store("garchev-sam.netbird.selfhosted").getLabel()).contains("Самара");
    }

    @Test
    void matchesOfdAddressToSupervisor() {
        assertThat(supervisor("Самарская обл, г Нефтегорск, ул Ленина, д 34", "Магазин"))
                .isEqualTo("Галяткин");
        assertThat(host("Самарская обл, г Нефтегорск, ул Ленина, д 34", "Магазин"))
                .isEqualTo("galyatkin-neft1.netbird.selfhosted");
        assertThat(host("Нефтегорск, ул Нефтянников, д 18", "")).isEqualTo("galyatkin-neft2.netbird.selfhosted");
        assertThat(host("г Нефтегорск, ул. Нефтянников, д. 41", "")).isEqualTo("garchev-neft4.netbird.selfhosted");
        assertThat(host("пгт Петра-Дубрава, ул Коммунаров, д 14", "")).isEqualTo("galyatkin-petrd.netbird.selfhosted");
        assertThat(host("с Алексеевка, ул Льва Толстого, д 23а", "")).isEqualTo("garchev-aleks1.netbird.selfhosted");
        assertThat(host("с Алексеевка, ул Советская, д 45", "")).isEqualTo("galyatkin-aleks2.netbird.selfhosted");
        assertThat(host("с Августовка, ул Ленина, д 12", "ТЦ Русь")).isEqualTo("garchev-avg.netbird.selfhosted");
        assertThat(host("пгт Безенчук, ул Пушкина, д 10", "")).isEqualTo("garchev-bez3.netbird.selfhosted");
        assertThat(host("Черноречье, ул Кустарная, д 5", "")).isEqualTo("garchev-chern2.netbird.selfhosted");
        assertThat(host("", "", "galyatkin-shi1.netbird.selfhosted", "")).isEqualTo("galyatkin-shi1.netbird.selfhosted");
    }

    @Test
    void leavesAmbiguousAndForeignAddressesUnmatched() {
        assertThat(MATCHER.match(stores, "г. Москва, ул. Ленина, 1", "Магазин", "", "")).isEmpty();
        assertThat(MATCHER.match(stores, "Южный город, ул Весенняя, д 7", "", "", "")).isEmpty();
        assertThat(MATCHER.match(stores, "г Нефтегорск, ул Нефтянников", "", "", "")).isEmpty();
    }

    private static ParsedStore store(String host) {
        return stores.stream().filter(s -> s.getHostName().equals(host)).findFirst().orElseThrow();
    }

    private static String supervisor(String address, String place) {
        return MATCHER.match(stores, address, place, "", "").orElseThrow().getSupervisorName();
    }

    private static String host(String address, String place) {
        return host(address, place, "", "");
    }

    private static String host(String address, String place, String kkt, String path) {
        return MATCHER.match(stores, address, place, kkt, path).orElseThrow().getHostName();
    }
}
