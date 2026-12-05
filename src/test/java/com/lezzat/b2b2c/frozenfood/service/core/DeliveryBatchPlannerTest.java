package com.lezzat.b2b2c.frozenfood.service.core;

import com.lezzat.b2b2c.frozenfood.entity.EtaBucket;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryBatchPlanner.AlasanTidakTerjadwal;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryBatchPlanner.DiagnostikTidakDigabung;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryBatchPlanner.HasilRencana;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryBatchPlanner.Kandidat;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryBatchPlanner.KodeAlasanTidakDigabung;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryBatchPlanner.Konfigurasi;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryBatchPlanner.StopRencana;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryBatchPlanner.TripRencana;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryProperties.SpeedSlot;
import com.lezzat.b2b2c.frozenfood.service.core.RouteDistanceClient.TableHasil;
import com.lezzat.b2b2c.frozenfood.service.core.RouteDistanceClient.TitikKoordinat;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit test murni DeliveryBatchPlanner (tanpa DB, tanpa Spring, tanpa jaringan).
 */
class DeliveryBatchPlannerTest {

    private static final ZoneId WIB = ZoneId.of("Asia/Jakarta");
    private static final Instant NOW = ZonedDateTime.of(2026, 11, 26, 9, 0, 0, 0, WIB).toInstant();
    private static final TitikKoordinat TOKO = new TitikKoordinat(-7.756318, 110.371033);

    private Konfigurasi defaultConfig() {
        return new Konfigurasi(
                2,     // drivers
                15.0,  // maxWeightKg
                40.0,  // maxVolumeLiter
                25.0,  // avgSpeedKmh
                20,    // prepMinutes
                5,     // stopMinutes
                60,    // maxColdChainMinutes
                8,     // maxStopsPerTrip
                30,    // queueDelayMinutes
                180,   // defaultSlaMinutes
                30,    // expiryBonusMinutes
                25     // maxDeliveries
        );
    }

    // 1. Dua kurir, 6 pesanan di dua klaster berjauhan -> terbentuk 2 trip, tiap klaster satu trip
    @Test
    void duaKurirEnamPesananDiDuaKlasterBerjauhan_terbentukDuaTripPerKlaster() {
        // Klaster Utara (~6 km utara toko)
        Kandidat u1 = kandidat("00000000-0000-0000-0000-000000000001", -7.702, 110.371, 2.0, 4.0, null, null, NOW.minusSeconds(300), false);
        Kandidat u2 = kandidat("00000000-0000-0000-0000-000000000002", -7.704, 110.373, 2.0, 4.0, null, null, NOW.minusSeconds(240), false);
        Kandidat u3 = kandidat("00000000-0000-0000-0000-000000000003", -7.701, 110.369, 2.0, 4.0, null, null, NOW.minusSeconds(180), false);

        // Klaster Selatan (~6 km selatan toko)
        Kandidat s1 = kandidat("00000000-0000-0000-0000-000000000011", -7.810, 110.371, 2.0, 4.0, null, null, NOW.minusSeconds(270), false);
        Kandidat s2 = kandidat("00000000-0000-0000-0000-000000000012", -7.812, 110.373, 2.0, 4.0, null, null, NOW.minusSeconds(210), false);
        Kandidat s3 = kandidat("00000000-0000-0000-0000-000000000013", -7.809, 110.369, 2.0, 4.0, null, null, NOW.minusSeconds(150), false);

        List<Kandidat> semua = List.of(u1, s1, u2, s2, u3, s3);
        TableHasil matriks = bangunMatriksHaversine(semua, "RUTE_ASLI");

        HasilRencana hasil = DeliveryBatchPlanner.rencanakan(semua, matriks, defaultConfig(), NOW);

        assertTrue(hasil.tidakTerjadwal().isEmpty());
        assertEquals(2, hasil.trips().size());
        assertEquals(6, hasil.ringkasan().jumlahPengiriman());
        assertTrue(hasil.ringkasan().kmOptimasi().compareTo(hasil.ringkasan().kmBaselineIndividual()) < 0);
        assertTrue(hasil.ringkasan().persenHemat().compareTo(BigDecimal.ZERO) > 0);

        Set<UUID> klasterUtara = Set.of(u1.idDelivery(), u2.idDelivery(), u3.idDelivery());
        Set<UUID> klasterSelatan = Set.of(s1.idDelivery(), s2.idDelivery(), s3.idDelivery());

        Set<UUID> trip1Ids = hasil.trips().get(0).stops().stream().map(StopRencana::idDelivery).collect(Collectors.toSet());
        Set<UUID> trip2Ids = hasil.trips().get(1).stops().stream().map(StopRencana::idDelivery).collect(Collectors.toSet());

        assertTrue((trip1Ids.equals(klasterUtara) && trip2Ids.equals(klasterSelatan))
                        || (trip1Ids.equals(klasterSelatan) && trip2Ids.equals(klasterUtara)),
                "Tiap trip harus berisi satu klaster utuh. Trip1=" + trip1Ids + ", Trip2=" + trip2Ids);
    }

