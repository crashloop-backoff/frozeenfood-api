package com.lezzat.b2b2c.frozenfood.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Respons metrik kinerja pengiriman Smart Delivery (khusus ADMIN).
 * Bagian utama menghitung hasil aktual dari trip SELESAI; blok `rencana` memisahkan angka
 * rencana dari trip RENCANA/DISETUJUI agar tidak tercampur dengan hasil nyata.
 */
public record DeliveryMetricsResponse(
        Periode periode,
        int jumlahTrip,
        int jumlahPengiriman,
        BigDecimal kmOptimasi,
        BigDecimal kmBaselineIndividual,
        BigDecimal kmBaselineUrutanMasuk,
        BigDecimal persenHematVsIndividual,
        BigDecimal persenHematVsUrutanMasuk,
        BigDecimal menitRataRataPerPengiriman,
        BigDecimal tepatWaktuPersen,
        int pelanggaranRantaiDinginTrip,
        BigDecimal maeEtaMenit,
        List<KalibrasiRingkas> kalibrasi,
        List<MetrikHarian> perHari,
        MetrikRencana rencana
) {
    public record Periode(LocalDate dari, LocalDate sampai) {
    }

    public record KalibrasiRingkas(String bucket, BigDecimal faktor, int sampel) {
    }

    public record MetrikHarian(
            LocalDate tanggal,
            int trip,
            BigDecimal km,
            BigDecimal kmBaseline,
            BigDecimal tepatWaktuPersen
    ) {
    }

    public record MetrikRencana(
            int jumlahTrip,
            int jumlahPengiriman,
            BigDecimal kmOptimasi,
            BigDecimal kmBaselineIndividual,
            BigDecimal kmBaselineUrutanMasuk,
            BigDecimal persenHematVsIndividual,
            BigDecimal persenHematVsUrutanMasuk
    ) {
    }
}
