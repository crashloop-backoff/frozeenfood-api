package com.lezzat.b2b2c.frozenfood.service.core;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Semua angka bisnis Smart Delivery ada di sini dan bisa diubah lewat
 * application.yml (prefix: lezzat.delivery) TANPA mengubah kode.
 *
 * Nilai default di bawah = KEPUTUSAN toko (ongkir, jam, radius, jumlah motor)
 * atau ASUMSI sementara (kapasitas motor, kecepatan, waktu persiapan, batas
 * waktu aman barang beku). Yang ASUMSI ditandai jelas di komentar.
 *
 * Catatan: kunci lama lezzat.delivery.max-radius-km dan
 * lezzat.delivery.road-distance-factor tetap dibaca SmartDeliveryService lewat
 * @Value, tidak dipindah ke sini.
 */
@Component
@ConfigurationProperties(prefix = "lezzat.delivery")
@Getter
@Setter
public class DeliveryProperties {

    private double roadDistanceFactor = 1.3;
    private Store store = new Store();
    private Fee fee = new Fee();
    private Motor motor = new Motor();
    private Schedule schedule = new Schedule();
    private Routing routing = new Routing();
    private Unit unit = new Unit();
    private AutoBatch autoBatch = new AutoBatch();
    private List<SpeedSlot> speedProfile = new ArrayList<>();
    private Calibration calibration = new Calibration();
    private Metrics metrics = new Metrics();

    /** Koordinat toko/gudang asal pengiriman (lezzat.delivery.store.*). */
    @Getter
    @Setter
    public static class Store {
        private double latitude = -7.756318;
        private double longitude = 110.371033;
    }

    /** KEPUTUSAN toko: <=5 km gratis, mulai 6 km Rp10.000, naik Rp1.000/km, maks Rp35.000. */
    @Getter
    @Setter
    public static class Fee {
        private int freeKm = 5;
        private BigDecimal baseFee = new BigDecimal("10000");
        private BigDecimal stepFee = new BigDecimal("1000");
        private BigDecimal maxFee = new BigDecimal("35000");
    }

    @Getter
    @Setter
    public static class Motor {
        /** KEPUTUSAN: 2 motor, 2 pengantar. */
        private int drivers = 2;
        /** ASUMSI (belum ada data owner): kapasitas satu motor. */
        private double maxWeightKg = 15;
        private double maxVolumeLiter = 40;
        /** ASUMSI: kecepatan rata-rata motor dalam kota. */
        private double avgSpeedKmh = 25;
        /** ASUMSI: waktu persiapan/packing sebelum berangkat. */
        private int prepMinutes = 20;
        /** ASUMSI: waktu berhenti/serah terima per titik pengantaran (menit). */
        private int stopMinutes = 5;
        /** ASUMSI: batas waktu aman barang beku di perjalanan (cooler box). */
        private int maxColdChainMinutes = 60;
        /** Profil kemasan rantai dingin aktif (default "STANDAR"). */
        private String coldChainProfile = "STANDAR";
        /**
         * Daftar profil kemasan rantai dingin ({nama, maxMenit}).
         * Bila kosong, secara efektif memakai satu profil default "STANDAR" = maxColdChainMinutes (60).
         */
        private List<ColdChainProfile> coldChainProfiles = new ArrayList<>();
        /** ASUMSI: tambahan tunggu bila semua pengantar sedang bertugas. */
        private int queueDelayMinutes = 30;

        /** Mengembalikan daftar profil efektif (minimal satu profil STANDAR). */
        public List<ColdChainProfile> getEffectiveColdChainProfiles() {
            if (coldChainProfiles == null || coldChainProfiles.isEmpty()) {
                return List.of(new ColdChainProfile("STANDAR", maxColdChainMinutes));
            }
            return List.copyOf(coldChainProfiles);
        }

        /**
         * Menentukan batas menit rantai dingin dari profil aktif `coldChainProfile`.
         * Fallback ke `maxColdChainMinutes` (default 60) bila daftar profil kosong atau nama profil tidak ditemukan.
         */
        public int resolveMaxColdChainMinutes() {
            if (coldChainProfiles != null && !coldChainProfiles.isEmpty()) {
                String target = (coldChainProfile == null || coldChainProfile.isBlank())
                        ? "STANDAR"
                        : coldChainProfile.trim();
                for (ColdChainProfile profil : coldChainProfiles) {
                    if (profil != null
                            && profil.getNama() != null
                            && profil.getNama().trim().equalsIgnoreCase(target)
                            && profil.getMaxMenit() > 0) {
                        return profil.getMaxMenit();
                    }
                }
            }
            return maxColdChainMinutes;
        }
    }