    // 2. Kapasitas: pesanan 9 kg + 8 kg (batas 15 kg) tidak digabung
    @Test
    void kapasitasBeratMelebihi15Kg_tidakDigabung() {
        // Kedua titik sangat berdekatan (di klaster yang sama)
        Kandidat k1 = kandidat("00000000-0000-0000-0000-000000000101", -7.760, 110.372, 9.0, 10.0, null, null, NOW.minusSeconds(120), false);
        Kandidat k2 = kandidat("00000000-0000-0000-0000-000000000102", -7.761, 110.372, 8.0, 10.0, null, null, NOW.minusSeconds(60), false);

        List<Kandidat> semua = List.of(k1, k2);
        TableHasil matriks = bangunMatriksHaversine(semua, "RUTE_ASLI");

        HasilRencana hasil = DeliveryBatchPlanner.rencanakan(semua, matriks, defaultConfig(), NOW);

        assertEquals(2, hasil.trips().size());
        assertTrue(hasil.tidakTerjadwal().isEmpty());
        for (TripRencana trip : hasil.trips()) {
            assertEquals(1, trip.stops().size());
            assertTrue(trip.bebanKg().doubleValue() <= 15.0);
        }
    }

    // 3. Rantai dingin: rute > 60 menit dipecah, dan pesanan tunggal > 60 menit dilaporkan RANTAI_DINGIN
    @Test
    void rantaiDingin_ruteMelebihi60MenitDipecahDanTunggalMelebihi60MenitDilaporkan() {
        Kandidat k1 = kandidat("00000000-0000-0000-0000-000000000201", -7.76, 110.38, 2.0, 4.0, null, null, NOW.minusSeconds(300), false);
        Kandidat k2 = kandidat("00000000-0000-0000-0000-000000000202", -7.77, 110.39, 2.0, 4.0, null, null, NOW.minusSeconds(200), false);
        Kandidat kTerlaluJauh = kandidat("00000000-0000-0000-0000-000000000203", -7.90, 110.50, 2.0, 4.0, null, null, NOW.minusSeconds(100), false);

        // Matriks jarak (km):
        // 0->1 = 15 km (36m), 1->2 = 12 km (29m -> 36+5+29 = 70m > 60m => tidak boleh digabung!)
        // 0->2 = 15 km (36m <= 60m => layak sebagai trip sendiri)
        // 0->3 = 26 km (63m > 60m => tidakTerjadwal RANTAI_DINGIN)
        double[][] km = {
                {0.0, 15.0, 15.0, 26.0},
                {15.0, 0.0, 12.0, 20.0},
                {15.0, 12.0, 0.0, 20.0},
                {26.0, 20.0, 20.0, 0.0}
        };
        TableHasil matriks = new TableHasil(km, new double[4][4], "RUTE_ASLI");

        HasilRencana hasil = DeliveryBatchPlanner.rencanakan(List.of(k1, k2, kTerlaluJauh), matriks, defaultConfig(), NOW);

        assertEquals(2, hasil.trips().size());
        assertEquals(1, hasil.tidakTerjadwal().size());
        assertEquals(kTerlaluJauh.idDelivery(), hasil.tidakTerjadwal().get(0).idDelivery());
        assertEquals(AlasanTidakTerjadwal.RANTAI_DINGIN, hasil.tidakTerjadwal().get(0).alasan());
    }

    // 4. Slot: slotSelesai ketat didahulukan; slotMulai masa depan menunda waktu berangkat trip
    @Test
    void slotKetatDidahulukanDanSlotMulaiMasaDepanMenundaKeberangkatan() {
        // Skenario A: pesanan slotSelesai ketat vs longgar pada 1 kurir
        Instant slotKetatSelesai = ZonedDateTime.of(2026, 11, 26, 9, 45, 0, 0, WIB).toInstant();
        Instant slotLonggarSelesai = ZonedDateTime.of(2026, 11, 26, 13, 0, 0, 0, WIB).toInstant();

        Kandidat longgar = kandidat("00000000-0000-0000-0000-000000000301", -7.76, 110.372, 2.0, 3.0, null, slotLonggarSelesai, NOW.minusSeconds(600), false);
        Kandidat ketat = kandidat("00000000-0000-0000-0000-000000000302", -7.765, 110.372, 2.0, 3.0, null, slotKetatSelesai, NOW.minusSeconds(60), false);

        // 0->longgar = 6 km (15m), 0->ketat = 4 km (10m), ketat->longgar = 3 km (8m), longgar->ketat = 10 km (24m -> 15+5+24=44m -> tiba 10:04 > 09:45!)
        double[][] kmSlot = {
                {0.0, 6.0, 4.0},
                {6.0, 0.0, 10.0},
                {4.0, 3.0, 0.0}
        };
        Konfigurasi satuKurir = new Konfigurasi(1, 15, 40, 25, 20, 5, 60, 8, 30, 180, 30, 25);
        HasilRencana hasilKetat = DeliveryBatchPlanner.rencanakan(
                List.of(longgar, ketat), new TableHasil(kmSlot, new double[3][3], "RUTE_ASLI"), satuKurir, NOW);

        assertEquals(1, hasilKetat.trips().size());
        TripRencana trip = hasilKetat.trips().get(0);
        // ketat harus berada di urutan 1 (lebih dulu daripada longgar) dan prioritas lebih besar
        assertEquals(ketat.idDelivery(), trip.stops().get(0).idDelivery());
        assertEquals(longgar.idDelivery(), trip.stops().get(1).idDelivery());
        assertTrue(hasilKetat.prioritasPerDelivery().get(ketat.idDelivery())
                > hasilKetat.prioritasPerDelivery().get(longgar.idDelivery()));

        // Skenario B: slotMulai di masa depan (11:00 - 13:00 WIB), jarak 5 km (12 menit)
        // NOW = 09:00, prep = 20m (normal berangkat 09:20), tapi karena slotMulai = 11:00 -> berangkat ditunda ke 10:48!
        Instant slotMulai11 = ZonedDateTime.of(2026, 11, 26, 11, 0, 0, 0, WIB).toInstant();
        Instant slotSelesai13 = ZonedDateTime.of(2026, 11, 26, 13, 0, 0, 0, WIB).toInstant();
        Kandidat masaDepan = kandidat("00000000-0000-0000-0000-000000000303", -7.77, 110.37, 2.0, 3.0, slotMulai11, slotSelesai13, NOW, false);
        double[][] kmSingle = {
                {0.0, 5.0},
                {5.0, 0.0}
        };
        HasilRencana hasilTunda = DeliveryBatchPlanner.rencanakan(
                List.of(masaDepan), new TableHasil(kmSingle, new double[2][2], "RUTE_ASLI"), defaultConfig(), NOW);

        assertEquals(1, hasilTunda.trips().size());
        TripRencana tripTunda = hasilTunda.trips().get(0);
        Instant expectedBerangkat = ZonedDateTime.of(2026, 11, 26, 10, 48, 0, 0, WIB).toInstant();
        assertEquals(expectedBerangkat, tripTunda.berangkatPerkiraan());
        assertEquals(slotMulai11, tripTunda.stops().get(0).estimasiTiba());
    }

