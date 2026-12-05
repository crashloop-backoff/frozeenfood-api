package com.lezzat.b2b2c.frozenfood.service;

import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryMetricsResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.EtaCalibrationResponse;
import com.lezzat.b2b2c.frozenfood.entity.Delivery;
import com.lezzat.b2b2c.frozenfood.entity.DeliveryTrip;
import com.lezzat.b2b2c.frozenfood.entity.EtaLog;
import com.lezzat.b2b2c.frozenfood.entity.TripStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DeliveryMetricsServiceTest {

    private static final ZoneId WIB = ZoneId.of("Asia/Jakarta");

    @Test
    void hitungMetrik_persenHematTepatWaktuRantaiDinginMaeDanBlokRencanaTerpisah() {
        LocalDate tgl1 = LocalDate.of(2026, 11, 25);
        LocalDate tgl2 = LocalDate.of(2026, 11, 26);

        Instant b1 = ZonedDateTime.of(2026, 11, 25, 10, 0, 0, 0, WIB).toInstant();
        Instant s1End = ZonedDateTime.of(2026, 11, 25, 10, 40, 0, 0, WIB).toInstant(); // 40 menit (aman <= 60)

        DeliveryTrip tripSelesai1 = DeliveryTrip.builder()
                .idTrip(UUID.randomUUID())
                .nomorKurir(1)
                .status(TripStatus.SELESAI)
                .berangkatAktual(b1)
                .selesaiAktual(s1End)
                .totalJarakKm(new BigDecimal("10.00"))
                .kmBaselineIndividual(new BigDecimal("20.00"))
                .kmBaselineUrutanMasuk(new BigDecimal("12.50"))
                .build();

        // Stop 1 (dengan slot): aktual 10:15 <= slotSelesai 10:30 -> TEPAT WAKTU
        Delivery d1 = Delivery.builder()
                .idDelivery(UUID.randomUUID()).trip(tripSelesai1).urutanStop(1)
                .slotSelesai(ZonedDateTime.of(2026, 11, 25, 10, 30, 0, 0, WIB).toInstant())
                .aktualTiba(ZonedDateTime.of(2026, 11, 25, 10, 15, 0, 0, WIB).toInstant())
                .build();
        // Stop 2 (tanpa slot): estimasi 10:25 + toleransi 10m = 10:35, aktual 10:33 -> TEPAT WAKTU
        Delivery d2 = Delivery.builder()
                .idDelivery(UUID.randomUUID()).trip(tripSelesai1).urutanStop(2)
                .estimasiTiba(LocalDateTime.of(2026, 11, 25, 10, 25, 0))
                .aktualTiba(ZonedDateTime.of(2026, 11, 25, 10, 33, 0, 0, WIB).toInstant())
                .build();

        Instant b2 = ZonedDateTime.of(2026, 11, 26, 16, 0, 0, 0, WIB).toInstant();
        Instant s2End = ZonedDateTime.of(2026, 11, 26, 17, 20, 0, 0, WIB).toInstant(); // 80 menit!

        DeliveryTrip tripSelesai2 = DeliveryTrip.builder()
                .idTrip(UUID.randomUUID())
                .nomorKurir(2)
                .status(TripStatus.SELESAI)
                .berangkatAktual(b2)
                .selesaiAktual(s2End)
                .totalJarakKm(new BigDecimal("20.00"))
                .kmBaselineIndividual(new BigDecimal("30.00"))
                .kmBaselineUrutanMasuk(new BigDecimal("27.50"))
                .build();

        // Stop 3 (dengan slot): aktual 16:40 > slotSelesai 16:30 -> TERLAMBAT
        Delivery d3 = Delivery.builder()
                .idDelivery(UUID.randomUUID()).trip(tripSelesai2).urutanStop(1)
                .slotSelesai(ZonedDateTime.of(2026, 11, 26, 16, 30, 0, 0, WIB).toInstant())
                .aktualTiba(ZonedDateTime.of(2026, 11, 26, 16, 40, 0, 0, WIB).toInstant())
                .build();
        // Stop 4 (tanpa slot): estimasi 16:55 + 10m = 17:05, aktual 17:10 -> TERLAMBAT & 70 menit > 60 menit (langgar rantai dingin!)
        Delivery d4 = Delivery.builder()
                .idDelivery(UUID.randomUUID()).trip(tripSelesai2).urutanStop(2)
                .estimasiTiba(LocalDateTime.of(2026, 11, 26, 16, 55, 0))
                .aktualTiba(ZonedDateTime.of(2026, 11, 26, 17, 10, 0, 0, WIB).toInstant())
                .build();

        // Trip RENCANA (tidak boleh tercampur ke angka aktual!)
        DeliveryTrip tripRencana = DeliveryTrip.builder()
                .idTrip(UUID.randomUUID()).nomorKurir(1).status(TripStatus.RENCANA)
                .totalJarakKm(new BigDecimal("8.00"))
                .kmBaselineIndividual(new BigDecimal("16.00"))
                .kmBaselineUrutanMasuk(new BigDecimal("10.00"))
                .build();
        Delivery dRencana = Delivery.builder().idDelivery(UUID.randomUUID()).trip(tripRencana).urutanStop(1).build();

        List<EtaLog> etaLogs = List.of(
                EtaLog.builder().estimasiMenit(10).aktualMenit(12).build(), // |2|
                EtaLog.builder().estimasiMenit(15).aktualMenit(11).build()  // |4| -> MAE = 3.00
        );
        List<EtaCalibrationResponse> kalibrasi = List.of(
                new EtaCalibrationResponse("PAGI", new BigDecimal("1.000"), 0, null),
                new EtaCalibrationResponse("SIANG", new BigDecimal("1.200"), 6, null)
        );

        DeliveryMetricsResponse res = DeliveryMetricsService.hitungMetrik(
                tgl1, tgl2,
                List.of(tripSelesai1, tripSelesai2),
                List.of(tripRencana),
                Map.of(
                        tripSelesai1.getIdTrip(), List.of(d1, d2),
                        tripSelesai2.getIdTrip(), List.of(d3, d4),
                        tripRencana.getIdTrip(), List.of(dRencana)
                ),
                etaLogs,
                kalibrasi,
                10,
                60,
                WIB
        );

        // Metrik aktual (hanya 2 trip SELESAI, 4 pengiriman):
        assertEquals(2, res.jumlahTrip());
        assertEquals(4, res.jumlahPengiriman());
        assertEquals(new BigDecimal("30.00"), res.kmOptimasi());
        assertEquals(new BigDecimal("50.00"), res.kmBaselineIndividual());
        assertEquals(new BigDecimal("40.00"), res.kmBaselineUrutanMasuk());
        // (50-30)/50*100 = 40.00%, (40-30)/40*100 = 25.00%
        assertEquals(new BigDecimal("40.00"), res.persenHematVsIndividual());
        assertEquals(new BigDecimal("25.00"), res.persenHematVsUrutanMasuk());
        // Total menit = 40 + 80 = 120 / 4 pengiriman = 30.00 menit
        assertEquals(new BigDecimal("30.00"), res.menitRataRataPerPengiriman());
        // 2 tepat waktu dari 4 stop = 50.00%
        assertEquals(new BigDecimal("50.00"), res.tepatWaktuPersen());
        // Hanya tripSelesai2 yang melanggar rantai dingin (70 menit > 60 menit)
        assertEquals(1, res.pelanggaranRantaiDinginTrip());
        assertEquals(new BigDecimal("3.00"), res.maeEtaMenit());
        assertEquals(2, res.kalibrasi().size());
        assertEquals(2, res.perHari().size());
        assertEquals(new BigDecimal("100.00"), res.perHari().get(0).tepatWaktuPersen());
        assertEquals(new BigDecimal("0.00"), res.perHari().get(1).tepatWaktuPersen());

        // Blok rencana terpisah:
        assertEquals(1, res.rencana().jumlahTrip());
        assertEquals(1, res.rencana().jumlahPengiriman());
        assertEquals(new BigDecimal("8.00"), res.rencana().kmOptimasi());
        assertEquals(new BigDecimal("50.00"), res.rencana().persenHematVsIndividual());
        assertEquals(new BigDecimal("20.00"), res.rencana().persenHematVsUrutanMasuk());
    }

    @Test
    void hitungMetrik_dataKosongMengembalikanNolDanPersenNullTanpaPembagianNol() {
        LocalDate tgl = LocalDate.of(2026, 11, 26);

        DeliveryMetricsResponse res = DeliveryMetricsService.hitungMetrik(
                tgl.minusDays(29), tgl,
                List.of(), List.of(), Map.of(), List.of(), List.of(),
                10, 60, WIB
        );

        assertEquals(0, res.jumlahTrip());
        assertEquals(0, res.jumlahPengiriman());
        assertEquals(new BigDecimal("0.00"), res.kmOptimasi());
        assertEquals(new BigDecimal("0.00"), res.kmBaselineIndividual());
        assertEquals(new BigDecimal("0.00"), res.kmBaselineUrutanMasuk());
        assertNull(res.persenHematVsIndividual());
        assertNull(res.persenHematVsUrutanMasuk());
        assertEquals(new BigDecimal("0.00"), res.menitRataRataPerPengiriman());
        assertNull(res.tepatWaktuPersen());
        assertEquals(0, res.pelanggaranRantaiDinginTrip());
        assertEquals(new BigDecimal("0.00"), res.maeEtaMenit());
        assertTrue(res.perHari().isEmpty());

        assertEquals(0, res.rencana().jumlahTrip());
        assertNull(res.rencana().persenHematVsIndividual());
        assertNull(res.rencana().persenHematVsUrutanMasuk());
    }
}
