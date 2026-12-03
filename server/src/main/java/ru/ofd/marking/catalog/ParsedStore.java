package ru.ofd.marking.catalog;

import java.util.List;

/** Точка из справочника «Магазины по ИП» с супервайзером и хостом NetBird. */
public final class ParsedStore {

    private Long id;
    private final String supervisorName;
    private final String entrepreneur;
    private final String label;
    private final String settlement;
    private final Integer storeNo;
    private final String hostCode;
    private final String hostName;
    private final String hostPhrase;
    private final String aliases;
    private final String labelKey;
    private final List<String> settlementPhrases;
    private final List<String> streetTokens;
    private final List<Integer> houseNumbers;

    public ParsedStore(Long id, String supervisorName, String entrepreneur, String label, String settlement,
                       Integer storeNo, String hostCode, String hostName, String hostPhrase, String aliases,
                       String labelKey, List<String> settlementPhrases, List<String> streetTokens,
                       List<Integer> houseNumbers) {
        this.id = id;
        this.supervisorName = supervisorName;
        this.entrepreneur = entrepreneur;
        this.label = label;
        this.settlement = settlement;
        this.storeNo = storeNo;
        this.hostCode = hostCode;
        this.hostName = hostName;
        this.hostPhrase = hostPhrase;
        this.aliases = aliases;
        this.labelKey = labelKey;
        this.settlementPhrases = settlementPhrases;
        this.streetTokens = streetTokens;
        this.houseNumbers = houseNumbers;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getSupervisorName() { return supervisorName; }
    public String getEntrepreneur() { return entrepreneur; }
    public String getLabel() { return label; }
    public String getSettlement() { return settlement; }
    public Integer getStoreNo() { return storeNo; }
    public String getHostCode() { return hostCode; }
    public String getHostName() { return hostName; }
    public String getHostPhrase() { return hostPhrase; }
    public String getAliases() { return aliases; }
    public String getLabelKey() { return labelKey; }
    public List<String> getSettlementPhrases() { return settlementPhrases; }
    public List<String> getStreetTokens() { return streetTokens; }
    public List<Integer> getHouseNumbers() { return houseNumbers; }
}