    // 5. Pesanan tunggal melebihi kapasitas -> tidakTerjadwal KAPASITAS_TERLAMPAUI
    @Test
    void pesananTunggalMelebihiKapasitas_masukTidakTerjadwalKapasitasTerlampaui() {
        Kandidat raksasa = kandidat("00000000-0000-0000-0000-000000000401", -7.76, 110.37, 18.5, 10.0, null, null, NOW, false);
        Kandidat tanpaKoord = kandidat("00000000-0000-0000-0000-000000000402", null, null, 2.0, 4.0, null, null, NOW, false);

        double[][] km = {
                {0.0, 2.0, 0.0},
                {2.0, 0.0, 0.0},
                {0.0, 0.0, 0.0}
        };
        HasilRencana hasil = DeliveryBatchPlanner.rencanakan(
                List.of(raksasa, tanpaKoord), new TableHasil(km, new double[3][3], "RUTE_ASLI"), defaultConfig(), NOW);

        assertTrue(hasil.trips().isEmpty());
        assertEquals(2, hasil.tidakTerjadwal().size());
        Map<UUID, AlasanTidakTerjadwal> alasanMap = hasil.tidakTerjadwal().stream()
                .collect(Collectors.toMap(DeliveryBatchPlanner.TidakTerjadwal::idDelivery, DeliveryBatchPlanner.TidakTerjadwal::alasan));
        assertEquals(AlasanTidakTerjadwal.KAPASITAS_TERLAMPAUI, alasanMap.get(raksasa.idDelivery()));
        assertEquals(AlasanTidakTerjadwal.KOORDINAT_KOSONG, alasanMap.get(tanpaKoord.idDelivery()));
    }

    // 6. Deterministik: dua kali jalan (meski urutan input berbeda) memberi hasil identik + 2-opt & baseline valid
    @Test
    void deterministikDanBonusKedaluwarsaSertaBaselineValid() {
        Kandidat a = kandidat("00000000-0000-0000-0000-000000000501", -7.760, 110.372, 2.0, 4.0, null, null, NOW.minusSeconds(600), false);
        Kandidat b = kandidat("00000000-0000-0000-0000-000000000502", -7.765, 110.375, 2.0, 4.0, null, null, NOW.minusSeconds(500), true);
        Kandidat c = kandidat("00000000-0000-0000-0000-000000000503", -7.770, 110.378, 2.0, 4.0, null, null, NOW.minusSeconds(400), false);
        Kandidat d = kandidat("00000000-0000-0000-0000-000000000504", -7.762, 110.374, 2.0, 4.0, null, null, NOW.minusSeconds(300), false);

        List<Kandidat> urutan1 = List.of(a, b, c, d);
        List<Kandidat> urutan2 = new ArrayList<>(List.of(d, c, b, a));

        TableHasil matriks1 = bangunMatriksHaversine(urutan1, "RUTE_ASLI");
        Map<UUID, Integer> idxMap = new LinkedHashMap<>();
        for (int i = 0; i < urutan1.size(); i++) {
            idxMap.put(urutan1.get(i).idDelivery(), i + 1);
        }

        HasilRencana h1 = DeliveryBatchPlanner.rencanakan(urutan1, idxMap, matriks1, defaultConfig(), NOW);
        HasilRencana h2 = DeliveryBatchPlanner.rencanakan(urutan2, idxMap, matriks1, defaultConfig(), NOW);

        assertEquals(h1, h2);
        // Bonus kedaluwarsa 30 menit membuat b memiliki skor prioritas lebih tinggi dibanding a meski createdAt lebih baru 100 detik
        assertTrue(h1.prioritasPerDelivery().get(b.idDelivery()) > h1.prioritasPerDelivery().get(a.idDelivery()));
        assertTrue(h1.ringkasan().kmBaselineIndividual().compareTo(BigDecimal.ZERO) > 0);
        assertTrue(h1.ringkasan().kmBaselineUrutanMasuk().compareTo(BigDecimal.ZERO) > 0);
        assertTrue(h1.ringkasan().kmOptimasi().compareTo(h1.ringkasan().kmBaselineUrutanMasuk()) <= 0);
    }

