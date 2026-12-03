package ru.ofd.marking.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import ru.ofd.marking.service.StoreCatalogService;
import ru.ofd.marking.sync.CollectionService;
import ru.ofd.marking.web.dto.StorePointDto;
import ru.ofd.marking.web.dto.TradePointStatsDto;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:ofdcat;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=ofd",
        "spring.datasource.password=ofd",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=validate",
        "ofd.mode=mock",
        "ofd.sync-on-startup=false",
        "ofd.scheduler.enabled=false",
        "ofd.inn=7707083893"
})
class StoreCatalogApiTest {

    @Autowired CollectionService collectionService;
    @Autowired TestRestTemplate rest;

    @Test
    void ofdPointsAreMatchedToSupervisors() throws Exception {
        ResponseEntity<List<StorePointDto>> catalog = rest.exchange(
                "/api/store-points", HttpMethod.GET, null, new ParameterizedTypeReference<>() {});
        assertThat(catalog.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(catalog.getBody()).hasSize(95);
        assertThat(catalog.getBody()).anySatisfy(s -> {
            assertThat(s.hostName()).isEqualTo("galyatkin-neft1.netbird.selfhosted");
            assertThat(s.supervisorName()).isEqualTo("Галяткин");
            assertThat(s.tradePoints()).isEmpty();
        });

        assertThat(collectionService.runSync().message()).startsWith("OK");

        Instant to = Instant.now().plus(1, ChronoUnit.DAYS);
        Instant from = to.minus(120, ChronoUnit.DAYS);
        ResponseEntity<List<TradePointStatsDto>> points = rest.exchange(
                "/api/trade-points?from={from}&to={to}",
                HttpMethod.GET, null, new ParameterizedTypeReference<>() {}, from, to);
        assertThat(points.getBody()).extracting(TradePointStatsDto::supervisorName)
                .containsExactlyInAnyOrder("Галяткин", "Гарчев", "Гарчев");
        assertThat(points.getBody()).extracting(TradePointStatsDto::hostName)
                .contains(
                        "galyatkin-neft1.netbird.selfhosted",
                        "garchev-avg.netbird.selfhosted",
                        "garchev-bez3.netbird.selfhosted");
        assertThat(points.getBody()).allSatisfy(p -> assertThat(p.catalogLabel()).isNotBlank());

        byte[] xlsx;
        try (var in = new ClassPathResource("catalog/magaziny-po-ip.xlsx").getInputStream()) {
            xlsx = in.readAllBytes();
        }
        LinkedMultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(xlsx) {
            @Override
            public String getFilename() {
                return "magaziny-po-ip.xlsx";
            }
        });
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        ResponseEntity<StoreCatalogService.ImportResult> imported = rest.exchange(
                "/api/store-points/import", HttpMethod.POST, new HttpEntity<>(body, headers),
                StoreCatalogService.ImportResult.class);
        assertThat(imported.getBody()).isNotNull();
        assertThat(imported.getBody().stores()).isEqualTo(95);
        assertThat(imported.getBody().linkedTradePoints()).isEqualTo(3);

        ResponseEntity<List<StorePointDto>> after = rest.exchange(
                "/api/store-points", HttpMethod.GET, null, new ParameterizedTypeReference<>() {});
        assertThat(after.getBody()).filteredOn(s -> "galyatkin-neft1.netbird.selfhosted".equals(s.hostName()))
                .singleElement()
                .satisfies(s -> assertThat(s.tradePoints()).isNotEmpty());
    }
}