    /** Profil batas rantai dingin berdasarkan jenis kemasan (lezzat.delivery.motor.cold-chain-profiles). */
    @Getter
    @Setter
    public static class ColdChainProfile {
        private String nama;
        private int maxMenit;

        public ColdChainProfile() {
        }

        public ColdChainProfile(String nama, int maxMenit) {
            this.nama = nama;
            this.maxMenit = maxMenit;
        }
    }

    /** KEPUTUSAN: buka 09.00-21.00, batas pesan hari yang sama 15.00 (WIB). */
    @Getter
    @Setter
    public static class Schedule {
        private LocalTime open = LocalTime.of(9, 0);
        private LocalTime close = LocalTime.of(21, 0);
        private LocalTime sameDayCutoff = LocalTime.of(15, 0);
        private String zone = "Asia/Jakarta";
    }

    /**
     * Jarak jalan & rute asli lewat OSRM. Default NONAKTIF (enabled = false).
     * Cara mengaktifkan: set lezzat.delivery.routing.enabled=true di application.yml
     * (atau lewat environment variable LEZZAT_DELIVERY_ROUTING_ENABLED=true).
     * Bila aktif tapi gagal/lambat, sistem otomatis memakai Haversine x faktor jalan.
     */
    @Getter
    @Setter
    public static class Routing {
        private boolean enabled = false;
        private String baseUrl = "https://router.project-osrm.org";
        private int timeoutMs = 4000;
        private String userAgent = "LezzatFrozenFood/1.0 (tugas kuliah)";
        private int backfillMaxPerRequest = 3;
    }

    /**
     * ASUMSI: satuan data produk. Kalau products.berat dalam gram, isi
     * weightToKg = 0.001. Kalau products.volume dalam cm3, isi
     * volumeToLiter = 0.001 (1 liter = 1000 cm3); kalau dalam m3, isi 1000.
     */
    @Getter
    @Setter
    public static class Unit {
        private double weightToKg = 1.0;
        private double volumeToLiter = 1.0;
    }

    /** Konfigurasi perencana otomatis (auto-batching) dan slot pengiriman (lezzat.delivery.auto-batch.*). */
    @Getter
    @Setter
    public static class AutoBatch {
        private boolean enabled = false;
        private String cron = "0 */15 6-21 * * *";
        private int maxDeliveries = 25;
        private int maxStopsPerTrip = 8;
        private int defaultSlaMinutes = 180;
        private int expiryBonusMinutes = 30;
        private int expiryThresholdDays = 7;
        private int slotDurationHours = 2;
        private int slotCapacity = 8;
        private int slotLeadBufferMinutes = 30;
        /** Jumlah sektor sudut (bearing) dari toko untuk pengelompokan awal kandidat searah. */
        private int sectorCount = 4;
        /** Batas iterasi perbaikan antar-trip (merge, relocate, swap). */
        private int improveIterations = 50;
        /** Radius jarak antar-stop terdekat (km) untuk mendiagnosis alasan dua trip tidak digabung. */
        private double mergeDiagnoseRadiusKm = 6.0;
        /** Toleransi penundaan keberangkatan trip (menit) untuk menyisipkan pesanan ber-slot (default 0 = perilaku lama). */
        private int slotDelayToleranceMinutes = 0;
    }

    /** Slot kecepatan efektif per jam lokal (dariJam..sampaiJam inklusif, mendukung wrap tengah malam). */
    @Getter
    @Setter
    public static class SpeedSlot {
        private int dariJam;
        private int sampaiJam;
        private double kecepatanKmh;

        public SpeedSlot() {
        }

        public SpeedSlot(int dariJam, int sampaiJam, double kecepatanKmh) {
            this.dariJam = dariJam;
            this.sampaiJam = sampaiJam;
            this.kecepatanKmh = kecepatanKmh;
        }
    }

    /** Konfigurasi kalibrasi ETA otomatis dari data aktual eta_log (lezzat.delivery.calibration.*). */
    @Getter
    @Setter
    public static class Calibration {
        private boolean enabled = true;
        private int minSamples = 5;
        private int windowDays = 30;
        private double clampMin = 0.6;
        private double clampMax = 2.5;
    }

    /** Konfigurasi metrik ketepatan waktu (lezzat.delivery.metrics.*). */
    @Getter
    @Setter
    public static class Metrics {
        private int onTimeToleranceMinutes = 10;
    }
}
