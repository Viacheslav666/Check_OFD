package ru.ofd.marking.domain.entity;

import jakarta.persistence.*;
import java.time.Instant;

/** Ручная привязка ЗН ККТ к торговой точке (переживает синхронизацию с ОФД). */
@Entity
@Table(name = "trade_point_kkt_binding")
public class TradePointKktBinding {
    @Id
    @Column(name = "serial_number", length = 64)
    private String serialNumber;
    @Column(name = "trade_point_id", nullable = false)
    private Long tradePointId;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected TradePointKktBinding() {
    }

    public TradePointKktBinding(String serialNumber, Long tradePointId) {
        this.serialNumber = serialNumber;
        this.tradePointId = tradePointId;
    }

    public String getSerialNumber() { return serialNumber; }
    public Long getTradePointId() { return tradePointId; }
    public void setTradePointId(Long tradePointId) { this.tradePointId = tradePointId; }
    public Instant getCreatedAt() { return createdAt; }
}