    // 7. Gelombang berikutnya saat semua kurir penuh + ditunda batas perencanaan (> maxDeliveries)
    @Test
    void gelombangBerikutnyaSaatKurirPenuhDanBatasMaxDeliveries() {
        // 1 kurir, maxDeliveries = 2, 3 pesanan masing-masing 10 kg (kapasitas 15 kg -> max 1 pesanan/trip)
        Kandidat k1 = kandidat("00000000-0000-0000-0000-000000000601", -7.76, 110.372, 10.0, 5.0, null, null, NOW.minusSeconds(300), false);
        Kandidat k2 = kandidat("00000000-0000-0000-0000-000000000602", -7.761, 110.372, 10.0, 5.0, null, null, NOW.minusSeconds(200), false);
        Kandidat k3 = kandidat("00000000-0000-0000-0000-000000000603", -7.762, 110.372, 10.0, 5.0, null, null, NOW.minusSeconds(100), false);

        Konfigurasi cfg = new Konfigurasi(1, 15, 40, 25, 20, 5, 60, 8, 30, 180, 30, 2);
        List<Kandidat> semua = List.of(k1, k2, k3);
        TableHasil matriks = bangunMatriksHaversine(semua, "RUTE_ASLI");

        HasilRencana hasil = DeliveryBatchPlanner.rencanakan(semua, matriks, cfg, NOW);

        // k1 gelombang 1, k2 gelombang 2 (berangkat = pulang trip 1 + queueDelay 30m), k3 ditunda batas perencanaan
        assertEquals(2, hasil.trips().size());
        assertEquals(1, hasil.trips().get(0).gelombang());
        assertEquals(2, hasil.trips().get(1).gelombang());
        assertEquals(hasil.trips().get(0).pulangPerkiraan().plusSeconds(30 * 60), hasil.trips().get(1).berangkatPerkiraan());

        assertEquals(1, hasil.tidakTerjadwal().size());
        assertEquals(k3.idDelivery(), hasil.tidakTerjadwal().get(0).idDelivery());
        assertEquals(AlasanTidakTerjadwal.DITUNDA_BATAS_PERENCANAAN, hasil.tidakTerjadwal().get(0).alasan());
    }

    // 8. Tiga stop dalam satu trip: ETA selalu naik monoton & selisih tepat = menitRuas + stopMinutes terkalibrasi
    @Test
    void tigaStopDalamSatuTrip_estimasiTibaNaikMonotonDenganSelisihMenitRuasTambahStopMinutes() {
        Instant jam08Wib = ZonedDateTime.of(2026, 11, 27, 8, 0, 0, 0, WIB).toInstant();
        Kandidat k1 = kandidat("00000000-0000-0000-0000-000000000701", -7.765, 110.371, 2.0, 4.0, null, null, jam08Wib.minusSeconds(300), false);
        Kandidat k2 = kandidat("00000000-0000-0000-0000-000000000702", -7.772, 110.371, 2.0, 4.0, null, null, jam08Wib.minusSeconds(200), false);
        Kandidat k3 = kandidat("00000000-0000-0000-0000-000000000703", -7.780, 110.371, 2.0, 4.0, null, null, jam08Wib.minusSeconds(100), false);

        // 1 kurir agar ketiganya pasti berada di 1 trip, dengan profil kecepatan jam 07-09 (18 km/j) & faktor kalibrasi 1.25
        double faktorPagi = 1.25;
        int stopMenitEfektif = EtaSpeedCalculator.hitungMenitStop(5, faktorPagi); // ceil(6.25) = 7
        Konfigurasi cfg = new Konfigurasi(
                1, 15.0, 40.0, 25.0, 20, 5, 60, 8, 30, 180, 30, 25,
                List.of(new SpeedSlot(7, 9, 18.0)),
                Map.of(EtaBucket.PAGI, faktorPagi),
                WIB
        );

        List<Kandidat> semua = List.of(k1, k2, k3);
        TableHasil matriks = bangunMatriksHaversine(semua, "RUTE_ASLI");
        HasilRencana hasil = DeliveryBatchPlanner.rencanakan(semua, matriks, cfg, jam08Wib);

        assertEquals(1, hasil.trips().size());
        TripRencana trip = hasil.trips().get(0);
        List<StopRencana> stops = trip.stops();
        assertEquals(3, stops.size());

        // Stop 1 = berangkat + menitRuas(1)
        assertEquals(
                trip.berangkatPerkiraan().plus(Duration.ofMinutes(stops.get(0).menitEstimasiRuas())),
                stops.get(0).estimasiTiba()
        );

        // Setiap stop berikutnya naik monoton dan selisihnya tepat menitRuas + stopMenitEfektif
        for (int i = 1; i < stops.size(); i++) {
            StopRencana prev = stops.get(i - 1);
            StopRencana curr = stops.get(i);
            assertFalse(curr.estimasiTiba().isBefore(prev.estimasiTiba()),
                    "Estimasi tiba stop #" + (i + 1) + " tidak boleh lebih awal dari stop #" + i);
            long selisihMenit = Duration.between(prev.estimasiTiba(), curr.estimasiTiba()).toMinutes();
            assertEquals((long) stopMenitEfektif + curr.menitEstimasiRuas(), selisihMenit);
        }
    }

