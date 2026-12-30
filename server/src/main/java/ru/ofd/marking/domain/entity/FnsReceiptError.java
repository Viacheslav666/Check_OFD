package ru.ofd.marking.domain.entity;

import jakarta.persistence.*;
import java.time.Instant;

/** Ошибка ФНС по чеку (или сводная суточная ошибка по ККТ), собранная агентом из ОФД.ру. */
@Entity
@Table(name = "fns_receipt_error")
public class FnsReceiptError {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "agent_id")
    private Long agentId;

    @Column(name = "dedup_key", nullable = false, unique = true, length = 160)
    private String dedupKey;

    @Column(nullable = false, length = 12)
    private String inn;

    @Column(name = "kkt_reg_number", nullable = false, length = 32)
    private String kktRegNumber;

    @Column(name = "kkt_id")
    private Long kktId;

    @Column(name = "trade_point_id")
    private Long tradePointId;

    @Column(name = "zn_number", length = 64)
    private String znNumber;

    @Column(name = "fn_number", length = 64)
    private String fnNumber;

    @Column(name = "doc_number")
    private Long docNumber;

    @Column(name = "doc_date_time")
    private Instant docDateTime;

    @Column(name = "ofd_date_time")
    private Instant ofdDateTime;

    @Column(name = "error_code", nullable = false, length = 32)
    private String errorCode;

    @Column(name = "error_name", length = 500)
    private String errorName;

    @Column(name = "error_description", columnDefinition = "text")
    private String errorDescription;

    @Column(name = "error_solution", columnDefinition = "text")
    private String errorSolution;

    @Column(name = "error_count", nullable = false)
    private int errorCount = 1;

    @Column(length = 500)
    private String address;

    @Column(name = "collected_at", nullable = false)
    private Instant collectedAt = Instant.now();

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getAgentId() { return agentId; }
    public void setAgentId(Long agentId) { this.agentId = agentId; }
    public String getDedupKey() { return dedupKey; }
    public void setDedupKey(String dedupKey) { this.dedupKey = dedupKey; }
    public String getInn() { return inn; }
    public void setInn(String inn) { this.inn = inn; }
    public String getKktRegNumber() { return kktRegNumber; }
    public void setKktRegNumber(String kktRegNumber) { this.kktRegNumber = kktRegNumber; }
    public Long getKktId() { return kktId; }
    public void setKktId(Long kktId) { this.kktId = kktId; }
    public Long getTradePointId() { return tradePointId; }
    public void setTradePointId(Long tradePointId) { this.tradePointId = tradePointId; }
    public String getZnNumber() { return znNumber; }
    public void setZnNumber(String znNumber) { this.znNumber = znNumber; }
    public String getFnNumber() { return fnNumber; }
    public void setFnNumber(String fnNumber) { this.fnNumber = fnNumber; }
    public Long getDocNumber() { return docNumber; }
    public void setDocNumber(Long docNumber) { this.docNumber = docNumber; }
    public Instant getDocDateTime() { return docDateTime; }
    public void setDocDateTime(Instant docDateTime) { this.docDateTime = docDateTime; }
    public Instant getOfdDateTime() { return ofdDateTime; }
    public void setOfdDateTime(Instant ofdDateTime) { this.ofdDateTime = ofdDateTime; }
    public String getErrorCode() { return errorCode; }
    public void setErrorCode(String errorCode) { this.errorCode = errorCode; }
    public String getErrorName() { return errorName; }
    public void setErrorName(String errorName) { this.errorName = errorName; }
    public String getErrorDescription() { return errorDescription; }
    public void setErrorDescription(String errorDescription) { this.errorDescription = errorDescription; }
    public String getErrorSolution() { return errorSolution; }
    public void setErrorSolution(String errorSolution) { this.errorSolution = errorSolution; }
    public int getErrorCount() { return errorCount; }
    public void setErrorCount(int errorCount) { this.errorCount = errorCount; }
    public String getAddress() { return address; }
    public void setAddress(String address) { this.address = address; }
    public Instant getCollectedAt() { return collectedAt; }
    public void setCollectedAt(Instant collectedAt) { this.collectedAt = collectedAt; }
}
