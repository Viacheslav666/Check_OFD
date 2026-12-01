package ru.ofd.marking.domain.entity;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "draft_name_rule")
public class DraftNameRule {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(length = 12)
    private String inn;
    @Column(name = "match_kind", nullable = false, length = 32)
    private String matchKind;
    @Column(nullable = false, columnDefinition = "text")
    private String pattern;
    @Column(nullable = false)
    private int priority = 100;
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
    public String getMatchKind() { return matchKind; }
    public void setMatchKind(String matchKind) { this.matchKind = matchKind; }
    public String getPattern() { return pattern; }
    public void setPattern(String pattern) { this.pattern = pattern; }
    public int getPriority() { return priority; }
    public void setPriority(int priority) { this.priority = priority; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public String getComment() { return comment; }
    public void setComment(String comment) { this.comment = comment; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