    // 9. Empat titik searah (Timur Laut) dengan batas 60 (paralel + peringatan rantai dingin) vs batas 120 (1 trip)
    @Test
    void empatTitikSearahTimurLaut_batas60ParalelDanBatas120SatuTrip() {
        // 4 pesanan ringan (total 2.4 kg dari 15 kg) searah timur laut dari toko (-7.756318, 110.371033)
        // Jarak progresif ~7 km, ~10 km, ~13 km, ~16 km sepanjang koridor Timur Laut
        Kandidat ne1 = kandidat("00000000-0000-0000-0000-000000000801", -7.710, 110.405, 0.6, 1.0, null, null, NOW.minusSeconds(400), false);
        Kandidat ne2 = kandidat("00000000-0000-0000-0000-000000000802", -7.690, 110.425, 0.6, 1.0, null, null, NOW.minusSeconds(300), false);
        Kandidat ne3 = kandidat("00000000-0000-0000-0000-000000000803", -7.665, 110.445, 0.6, 1.0, null, null, NOW.minusSeconds(200), false);
        Kandidat ne4 = kandidat("00000000-0000-0000-0000-000000000804", -7.640, 110.465, 0.6, 1.0, null, null, NOW.minusSeconds(100), false);

        List<Kandidat> semua = List.of(ne4, ne1, ne3, ne2);
        TableHasil matriks = bangunMatriksHaversine(semua, "RUTE_ASLI");

        // Batas 60 menit (standar)
        HasilRencana hasil60 = DeliveryBatchPlanner.rencanakan(semua, matriks, defaultConfig(), NOW);
        assertTrue(hasil60.tidakTerjadwal().isEmpty());
        assertEquals(2, hasil60.trips().size());
        // Dua kurir berangkat paralel di gelombang 1 (bukan berurutan dengan kurir yang sama)
        assertEquals(1, hasil60.trips().get(0).gelombang());
        assertEquals(1, hasil60.trips().get(1).gelombang());
        assertNotEquals(hasil60.trips().get(0).nomorKurir(), hasil60.trips().get(1).nomorKurir());
        assertEquals(hasil60.trips().get(0).berangkatPerkiraan(), hasil60.trips().get(1).berangkatPerkiraan());
        assertTrue(DeliveryBatchPlanner.hitungPaparanMaksMenit(hasil60) <= 60);
        // Peringatan memuat alasan terstruktur kenapa dua trip berdekatan tidak digabung
        assertTrue(hasil60.peringatan().stream().anyMatch(p -> p.contains("melanggar batas rantai dingin") && p.contains("batas 60 menit")),
                "Seharusnya ada peringatan batas rantai dingin: " + hasil60.peringatan());
        assertEquals(1, hasil60.alasanTidakDigabung().size());
        assertEquals(KodeAlasanTidakDigabung.RANTAI_DINGIN, hasil60.alasanTidakDigabung().get(0).kode());
        assertTrue(hasil60.alasanTidakDigabung().get(0).pesan().contains("paparan ")
                && hasil60.alasanTidakDigabung().get(0).pesan().contains("batas 60 menit"));
        assertTrue(hasil60.peringatan().stream().anyMatch(p -> p.toLowerCase().contains("paralel")),
                "Seharusnya ada penjelasan penjadwalan paralel: " + hasil60.peringatan());

        // Batas 120 menit -> seluruh 4 titik searah tergabung ke 1 trip dengan total km jauh lebih kecil
        Konfigurasi cfg120 = defaultConfig().withMaxColdChainMinutes(120);
        HasilRencana hasil120 = DeliveryBatchPlanner.rencanakan(semua, matriks, cfg120, NOW);
        assertTrue(hasil120.tidakTerjadwal().isEmpty());
        assertEquals(1, hasil120.trips().size());
        assertEquals(4, hasil120.trips().get(0).stops().size());
        assertTrue(hasil120.ringkasan().kmOptimasi().compareTo(hasil60.ringkasan().kmOptimasi()) < 0,
                "Batas 120 menit seharusnya menurunkan total km: 120m=" + hasil120.ringkasan().kmOptimasi()
                        + " vs 60m=" + hasil60.ringkasan().kmOptimasi());
        int paparan120 = DeliveryBatchPlanner.hitungPaparanMaksMenit(hasil120);
        assertTrue(paparan120 > 60 && paparan120 <= 120, "Paparan 120m seharusnya di rentang (60, 120], aktual=" + paparan120);
    }

    // 10. Sektor: titik utara dan selatan tidak berada di trip yang sama bila ada pilihan lebih dekat; deterministik
    @Test
    void sektorUtaraSelatanDipisahDanDeterministik() {
        // Pastikan bearing & sektor murni akurat
        double bearingUtara = DeliveryBatchPlanner.hitungBearingDerajat(TOKO.latitude(), TOKO.longitude(), -7.700, 110.371033);
        double bearingTimurLaut = DeliveryBatchPlanner.hitungBearingDerajat(TOKO.latitude(), TOKO.longitude(), -7.710, 110.415);
        double bearingSelatan = DeliveryBatchPlanner.hitungBearingDerajat(TOKO.latitude(), TOKO.longitude(), -7.810, 110.371033);
        assertTrue(bearingUtara < 5.0 || bearingUtara > 355.0);
        assertTrue(bearingTimurLaut > 30.0 && bearingTimurLaut < 60.0);
        assertEquals(0, DeliveryBatchPlanner.hitungSektor(bearingTimurLaut, 4));
        assertTrue(Math.abs(bearingSelatan - 180.0) < 5.0);

        Kandidat u1 = kandidat("00000000-0000-0000-0000-000000000901", -7.720, 110.375, 1.5, 2.0, null, null, NOW.minusSeconds(500), false);
        Kandidat u2 = kandidat("00000000-0000-0000-0000-000000000902", -7.705, 110.378, 1.5, 2.0, null, null, NOW.minusSeconds(300), false);
        Kandidat s1 = kandidat("00000000-0000-0000-0000-000000000911", -7.795, 110.368, 1.5, 2.0, null, null, NOW.minusSeconds(400), false);
        Kandidat s2 = kandidat("00000000-0000-0000-0000-000000000912", -7.810, 110.365, 1.5, 2.0, null, null, NOW.minusSeconds(200), false);

        List<Kandidat> urutanA = List.of(u1, s1, u2, s2);
        List<Kandidat> urutanB = List.of(s2, u2, s1, u1);
        TableHasil matriks = bangunMatriksHaversine(urutanA, "RUTE_ASLI");
        Map<UUID, Integer> idxMap = new LinkedHashMap<>();
        for (int i = 0; i < urutanA.size(); i++) {
            idxMap.put(urutanA.get(i).idDelivery(), i + 1);
        }

        HasilRencana hA = DeliveryBatchPlanner.rencanakan(urutanA, idxMap, matriks, defaultConfig(), NOW);
        HasilRencana hB = DeliveryBatchPlanner.rencanakan(urutanB, idxMap, matriks, defaultConfig(), NOW);

        assertEquals(hA, hB, "Hasil perencanaan harus 100% deterministik terhadap permutasi input");
        assertEquals(2, hA.trips().size());
        Set<UUID> utara = Set.of(u1.idDelivery(), u2.idDelivery());
        Set<UUID> selatan = Set.of(s1.idDelivery(), s2.idDelivery());
        Set<UUID> t1 = hA.trips().get(0).stops().stream().map(StopRencana::idDelivery).collect(Collectors.toSet());
        Set<UUID> t2 = hA.trips().get(1).stops().stream().map(StopRencana::idDelivery).collect(Collectors.toSet());
        assertTrue((t1.equals(utara) && t2.equals(selatan)) || (t1.equals(selatan) && t2.equals(utara)),
                "Titik utara dan selatan tidak boleh berada di trip yang sama: t1=" + t1 + ", t2=" + t2);
    }

