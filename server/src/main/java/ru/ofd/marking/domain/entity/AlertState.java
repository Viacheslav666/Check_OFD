package ru.ofd.marking.domain.entity;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "alert_state")
public class AlertState {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "receipt_id", nullable = false)
    private Long receiptId;
    @Column(name = "alert_kind", nullable = false, length = 32)
    private String alertKind;
    @Column(name = "sent_at", nullable = false)
    private Instant sentAt = Instant.now();

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getReceiptId() { return receiptId; }
    public void setReceiptId(Long receiptId) { this.receiptId = receiptId; }
    public String getAlertKind() { return alertKind; }
    public void setAlertKind(String alertKind) { this.alertKind = alertKind; }
    public Instant getSentAt() { return sentAt; }
    public void setSentAt(Instant sentAt) { this.sentAt = sentAt; }
}
