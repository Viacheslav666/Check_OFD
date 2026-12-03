package ru.ofd.marking.domain.entity;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "trade_point")
public class TradePoint {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "key_hash", nullable = false, unique = true, length = 64)
    private String keyHash;
    @Column(nullable = false, columnDefinition = "text")
    private String address;
    @Column(nullable = false, columnDefinition = "text")
    private String place;
    @Column(name = "display_name", nullable = false, columnDefinition = "text")
    private String displayName;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(nullable = false)
    private boolean manual = false;
    @Column(nullable = false)
    private boolean hidden = false;
    @Column(length = 12)
    private String inn;
    @Column(name = "updated_at")
    private Instant updatedAt;

    public boolean isManual() { return manual; }
    public void setManual(boolean manual) { this.manual = manual; }
    public boolean isHidden() { return hidden; }
    public void setHidden(boolean hidden) { this.hidden = hidden; }
    public String getInn() { return inn; }
    public void setInn(String inn) { this.inn = inn; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getKeyHash() { return keyHash; }
    public void setKeyHash(String keyHash) { this.keyHash = keyHash; }
    public String getAddress() { return address; }
    public void setAddress(String address) { this.address = address; }
    public String getPlace() { return place; }
    public void setPlace(String place) { this.place = place; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
