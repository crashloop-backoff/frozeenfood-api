package com.lezzat.b2b2c.frozenfood.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "delivery_trips")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DeliveryTrip {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id_trip", updatable = false, nullable = false)
    private UUID idTrip;

    @Column(name = "nomor_kurir", nullable = false)
    private Integer nomorKurir;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 20, nullable = false)
    @Builder.Default
    private TripStatus status = TripStatus.RENCANA;

    @Column(name = "berangkat_perkiraan")
    private Instant berangkatPerkiraan;

    @Column(name = "pulang_perkiraan")
    private Instant pulangPerkiraan;

    @Column(name = "berangkat_aktual")
    private Instant berangkatAktual;

    @Column(name = "selesai_aktual")
    private Instant selesaiAktual;

    @Column(name = "total_jarak_km", precision = 8, scale = 2)
    private BigDecimal totalJarakKm;

    @Column(name = "total_menit")
    private Integer totalMenit;

    @Column(name = "beban_kg", precision = 8, scale = 3)
    private BigDecimal bebanKg;

    @Column(name = "beban_liter", precision = 8, scale = 3)
    private BigDecimal bebanLiter;

    @Column(name = "sumber_rute", length = 20)
    private String sumberRute;

    @Column(name = "km_baseline_individual", precision = 8, scale = 2)
    private BigDecimal kmBaselineIndividual;

    @Column(name = "km_baseline_urutan_masuk", precision = 8, scale = 2)
    private BigDecimal kmBaselineUrutanMasuk;

    @Column(name = "garis_rute_json", columnDefinition = "TEXT")
    private String garisRuteJson;

    @Column(name = "dibuat_pada")
    private Instant dibuatPada;

    @Column(name = "disetujui_oleh", length = 100)
    private String disetujuiOleh;

    @Column(name = "disetujui_pada")
    private Instant disetujuiPada;

    @PrePersist
    void prePersist() {
        if (this.status == null) {
            this.status = TripStatus.RENCANA;
        }
        if (this.dibuatPada == null) {
            this.dibuatPada = Instant.now();
        }
    }
}
