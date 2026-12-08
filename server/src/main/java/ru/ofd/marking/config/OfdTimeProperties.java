package ru.ofd.marking.config;

import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import ru.ofd.marking.contract.OfdTime;

/**
 * Пояса наивных строк ОФД. Те же ключи, что у агента: {@code ofd.kkt-zone}, {@code ofd.cdate-zone}.
 * Переопределение по ИНН необязательно.
 */
@ConfigurationProperties(prefix = "ofd")
public class OfdTimeProperties {

    private String kktZone = "Europe/Samara";
    private String cdateZone = "Europe/Moscow";
    private Map<String, String> kktZoneByInn = new LinkedHashMap<>();
    private Map<String, String> cdateZoneByInn = new LinkedHashMap<>();

    public ZoneId kktZone(String inn) {
        return OfdTime.zone(inn == null ? null : kktZoneByInn.get(inn.trim()), kktZone, OfdTime.KKT_ZONE);
    }

    public ZoneId cdateZone(String inn) {
        return OfdTime.zone(inn == null ? null : cdateZoneByInn.get(inn.trim()), cdateZone, OfdTime.CDATE_ZONE);
    }

    public String getKktZone() { return kktZone; }
    public void setKktZone(String kktZone) { this.kktZone = kktZone; }
    public String getCdateZone() { return cdateZone; }
    public void setCdateZone(String cdateZone) { this.cdateZone = cdateZone; }
    public Map<String, String> getKktZoneByInn() { return kktZoneByInn; }
    public void setKktZoneByInn(Map<String, String> kktZoneByInn) {
        this.kktZoneByInn = kktZoneByInn == null ? new LinkedHashMap<>() : kktZoneByInn;
    }
    public Map<String, String> getCdateZoneByInn() { return cdateZoneByInn; }
    public void setCdateZoneByInn(Map<String, String> cdateZoneByInn) {
        this.cdateZoneByInn = cdateZoneByInn == null ? new LinkedHashMap<>() : cdateZoneByInn;
    }
}