    // 11. Dua kurir, dua kelompok: berangkat bersamaan (paralel), bukan berurutan; gelombang 2 hanya bila semua kurir terpakai
    @Test
    void duaKurirDuaKelompok_berangkatParalel_danTigaKelompokBaruBukaGelombangKedua() {
        // Kelompok 1 & 2 masing-masing 10 kg (kapasitas 15 kg -> pasti 2 trip)
        Kandidat k1 = kandidat("00000000-0000-0000-0000-000000001001", -7.730, 110.385, 10.0, 5.0, null, null, NOW.minusSeconds(300), false);
        Kandidat k2 = kandidat("00000000-0000-0000-0000-000000001002", -7.735, 110.388, 10.0, 5.0, null, null, NOW.minusSeconds(200), false);
        List<Kandidat> dua = List.of(k1, k2);
        HasilRencana hasilDua = DeliveryBatchPlanner.rencanakan(dua, bangunMatriksHaversine(dua, "RUTE_ASLI"), defaultConfig(), NOW);

        assertEquals(2, hasilDua.trips().size());
        assertEquals(1, hasilDua.trips().get(0).gelombang());
        assertEquals(1, hasilDua.trips().get(1).gelombang());
        assertEquals(1, hasilDua.trips().get(0).nomorKurir());
        assertEquals(2, hasilDua.trips().get(1).nomorKurir());
        assertEquals(hasilDua.trips().get(0).berangkatPerkiraan(), hasilDua.trips().get(1).berangkatPerkiraan());
        assertTrue(hasilDua.peringatan().stream().anyMatch(p -> p.toLowerCase().contains("paralel")));

        // Tambah kelompok ke-3 (10 kg) pada 2 kurir -> gelombang 1 pakai 2 kurir paralel, baru gelombang 2 berurutan
        Kandidat k3 = kandidat("00000000-0000-0000-0000-000000001003", -7.732, 110.386, 10.0, 5.0, null, null, NOW.minusSeconds(100), false);
        List<Kandidat> tiga = List.of(k1, k2, k3);
        HasilRencana hasilTiga = DeliveryBatchPlanner.rencanakan(tiga, bangunMatriksHaversine(tiga, "RUTE_ASLI"), defaultConfig(), NOW);

        assertEquals(3, hasilTiga.trips().size());
        assertEquals(2, hasilTiga.trips().stream().filter(t -> t.gelombang() == 1).count());
        assertEquals(1, hasilTiga.trips().stream().filter(t -> t.gelombang() == 2).count());
        assertTrue(hasilTiga.peringatan().stream().anyMatch(p -> p.contains("Gelombang berurutan ke-2")),
                "Seharusnya ada penjelasan gelombang berurutan: " + hasilTiga.peringatan());
    }

    // 12. Profil rantai dingin per kemasan di DeliveryProperties: default STANDAR = 60, bisa pilih profil lain
    @Test
    void profilRantaiDingin_defaultStandar60DanMemakaiProfilAktif() {
        DeliveryProperties props = new DeliveryProperties();
        assertEquals("STANDAR", props.getMotor().getColdChainProfile());
        assertEquals(60, props.getMotor().resolveMaxColdChainMinutes());
        assertEquals(1, props.getMotor().getEffectiveColdChainProfiles().size());
        assertEquals("STANDAR", props.getMotor().getEffectiveColdChainProfiles().get(0).getNama());
        assertEquals(60, props.getMotor().getEffectiveColdChainProfiles().get(0).getMaxMenit());
        assertEquals(4, props.getAutoBatch().getSectorCount());
        assertEquals(50, props.getAutoBatch().getImproveIterations());

        Konfigurasi cfgDefault = Konfigurasi.dariProperties(props);
        assertEquals(60, cfgDefault.maxColdChainMinutes());
        assertEquals(4, cfgDefault.sectorCount());
        assertEquals(50, cfgDefault.improveIterations());

        // Tambah profil kemasan COOLER_ICEPACK = 120 dan aktifkan
        props.getMotor().setColdChainProfiles(List.of(
                new DeliveryProperties.ColdChainProfile("STANDAR", 60),
                new DeliveryProperties.ColdChainProfile("COOLER_ICEPACK", 120)
        ));
        props.getMotor().setColdChainProfile("COOLER_ICEPACK");
        assertEquals(120, props.getMotor().resolveMaxColdChainMinutes());
        assertEquals(120, Konfigurasi.dariProperties(props).maxColdChainMinutes());
    }

