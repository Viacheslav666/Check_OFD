package ru.ofd.agent;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.ofd.marking.ofd.OfdKeyChecker;

/** Проверка ключа ОФД (кнопка «Проверить» в установщике и настройках): ИНН и названия юрлиц по одному ключу. */
@WireMockTest
class OfdKeyCheckerTest {

    @Test
    void findsInnsAndNamesByKeyOnly(WireMockRuntimeInfo wm) {
        stubFor(get(urlPathEqualTo("/api/integration/v2/kkts")).withQueryParam("AuthToken", equalTo("good-key-123"))
                .willReturn(okJson("""
                        {"Status":"Success","Data":[
                          {"KktRegId":"0000000000000001","INN":"635001808204","LastDocOnKktDateTime":"2026-11-30T10:00:00"},
                          {"KktRegId":"0000000000000002","INN":"635001808204","LastDocOnKktDateTime":"2026-12-01T09:00:00"},
                          {"KktRegId":"0000000000000003","INN":"6316000000"}
                        ]}""")));
        stubFor(get(urlPathEqualTo("/api/integration/v2/inn/635001808204/kkt/0000000000000002/receipts-info"))
                .willReturn(okJson("{\"Status\":\"Success\",\"Data\":[{\"Id\":\"a\",\"User\":\"ООО \\\"Ромашка\\\"\"}]}")));
        stubFor(get(urlPathEqualTo("/api/integration/v2/inn/6316000000/kkt/0000000000000003/receipts-info"))
                .willReturn(okJson("{\"Status\":\"Success\",\"Data\":[]}")));

        OfdKeyChecker.Result r = new OfdKeyChecker(wm.getHttpBaseUrl(), 0).check("good-key-123", List.of());

        assertThat(r.ok()).isTrue();
        assertThat(r.orgs()).extracting(OfdKeyChecker.Org::inn).containsExactly("635001808204", "6316000000");
        assertThat(r.orgs().get(0).name()).isEqualTo("ООО \"Ромашка\"");
        assertThat(r.orgs().get(0).kktCount()).isEqualTo(2);
        // нет чеков — название неизвестно, показываем ИНН
        assertThat(r.orgs().get(1).name()).isNull();
        assertThat(r.orgs().get(1).displayName()).isEqualTo("ИНН 6316000000");
        // название берётся по кассе с самым свежим документом
        verify(0, getRequestedFor(urlPathEqualTo("/api/integration/v2/inn/635001808204/kkt/0000000000000001/receipts-info")));
    }

    @Test
    void rejectedKeyGivesClearMessageWithoutKey(WireMockRuntimeInfo wm) {
        stubFor(get(urlPathEqualTo("/api/integration/v2/kkts")).willReturn(aResponse().withStatus(401)));
        OfdKeyChecker.Result r = new OfdKeyChecker(wm.getHttpBaseUrl(), 0).check("secret-bad-key", List.of());
        assertThat(r.ok()).isFalse();
        assertThat(r.error()).contains("не принял ключ").doesNotContain("secret-bad-key");
    }

    @Test
    void fallsBackToExplicitInnWhenAllKktsMethodUnavailable(WireMockRuntimeInfo wm) {
        stubFor(get(urlPathEqualTo("/api/integration/v2/kkts")).willReturn(aResponse().withStatus(404)));
        stubFor(get(urlPathEqualTo("/api/integration/v2/inn/7707083893/kkts"))
                .willReturn(okJson("{\"Status\":\"Success\",\"Data\":[{\"KktRegId\":\"0000000000000009\"}]}")));
        stubFor(get(urlPathEqualTo("/api/integration/v2/inn/7707083893/kkt/0000000000000009/receipts-info"))
                .willReturn(okJson("{\"Status\":\"Success\",\"Data\":[{\"User\":\"ИП Иванов\"}]}")));
        OfdKeyChecker.Result r = new OfdKeyChecker(wm.getHttpBaseUrl(), 0).check("key-12345678", List.of("7707083893"));
        assertThat(r.ok()).isTrue();
        assertThat(r.orgs()).singleElement().satisfies(o -> {
            assertThat(o.name()).isEqualTo("ИП Иванов");
            assertThat(o.kktCount()).isEqualTo(1);
        });
    }

    @Test
    void validatesInputBeforeCallingOfd() {
        OfdKeyChecker c = new OfdKeyChecker("http://127.0.0.1:9", 0);
        assertThat(c.check("", List.of()).error()).contains("Введите ключ");
        assertThat(c.check("key-12345678", List.of("123")).error()).contains("Неверный ИНН");
        assertThat(c.check("key-12345678", List.of()).error()).contains("Нет связи с ОФД");
    }
}
