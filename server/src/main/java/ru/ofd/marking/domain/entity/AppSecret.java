package ru.ofd.marking.domain.entity;

import jakarta.persistence.*;
import java.time.Instant;

/** Секрет в шифре. Открытого значения в колонке нет. */
@Entity
@Table(name = "app_secret")
public class AppSecret {
    @Id
    @Column(name = "secret_key", length = 64)
    private String key;
    @Column(name = "cipher_text", nullable = false, columnDefinition = "text")
    private String cipherText;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public String getKey() { return key; }
    public void setKey(String key) { this.key = key; }
    public String getCipherText() { return cipherText; }
    public void setCipherText(String cipherText) { this.cipherText = cipherText; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
