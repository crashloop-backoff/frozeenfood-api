package com.lezzat.b2b2c.frozenfood.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
@Table(name = "eta_log")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EtaLog {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", updatable = false, nullable = false)
    private UUID id;

    @Column(name = "id_delivery")
    private UUID idDelivery;

    @Column(name = "id_trip")
    private UUID idTrip;

    /** Jam berangkat ruas (0-23, zona Asia/Jakarta). */
    @Column(name = "jam_berangkat")
    private Short jamBerangkat;

    /** Hari dalam seminggu ISO-8601: 1 (Senin) .. 7 (Minggu), zona Asia/Jakarta. */
    @Column(name = "hari_minggu")
    private Short hariMinggu;

    @Column(name = "jarak_km", precision = 8, scale = 2)
    private BigDecimal jarakKm;

    @Column(name = "estimasi_menit")
    private Integer estimasiMenit;

    @Column(name = "aktual_menit")
    private Integer aktualMenit;

    @Column(name = "sumber_rute", length = 20)
    private String sumberRute;

    @Column(name = "dicatat_pada")
    private Instant dicatatPada;

    @PrePersist
    void prePersist() {
        if (this.dicatatPada == null) {
            this.dicatatPada = Instant.now();
        }
    }
}
