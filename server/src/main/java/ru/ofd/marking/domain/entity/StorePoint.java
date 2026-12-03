package ru.ofd.marking.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "store_point")
public class StorePoint {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "supervisor_name", nullable = false, columnDefinition = "text")
    private String supervisorName;

    @Column(nullable = false, columnDefinition = "text")
    private String entrepreneur;

    @Column(nullable = false, columnDefinition = "text")
    private String label;

    @Column(nullable = false, columnDefinition = "text")
    private String settlement;

    @Column(name = "store_no")
    private Integer storeNo;

    @Column(name = "host_code", nullable = false, columnDefinition = "text")
    private String hostCode;

    @Column(name = "host_name", nullable = false, columnDefinition = "text")
    private String hostName;

    @Column(columnDefinition = "text")
    private String aliases;

    @Column(name = "label_key", nullable = false, unique = true, columnDefinition = "text")
    private String labelKey;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getSupervisorName() { return supervisorName; }
    public void setSupervisorName(String supervisorName) { this.supervisorName = supervisorName; }
    public String getEntrepreneur() { return entrepreneur; }
    public void setEntrepreneur(String entrepreneur) { this.entrepreneur = entrepreneur; }
    public String getLabel() { return label; }
    public void setLabel(String label) { this.label = label; }
    public String getSettlement() { return settlement; }
    public void setSettlement(String settlement) { this.settlement = settlement; }
    public Integer getStoreNo() { return storeNo; }
    public void setStoreNo(Integer storeNo) { this.storeNo = storeNo; }
    public String getHostCode() { return hostCode; }
    public void setHostCode(String hostCode) { this.hostCode = hostCode; }
    public String getHostName() { return hostName; }
    public void setHostName(String hostName) { this.hostName = hostName; }
    public String getAliases() { return aliases; }
    public void setAliases(String aliases) { this.aliases = aliases; }
    public String getLabelKey() { return labelKey; }
    public void setLabelKey(String labelKey) { this.labelKey = labelKey; }
}
