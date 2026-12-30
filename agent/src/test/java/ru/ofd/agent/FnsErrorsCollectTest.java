package ru.ofd.agent;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import ru.ofd.agent.config.OfdProperties;
import ru.ofd.agent.ofd.RateLimitedHttpOfdClient;
import ru.ofd.agent.store.AgentStore;
import ru.ofd.marking.contract.AgentFnsErrorDto;
import ru.ofd.marking.ofd.dto.OfdKktErrorSummaryDto;
import ru.ofd.marking.ofd.dto.OfdReceiptErrorDto;

class FnsErrorsCollectTest {

    static WireMockServer wm;

    @BeforeAll
    static void start() {
        wm = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        wm.start();
    }

    @AfterAll
    static void stop() {
        if (wm != null) wm.stop();
    }

    @Test
    void wireMockFetchesKktsErrorsAndReceiptErrors() {
        wm.stubFor(get(urlPathEqualTo("/api/integration/v2/kkts/errors"))
                .withQueryParam("AuthToken", equalTo("secret-key"))
                .willReturn(okJson("""
                        {
                          "Status": "Success",
                          "Data": [
                            {
                              "RegNumber": "0008156712046796",
                              "ZnNumber": "00105704258123",
                              "Address": "п.г.т Безенчук, ул. Пушкина, д. 10",
                              "RegState": "Reg",
                              "LastReceiptDate": "2026-12-30T14:59:00",
                              "Errors": [{"Code": "405", "Count": 2}],
                              "LastError": {"Code": "405", "Description": "ККТ снята с регистрации"}
                            }
                          ]
                        }
                        """)));

        wm.stubFor(get(urlPathEqualTo("/api/integration/v2/kkt/0008156712046796/receipts/errors"))
                .withQueryParam("AuthToken", equalTo("secret-key"))
                .willReturn(okJson("""
                        {
                          "Status": "Success",
                          "Data": [
                            {
                              "FnNumber": "7384440901515517",
                              "DocNumber": "8551",
                              "RecType": "1",
                              "DocDate": "2026-12-30T14:59:00",
                              "OfdDate": "2026-12-30T13:59:40",
                              "Errors": [
                                {
                                  "Code": "405",
                                  "Name": "ККТ снята с регистрации",
                                  "Description": "ФНС отклонила чек: ККТ снята с регистрации",
                                  "Solution": "Проверьте статус регистрации ККТ в ЛК ФНС"
                                }
                              ]
                            }
                          ]
                        }
                        """)));

        OfdProperties props = new OfdProperties();
        props.setMode(OfdProperties.Mode.live);
        props.setBaseUrl("http://127.0.0.1:" + wm.port());
        props.setApiKey("secret-key");
        props.setInn("631926778162");
        props.setRateLimitMs(1);

        RateLimitedHttpOfdClient client = new RateLimitedHttpOfdClient(props, new ObjectMapper());
        Instant from = Instant.parse("2026-12-29T20:00:00Z");
        Instant to = Instant.parse("2026-12-30T19:59:59Z");

        List<OfdKktErrorSummaryDto> kkts = client.kktsErrors(from, to);
        assertThat(kkts).hasSize(1);
        assertThat(kkts.get(0).getRegNumber()).isEqualTo("0008156712046796");
        assertThat(kkts.get(0).getErrors()).hasSize(1);
        assertThat(kkts.get(0).getErrors().get(0).getCode()).isEqualTo("405");
        assertThat(kkts.get(0).getErrors().get(0).getCount()).isEqualTo(2);

        List<OfdReceiptErrorDto> recs = client.receiptErrors("0008156712046796", from, to);
        assertThat(recs).hasSize(1);
        assertThat(recs.get(0).getFnNumber()).isEqualTo("7384440901515517");
        assertThat(recs.get(0).getDocNumber()).isEqualTo("8551");
        assertThat(recs.get(0).getErrors().get(0).getName()).isEqualTo("ККТ снята с регистрации");
    }

    @Test
    void agentStoreSavesDedupsAndBumpsSeqOnSummaryCountGrowth() throws Exception {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:h2:mem:fns_err_test_" + System.nanoTime() + ";DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        OfdProperties props = new OfdProperties();
        AgentStore store = new AgentStore(jdbc, new ObjectMapper(), props, new DataSourceTransactionManager(ds));
        var init = AgentStore.class.getDeclaredMethod("init");
        init.setAccessible(true);
        init.invoke(store);

        Instant t = Instant.parse("2026-12-30T10:59:00Z");
        assertThat(store.saveFnsError("R:0008156712046796:7384440901515517:8551:405",
                "631926778162", "0008156712046796", "ZN1", "7384440901515517", 8551L, t, t,
                "405", "ККТ снята с регистрации", "desc", "sol", 1, "Безенчук")).isTrue();
        // Дубль игнорируется
        assertThat(store.saveFnsError("R:0008156712046796:7384440901515517:8551:405",
                "631926778162", "0008156712046796", "ZN1", "7384440901515517", 8551L, t, t,
                "405", "ККТ снята с регистрации", "desc", "sol", 1, "Безенчук")).isFalse();

        // Сводная запись K:... при росте Count получает новый seq
        assertThat(store.saveFnsError("K:0010392751011578:2026-12-30:405",
                "631926778162", "0010392751011578", "ZN2", "7384440901517006", null, t, t,
                "405", "ККТ снята с регистрации", "desc", null, 3, "Нефтегорск")).isTrue();
        long seqBefore = store.maxFnsErrorSeq();
        assertThat(store.saveFnsError("K:0010392751011578:2026-12-30:405",
                "631926778162", "0010392751011578", "ZN2", "7384440901517006", null, t, t,
                "405", "ККТ снята с регистрации", "desc", null, 5, "Нефтегорск")).isTrue();
        assertThat(store.maxFnsErrorSeq()).isGreaterThan(seqBefore);

        List<AgentFnsErrorDto> after = store.fnsErrorsAfter(seqBefore, 10);
        assertThat(after).hasSize(1);
        assertThat(after.get(0).errorCount()).isEqualTo(5);
    }
}
