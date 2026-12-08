package ru.ofd.agent.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.ofd.marking.contract.OfdTime;

class OfdPropertiesZoneTest {

    @Test
    void defaultsAndPerInnOverride() {
        OfdProperties props = new OfdProperties();
        assertThat(props.kktZone(null)).isEqualTo(OfdTime.KKT_ZONE);
        assertThat(props.cdateZone("631227730400")).isEqualTo(OfdTime.CDATE_ZONE);

        props.setKktZoneByInn(Map.of("631227730400", "Europe/Samara"));
        props.setCdateZoneByInn(Map.of("631227730400", "Europe/Moscow"));
        assertThat(props.kktZone("631227730400")).isEqualTo(OfdTime.KKT_ZONE);
        assertThat(props.cdateZone(" 631227730400 ")).isEqualTo(OfdTime.CDATE_ZONE);

        props.setKktZone("Not/AZone");
        assertThat(props.kktZone("000000000000")).isEqualTo(OfdTime.KKT_ZONE);
    }
}
