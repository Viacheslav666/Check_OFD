package ru.ofd.marking.domain.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "pet_volume_rule")
public class PetVolumeRule {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 12)
    private String inn;
    @Column(name = "name_norm", nullable = false, length = 255)
    private String nameNorm;
    @Column(name = "price_rubles", nullable = false, precision = 12, scale = 2)
    private BigDecimal priceRubles;
    @Column(nullable = false, precision = 10, scale = 3)
    private BigDecimal liters;
    @Column(nullable = false)
    private boolean active = true;
    @Column(columnDefinition = "text")
    private String comment;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getInn() { return inn; }
    public void setInn(String inn) { this.inn = inn; }
    public String getNameNorm() { return nameNorm; }
    public void setNameNorm(String nameNorm) { this.nameNorm = nameNorm; }
    public BigDecimal getPriceRubles() { return priceRubles; }
    public void setPriceRubles(BigDecimal priceRubles) { this.priceRubles = priceRubles; }
    public BigDecimal getLiters() { return liters; }
    public void setLiters(BigDecimal liters) { this.liters = liters; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public String getComment() { return comment; }
    public void setComment(String comment) { this.comment = comment; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
