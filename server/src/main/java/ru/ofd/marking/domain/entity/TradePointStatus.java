package ru.ofd.marking.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;

/** Статус торговой точки: работает, закрыта или на ремонте. */
@Entity
@Table(name = "trade_point_status")
public class TradePointStatus {

    public enum Kind {
        ACTIVE, CLOSED, REPAIR
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "trade_point_id", nullable = false)
    private TradePoint tradePoint;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Kind status;

    @Column(name = "date_from", nullable = false)
    private LocalDate dateFrom;

    @Column(name = "date_to")
    private LocalDate dateTo;

    @Column(columnDefinition = "text")
    private String comment;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @Column(name = "updated_by", length = 100)
    private String updatedBy;

    /** Активен в календарный день today (date_to — исключительная граница). */
    public static boolean activeOn(Kind status, LocalDate dateFrom, LocalDate dateTo, LocalDate today) {
        if (status == null || status == Kind.ACTIVE || dateFrom == null || today == null) {
            return false;
        }
        if (dateFrom.isAfter(today)) {
            return false;
        }
        return dateTo == null || dateTo.isAfter(today);
    }

    public boolean activeOn(LocalDate today) {
        return activeOn(status, dateFrom, dateTo, today);
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public TradePoint getTradePoint() { return tradePoint; }
    public void setTradePoint(TradePoint tradePoint) { this.tradePoint = tradePoint; }
    public Kind getStatus() { return status; }
    public void setStatus(Kind status) { this.status = status; }
    public LocalDate getDateFrom() { return dateFrom; }
    public void setDateFrom(LocalDate dateFrom) { this.dateFrom = dateFrom; }
    public LocalDate getDateTo() { return dateTo; }
    public void setDateTo(LocalDate dateTo) { this.dateTo = dateTo; }
    public String getComment() { return comment; }
    public void setComment(String comment) { this.comment = comment; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String updatedBy) { this.updatedBy = updatedBy; }
}