    // 13. B5 Test (1), (4), (5): slot 17.00 vs trip berangkat 14.26 -> SLOT_BEDA_WAKTU dengan selisih menit benar;
    //     toleransi 60 -> TUNDA_TERLALU_LAMA; toleransi 120 -> menggabungkan ke 1 trip; diagnostik tidak mengubah rencana
    @Test
    void diagnostikSlotBedaWaktuDanToleransiPenundaan120Menggabungkan() {
        // NOW = 14:06 WIB, prep = 20 menit -> berangkat terawal gelombang 1 = 14:26 WIB
        Instant jam1406 = ZonedDateTime.of(2026, 11, 27, 14, 6, 0, 0, WIB).toInstant();
        Instant slot1700 = ZonedDateTime.of(2026, 11, 27, 17, 0, 0, 0, WIB).toInstant();
        Instant slot1900 = ZonedDateTime.of(2026, 11, 27, 19, 0, 0, 0, WIB).toInstant();

        // 3 stop timur laut (berangkat 14.26) + 1 stop Ngemplak berjarak 3 km dari stop #3 dengan slotMulai 17.00
        UUID idOrderNgemplak = UUID.fromString("12345678-aaaa-bbbb-cccc-000000000004");
        Kandidat s1 = kandidat("00000000-0000-0000-0000-000000001101", -7.735, 110.388, 0.8, 1.0, null, null, jam1406.minusSeconds(300), false);
        Kandidat s2 = kandidat("00000000-0000-0000-0000-000000001102", -7.720, 110.400, 0.8, 1.0, null, null, jam1406.minusSeconds(240), false);
        Kandidat s3 = kandidat("00000000-0000-0000-0000-000000001103", -7.705, 110.412, 0.8, 1.0, null, null, jam1406.minusSeconds(180), false);
        Kandidat ngemplak = new Kandidat(
                UUID.fromString("00000000-0000-0000-0000-000000001104"),
                idOrderNgemplak,
                -7.690, 110.422,
                BigDecimal.valueOf(0.8), BigDecimal.valueOf(1.0),
                slot1700, slot1900,
                jam1406.minusSeconds(120), false
        );

        // Matriks eksak (25 km/j):
        // 0->s1 = 4 km (10m), s1->s2 = 3 km (8m), s2->s3 = 3 km (8m), s3->ngemplak = 2 km (5m)
        // offsetTiba(ngemplak) = 10 + 5 + 8 + 5 + 8 + 5 + 5 = 46 menit!
        // Jika berangkat 14.26 -> tiba 15.12 (108 menit sebelum slot 17.00)!
        double[][] km = {
                {0.0, 4.0, 7.0, 10.0, 12.0},
                {4.0, 0.0, 3.0, 6.0, 8.0},
                {7.0, 3.0, 0.0, 3.0, 5.0},
                {10.0, 6.0, 3.0, 0.0, 2.0},
                {12.0, 8.0, 5.0, 2.0, 0.0}
        };
        TableHasil matriks = new TableHasil(km, new double[5][5], "RUTE_ASLI");
        List<Kandidat> semua = List.of(s1, s2, s3, ngemplak);

        // (1) Default toleransi 0 -> 2 trip, alasan SLOT_BEDA_WAKTU dengan selisih 108 menit & tiba 15.12
        Konfigurasi cfgDefault = defaultConfig(); // slotDelayToleranceMinutes = 0, mergeDiagnoseRadiusKm = 6.0
        HasilRencana hasil0 = DeliveryBatchPlanner.rencanakan(semua, matriks, cfgDefault, jam1406);

        assertEquals(2, hasil0.trips().size());
        assertEquals(1, hasil0.alasanTidakDigabung().size());
        DiagnostikTidakDigabung diag0 = hasil0.alasanTidakDigabung().get(0);
        assertEquals(KodeAlasanTidakDigabung.SLOT_BEDA_WAKTU, diag0.kode());
        assertTrue(diag0.pesan().contains("Order #12345678"), "Pesan: " + diag0.pesan());
        assertTrue(diag0.pesan().contains("17.00"), "Pesan: " + diag0.pesan());
        assertTrue(diag0.pesan().contains("14.26"), "Pesan: " + diag0.pesan());
        assertTrue(diag0.pesan().contains("15.12"), "Pesan: " + diag0.pesan());
        assertTrue(diag0.pesan().contains("108 menit sebelum slot"), "Pesan: " + diag0.pesan());
        assertTrue(hasil0.peringatan().stream().anyMatch(p -> p.contains("SLOT_BEDA_WAKTU") && p.contains("108 menit")));

        // (5) Diagnostik TIDAK mengubah hasil perencanaan (trips, tidakTerjadwal, prioritas, ringkasan identik)
        HasilRencana hasilTanpaDiag = DeliveryBatchPlanner.rencanakan(
                semua, matriks, cfgDefault.withMergeDiagnoseRadiusKm(0.0), jam1406);
        assertTrue(hasilTanpaDiag.alasanTidakDigabung().isEmpty());
        assertEquals(hasilTanpaDiag.trips(), hasil0.trips());
        assertEquals(hasilTanpaDiag.tidakTerjadwal(), hasil0.tidakTerjadwal());
        assertEquals(hasilTanpaDiag.prioritasPerDelivery(), hasil0.prioritasPerDelivery());
        assertEquals(hasilTanpaDiag.ringkasan(), hasil0.ringkasan());

        // Toleransi 60 (< 108) -> tetap 2 trip dengan kode TUNDA_TERLALU_LAMA
        HasilRencana hasilTol60 = DeliveryBatchPlanner.rencanakan(
                semua, matriks, cfgDefault.withSlotDelayToleranceMinutes(60), jam1406);
        assertEquals(2, hasilTol60.trips().size());
        assertEquals(1, hasilTol60.alasanTidakDigabung().size());
        assertEquals(KodeAlasanTidakDigabung.TUNDA_TERLALU_LAMA, hasilTol60.alasanTidakDigabung().get(0).kode());
        assertTrue(hasilTol60.alasanTidakDigabung().get(0).pesan().contains("108")
                && hasilTol60.alasanTidakDigabung().get(0).pesan().contains("60 menit"));

        // (4) Toleransi 120 (>= 108) -> tergabung menjadi 1 trip, Ngemplak TIDAK tiba sebelum slotMulai 17.00
        HasilRencana hasilTol120 = DeliveryBatchPlanner.rencanakan(
                semua, matriks, cfgDefault.withSlotDelayToleranceMinutes(120), jam1406);
        assertEquals(1, hasilTol120.trips().size());
        assertEquals(4, hasilTol120.trips().get(0).stops().size());
        assertTrue(hasilTol120.alasanTidakDigabung().isEmpty());
        StopRencana stopNgemplak = hasilTol120.trips().get(0).stops().stream()
                .filter(s -> s.idDelivery().equals(ngemplak.idDelivery()))
                .findFirst().orElseThrow();
        assertFalse(stopNgemplak.estimasiTiba().isBefore(slot1700),
                "Tidak boleh ada toleransi tiba sebelum slotMulai 17.00");
        assertTrue(DeliveryBatchPlanner.hitungPaparanMaksMenit(hasilTol120) <= 60);
    }

