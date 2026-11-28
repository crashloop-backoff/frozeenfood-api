package com.lezzat.b2b2c.frozenfood.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "eta_calibration")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EtaCalibration {

    @Id
    @Column(name = "bucket", length = 20, nullable = false)
    private String bucket;

    @Column(name = "faktor", precision = 5, scale = 3, nullable = false)
    @Builder.Default
    private BigDecimal faktor = new BigDecimal("1.000");

    @Column(name = "jumlah_sampel", nullable = false)
    @Builder.Default
    private Integer jumlahSampel = 0;

    @Column(name = "diperbarui_pada")
    private Instant diperbaruiPada;
}
