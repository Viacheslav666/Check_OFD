package ru.ofd.marking.domain.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "receipt_tara")
public class ReceiptTara {
    @Id
    @Column(name = "receipt_id")
    private Long receiptId;
    @Column(name = "beer_l", nullable = false, precision = 14, scale = 3)
    private BigDecimal beerLiters;
    @Column(name = "pet_cap_l", nullable = false, precision = 14, scale = 3)
    private BigDecimal petCapacityLiters;
    @Column(name = "pet_pcs", nullable = false, precision = 14, scale = 3)
    private BigDecimal petPieces;
    @Column(name = "tara_class", nullable = false, length = 32)
    private String taraClass;
    @Column(name = "tolerance_applied", nullable = false, precision = 10, scale = 3)
    private BigDecimal toleranceApplied;
    @Column(nullable = false)
    private boolean underfill;
    @Column(name = "computed_at", nullable = false)
    private Instant computedAt = Instant.now();

    public Long getReceiptId() { return receiptId; }
    public void setReceiptId(Long receiptId) { this.receiptId = receiptId; }
    public BigDecimal getBeerLiters() { return beerLiters; }
    public void setBeerLiters(BigDecimal beerLiters) { this.beerLiters = beerLiters; }
    public BigDecimal getPetCapacityLiters() { return petCapacityLiters; }
    public void setPetCapacityLiters(BigDecimal petCapacityLiters) { this.petCapacityLiters = petCapacityLiters; }
    public BigDecimal getPetPieces() { return petPieces; }
    public void setPetPieces(BigDecimal petPieces) { this.petPieces = petPieces; }
    public String getTaraClass() { return taraClass; }
    public void setTaraClass(String taraClass) { this.taraClass = taraClass; }
    public BigDecimal getToleranceApplied() { return toleranceApplied; }
    public void setToleranceApplied(BigDecimal toleranceApplied) { this.toleranceApplied = toleranceApplied; }
    public boolean isUnderfill() { return underfill; }
    public void setUnderfill(boolean underfill) { this.underfill = underfill; }
    public Instant getComputedAt() { return computedAt; }
    public void setComputedAt(Instant computedAt) { this.computedAt = computedAt; }
}
