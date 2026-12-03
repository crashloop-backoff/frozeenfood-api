package com.lezzat.b2b2c.frozenfood.entity;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

import org.hibernate.annotations.SQLDelete;
import org.hibernate.annotations.SQLRestriction;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "expiry_alerts")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@SQLDelete(sql = "UPDATE expiry_alerts SET deleted_at = CURRENT_TIMESTAMP WHERE id_alert = ?")
@SQLRestriction("deleted_at IS NULL")
public class ExpiryAlert {

    private static final ZoneId JAKARTA_ZONE = ZoneId.of("Asia/Jakarta");

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id_alert", updatable = false, nullable = false)
    private UUID idAlert;

    // Relasi Mutlak: Peringatan ini milik batch fisik yang mana?
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "id_prod_batch", nullable = false)
    private ProductBatch productBatch;

    @Column(name = "alert_level", length = 20)
    private String alertLevel;

    @Column(name = "pesan", columnDefinition = "TEXT", nullable = false)
    private String pesan;

    @Column(name = "is_resolved", nullable = false)
    private Boolean isResolved;

    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now(JAKARTA_ZONE);
        this.createdAt = now;
        this.updatedAt = now;
        if (this.isResolved == null) {
            this.isResolved = false; // Default: Peringatan belum ditangani
        }
        if (this.alertLevel == null || this.alertLevel.isBlank()) {
            this.alertLevel = "NEAR_EXPIRY";
        }
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now(JAKARTA_ZONE);
    }
}