    // 14. B5 Test (2) & (3): kasus rantai dingin -> RANTAI_DINGIN dengan angka; default toleransi 0 identik
    @Test
    void diagnostikRantaiDinginDenganAngkaDanDefaultToleransiNolIdentik() {
        DeliveryProperties props = new DeliveryProperties();
        assertEquals(6.0, props.getAutoBatch().getMergeDiagnoseRadiusKm(), 1e-6);
        assertEquals(0, props.getAutoBatch().getSlotDelayToleranceMinutes());

        // Dua pesanan sangat berdekatan (jarak antar stop 3 km <= 6 km), tapi masing-masing 15 km dari toko
        // 0->1 = 15 km (36m), 1->2 = 3 km (8m + 5m stop = 49m -> masih <= 60).
        // Buat 3 titik: 0->1=15km(36m), 1->2=5km(12m+5m=53m), 2->3=4km(10m+5m=68m > 60m -> dipecah jadi 2 trip!)
        Kandidat k1 = kandidat("00000000-0000-0000-0000-000000001201", -7.690, 110.425, 1.0, 2.0, null, null, NOW.minusSeconds(300), false);
        Kandidat k2 = kandidat("00000000-0000-0000-0000-000000001202", -7.670, 110.440, 1.0, 2.0, null, null, NOW.minusSeconds(200), false);
        Kandidat k3 = kandidat("00000000-0000-0000-0000-000000001203", -7.655, 110.452, 1.0, 2.0, null, null, NOW.minusSeconds(100), false);

        double[][] km = {
                {0.0, 15.0, 18.0, 20.0},
                {15.0, 0.0, 5.0, 9.0},
                {18.0, 5.0, 0.0, 4.0},
                {20.0, 9.0, 4.0, 0.0}
        };
        TableHasil matriks = new TableHasil(km, new double[4][4], "RUTE_ASLI");
        List<Kandidat> semua = List.of(k1, k2, k3);

        Konfigurasi cfg = defaultConfig();
        HasilRencana hasil = DeliveryBatchPlanner.rencanakan(semua, matriks, cfg, NOW);

        assertEquals(2, hasil.trips().size());
        assertEquals(1, hasil.alasanTidakDigabung().size());
        DiagnostikTidakDigabung diag = hasil.alasanTidakDigabung().get(0);
        assertEquals(KodeAlasanTidakDigabung.RANTAI_DINGIN, diag.kode());
        assertTrue(diag.pesan().contains("paparan 68 > batas 60 menit"),
                "Seharusnya memuat angka paparan & batas: " + diag.pesan());

        // Verifikasi default toleransi 0 memberi hasil identik dengan eksplisit 0
        HasilRencana hasilExplisitNol = DeliveryBatchPlanner.rencanakan(
                semua, matriks, cfg.withSlotDelayToleranceMinutes(0), NOW);
        assertEquals(hasil, hasilExplisitNol);
    }

    private Kandidat kandidat(
            String uuid, Double lat, Double lon, double beratKg, double volumeL,
            Instant slotMulai, Instant slotSelesai, Instant createdAt, boolean hampirExp
    ) {
        return new Kandidat(
                UUID.fromString(uuid),
                UUID.randomUUID(),
                lat,
                lon,
                BigDecimal.valueOf(beratKg),
                BigDecimal.valueOf(volumeL),
                slotMulai,
                slotSelesai,
                createdAt,
                hampirExp
        );
    }

    private TableHasil bangunMatriksHaversine(List<Kandidat> kandidatList, String sumber) {
        List<TitikKoordinat> titik = new ArrayList<>();
        titik.add(TOKO);
        for (Kandidat k : kandidatList) {
            titik.add(new TitikKoordinat(k.latitude(), k.longitude()));
        }
        TableHasil fb = RouteDistanceClient.fallbackTableHaversine(titik, 1.3, 25.0);
        return new TableHasil(fb.jarakKm(), fb.durasiMenit(), sumber);
    }
}
