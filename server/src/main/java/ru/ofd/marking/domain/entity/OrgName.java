package ru.ofd.marking.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** Название юрлица из ОФД (тег 1048 «Пользователь»), как его прислал агент. */
@Entity
@Table(name = "org_name")
public class OrgName {
    @Id
    @Column(length = 12)
    private String inn;
    @Column(nullable = false, length = 500)
    private String name;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public OrgName() {
    }

    public OrgName(String inn, String name) {
        this.inn = inn;
        this.name = name;
    }

    public String getInn() { return inn; }
    public void setInn(String inn) { this.inn = inn; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
