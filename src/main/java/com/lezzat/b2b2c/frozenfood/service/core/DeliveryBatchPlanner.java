package com.lezzat.b2b2c.frozenfood.service.core;

import com.lezzat.b2b2c.frozenfood.entity.EtaBucket;
import com.lezzat.b2b2c.frozenfood.service.core.RouteDistanceClient.TableHasil;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Perencana otomatis (auto-batching) rute kurir motor toko berbasis fungsi murni
 * (tanpa akses database maupun jaringan) agar sepenuhnya deterministik dan mudah diuji unit.
 *
 * Fitur:
 * - Prioritas berdasarkan deadline (slotSelesai atau createdAt + defaultSlaMinutes) + bonus kedaluwarsa.
 * - Pengelompokan awal berdasarkan sektor sudut (bearing) dari toko lalu deadline agar stop searah tergabung.
 * - Penjadwalan kurir paralel lebih dulu (memakai kurir idle sebelum membuka gelombang berurutan).
 * - Penundaan waktu berangkat trip bila tiba lebih awal dari slotMulai (tidak menunggu di lokasi).
 * - Kendala rantai dingin identik dengan DeliveryRoutePlanner (mendukung profil kemasan).
 * - Perbaikan intra-trip (2-opt) dan antar-trip (merge, relocate, swap) hingga improveIterations.
 * - Diagnosis terstruktur pada peringatan[] bila trip berdekatan tidak dapat digabung.
 * - Perhitungan metrik baseline (individual & urutan masuk) serta daftar tidakTerjadwal terstruktur.
 */
public final class DeliveryBatchPlanner {

    private static final double EPSILON_KM = 1e-6;
    private static final double EPSILON_DEG = 1e-6;
    private static final int MAX_2OPT_ITERATIONS = 100;
    private static final long PRIORITAS_BASE = 100_000L;
    private static final double DEFAULT_STORE_LAT = -7.756318;
    private static final double DEFAULT_STORE_LON = 110.371033;
    private static final int DEFAULT_SECTOR_COUNT = 4;
    private static final int DEFAULT_IMPROVE_ITERATIONS = 50;
    private static final double DEFAULT_MERGE_DIAGNOSE_RADIUS_KM = 6.0;
    private static final int DEFAULT_SLOT_DELAY_TOLERANCE_MINUTES = 0;
    private static final DateTimeFormatter JAM_TITIK = DateTimeFormatter.ofPattern("HH.mm");

    private DeliveryBatchPlanner() {
    }

    public enum AlasanTidakTerjadwal {
        KOORDINAT_KOSONG,
        KAPASITAS_TERLAMPAUI,
        RANTAI_DINGIN,
        SLOT_TIDAK_TERPENUHI,
        DITUNDA_BATAS_PERENCANAAN
    }

    public enum KodeAlasanTidakDigabung {
        SLOT_BEDA_WAKTU,
        RANTAI_DINGIN,
        KAPASITAS,
        MAKS_STOP,
        TUNDA_TERLALU_LAMA
    }

    /** Diagnosis pasangan trip (berdasarkan indeks pada daftar hasil.trips()) yang berdekatan namun tidak digabung. */
    public record DiagnostikTidakDigabung(
            int indeksTripA,
            int indeksTripB,
            KodeAlasanTidakDigabung kode,
            String pesan
    ) {
    }

    /** Input ringan trip RENCANA tersimpan untuk menjalankan diagnostik murni pada GET /trips tanpa query berat/OSRM. */
    public record TripTersimpanUntukDiagnostik(
            UUID idTrip,
            int nomorKurir,
            Instant berangkatPerkiraan,
            BigDecimal bebanKg,
            BigDecimal bebanLiter,
            List<Kandidat> stops
    ) {
    }

    /** Hasil diagnostik untuk pasangan trip RENCANA yang sudah memiliki UUID tersimpan. */
    public record DiagnostikTripTersimpan(
            UUID idTripA,
            UUID idTripB,
            KodeAlasanTidakDigabung kode,
            String pesan
    ) {
    }

    public record Kandidat(
            UUID idDelivery,
            UUID idOrder,
            Double latitude,
            Double longitude,
            BigDecimal beratKg,
            BigDecimal volumeLiter,
            Instant slotMulai,
            Instant slotSelesai,
            Instant createdAt,
            boolean batchHampirKedaluwarsa,
            boolean dataDimensiKosong
    ) {
        public Kandidat(
                UUID idDelivery,
                UUID idOrder,
                Double latitude,
                Double longitude,
                BigDecimal beratKg,
                BigDecimal volumeLiter,
                Instant slotMulai,
                Instant slotSelesai,
                Instant createdAt,
                boolean batchHampirKedaluwarsa
        ) {
            this(idDelivery, idOrder, latitude, longitude, beratKg, volumeLiter,
                    slotMulai, slotSelesai, createdAt, batchHampirKedaluwarsa, false);
        }
    }

    public record Konfigurasi(
            int drivers,
            double maxWeightKg,
            double maxVolumeLiter,
            double avgSpeedKmh,
            int prepMinutes,
            int stopMinutes,
            int maxColdChainMinutes,
            int maxStopsPerTrip,
            int queueDelayMinutes,
            int defaultSlaMinutes,
            int expiryBonusMinutes,
            int maxDeliveries,
            List<DeliveryProperties.SpeedSlot> speedProfile,
            Map<EtaBucket, Double> faktorKalibrasiPerBucket,
            ZoneId zone,
            double storeLatitude,
            double storeLongitude,
            int sectorCount,
            int improveIterations,
            double mergeDiagnoseRadiusKm,
            int slotDelayToleranceMinutes
    ) {
        public Konfigurasi(
                int drivers,
                double maxWeightKg,
                double maxVolumeLiter,
                double avgSpeedKmh,
                int prepMinutes,
                int stopMinutes,
                int maxColdChainMinutes,
                int maxStopsPerTrip,
                int queueDelayMinutes,
                int defaultSlaMinutes,
                int expiryBonusMinutes,
                int maxDeliveries
        ) {
            this(drivers, maxWeightKg, maxVolumeLiter, avgSpeedKmh, prepMinutes, stopMinutes,
                    maxColdChainMinutes, maxStopsPerTrip, queueDelayMinutes, defaultSlaMinutes,
                    expiryBonusMinutes, maxDeliveries, List.of(), Map.of(), ZoneId.of("Asia/Jakarta"),
                    DEFAULT_STORE_LAT, DEFAULT_STORE_LON, DEFAULT_SECTOR_COUNT, DEFAULT_IMPROVE_ITERATIONS,
                    DEFAULT_MERGE_DIAGNOSE_RADIUS_KM, DEFAULT_SLOT_DELAY_TOLERANCE_MINUTES);
        }

        public Konfigurasi(
                int drivers,
                double maxWeightKg,
                double maxVolumeLiter,
                double avgSpeedKmh,
                int prepMinutes,
                int stopMinutes,
                int maxColdChainMinutes,
                int maxStopsPerTrip,
                int queueDelayMinutes,
                int defaultSlaMinutes,
                int expiryBonusMinutes,
                int maxDeliveries,
                List<DeliveryProperties.SpeedSlot> speedProfile,
                Map<EtaBucket, Double> faktorKalibrasiPerBucket,
                ZoneId zone
        ) {
            this(drivers, maxWeightKg, maxVolumeLiter, avgSpeedKmh, prepMinutes, stopMinutes,
                    maxColdChainMinutes, maxStopsPerTrip, queueDelayMinutes, defaultSlaMinutes,
                    expiryBonusMinutes, maxDeliveries, speedProfile, faktorKalibrasiPerBucket, zone,
                    DEFAULT_STORE_LAT, DEFAULT_STORE_LON, DEFAULT_SECTOR_COUNT, DEFAULT_IMPROVE_ITERATIONS,
                    DEFAULT_MERGE_DIAGNOSE_RADIUS_KM, DEFAULT_SLOT_DELAY_TOLERANCE_MINUTES);
        }

        public Konfigurasi(
                int drivers,
                double maxWeightKg,
                double maxVolumeLiter,
                double avgSpeedKmh,
                int prepMinutes,
                int stopMinutes,
                int maxColdChainMinutes,
                int maxStopsPerTrip,
                int queueDelayMinutes,
                int defaultSlaMinutes,
                int expiryBonusMinutes,
                int maxDeliveries,
                List<DeliveryProperties.SpeedSlot> speedProfile,
                Map<EtaBucket, Double> faktorKalibrasiPerBucket,
                ZoneId zone,
                double storeLatitude,
                double storeLongitude,
                int sectorCount,
                int improveIterations
        ) {
            this(drivers, maxWeightKg, maxVolumeLiter, avgSpeedKmh, prepMinutes, stopMinutes,
                    maxColdChainMinutes, maxStopsPerTrip, queueDelayMinutes, defaultSlaMinutes,
                    expiryBonusMinutes, maxDeliveries, speedProfile, faktorKalibrasiPerBucket, zone,
                    storeLatitude, storeLongitude, sectorCount, improveIterations,
                    DEFAULT_MERGE_DIAGNOSE_RADIUS_KM, DEFAULT_SLOT_DELAY_TOLERANCE_MINUTES);
        }

        public double faktorUntukJam(int jamLokal) {
            if (faktorKalibrasiPerBucket == null || faktorKalibrasiPerBucket.isEmpty()) {
                return 1.0;
            }
            return faktorKalibrasiPerBucket.getOrDefault(EtaBucket.dariJam(jamLokal), 1.0);
        }

        public ZoneId zoneEfektif() {
            return zone != null ? zone : ZoneId.of("Asia/Jakarta");
        }

        public int sectorCountEfektif() {
            return Math.max(1, sectorCount);
        }

        public int improveIterationsEfektif() {
            return Math.max(0, improveIterations);
        }

        public double mergeDiagnoseRadiusKmEfektif() {
            return Double.isFinite(mergeDiagnoseRadiusKm) && mergeDiagnoseRadiusKm > 0
                    ? mergeDiagnoseRadiusKm : 0.0;
        }

        public int slotDelayToleranceMinutesEfektif() {
            return Math.max(0, slotDelayToleranceMinutes);
        }

        public Konfigurasi withMaxColdChainMinutes(int batasBaruMenit) {
            return new Konfigurasi(
                    drivers, maxWeightKg, maxVolumeLiter, avgSpeedKmh, prepMinutes, stopMinutes,
                    batasBaruMenit, maxStopsPerTrip, queueDelayMinutes, defaultSlaMinutes,
                    expiryBonusMinutes, maxDeliveries, speedProfile, faktorKalibrasiPerBucket, zone,
                    storeLatitude, storeLongitude, sectorCount, improveIterations,
                    mergeDiagnoseRadiusKm, slotDelayToleranceMinutes
            );
        }

        public Konfigurasi withSlotDelayToleranceMinutes(int toleransiBaruMenit) {
            return new Konfigurasi(
                    drivers, maxWeightKg, maxVolumeLiter, avgSpeedKmh, prepMinutes, stopMinutes,
                    maxColdChainMinutes, maxStopsPerTrip, queueDelayMinutes, defaultSlaMinutes,
                    expiryBonusMinutes, maxDeliveries, speedProfile, faktorKalibrasiPerBucket, zone,
                    storeLatitude, storeLongitude, sectorCount, improveIterations,
                    mergeDiagnoseRadiusKm, Math.max(0, toleransiBaruMenit)
            );
        }

        public Konfigurasi withMergeDiagnoseRadiusKm(double radiusBaruKm) {
            return new Konfigurasi(
                    drivers, maxWeightKg, maxVolumeLiter, avgSpeedKmh, prepMinutes, stopMinutes,
                    maxColdChainMinutes, maxStopsPerTrip, queueDelayMinutes, defaultSlaMinutes,
                    expiryBonusMinutes, maxDeliveries, speedProfile, faktorKalibrasiPerBucket, zone,
                    storeLatitude, storeLongitude, sectorCount, improveIterations,
                    radiusBaruKm, slotDelayToleranceMinutes
            );
        }

        public static Konfigurasi dariProperties(DeliveryProperties props) {
            return dariProperties(props, Map.of());
        }

        public static Konfigurasi dariProperties(
                DeliveryProperties props,
                Map<EtaBucket, Double> faktorKalibrasiPerBucket
        ) {
            DeliveryProperties.Motor m = props.getMotor();
            DeliveryProperties.AutoBatch ab = props.getAutoBatch();
            DeliveryProperties.Store store = props.getStore();
            ZoneId zone = (props.getSchedule() != null && props.getSchedule().getZone() != null)
                    ? ZoneId.of(props.getSchedule().getZone())
                    : ZoneId.of("Asia/Jakarta");
            List<DeliveryProperties.SpeedSlot> profil = props.getSpeedProfile() != null
                    ? List.copyOf(props.getSpeedProfile())
                    : List.of();
            Map<EtaBucket, Double> faktor = new EnumMap<>(EtaBucket.class);
            if (faktorKalibrasiPerBucket != null) {
                faktor.putAll(faktorKalibrasiPerBucket);
            }
            double storeLat = store != null ? store.getLatitude() : DEFAULT_STORE_LAT;
            double storeLon = store != null ? store.getLongitude() : DEFAULT_STORE_LON;
            return new Konfigurasi(
                    Math.max(1, m.getDrivers()),
                    m.getMaxWeightKg(),
                    m.getMaxVolumeLiter(),
                    m.getAvgSpeedKmh(),
                    m.getPrepMinutes(),
                    m.getStopMinutes(),
                    m.resolveMaxColdChainMinutes(),
                    Math.max(1, ab.getMaxStopsPerTrip()),
                    m.getQueueDelayMinutes(),
                    ab.getDefaultSlaMinutes(),
                    ab.getExpiryBonusMinutes(),
                    Math.max(1, ab.getMaxDeliveries()),
                    profil,
                    Collections.unmodifiableMap(faktor),
                    zone,
                    storeLat,
                    storeLon,
                    Math.max(1, ab.getSectorCount()),
                    Math.max(0, ab.getImproveIterations()),
                    Math.max(0.0, ab.getMergeDiagnoseRadiusKm()),
                    Math.max(0, ab.getSlotDelayToleranceMinutes())
            );
        }
    }

    public record StopRencana(
            int urutanStop,
            UUID idDelivery,
            UUID idOrder,
            BigDecimal jarakRuasKm,
            int menitEstimasiRuas,
            Instant estimasiTiba,
            int prioritas
    ) {
    }

    public record TripRencana(
            int nomorKurir,
            int gelombang,
            Instant berangkatPerkiraan,
            Instant pulangPerkiraan,
            BigDecimal totalJarakKm,
            int totalMenit,
            BigDecimal bebanKg,
            BigDecimal bebanLiter,
            String sumberRute,
            BigDecimal kmBaselineIndividual,
            BigDecimal kmBaselineUrutanMasuk,
            List<StopRencana> stops
    ) {
    }

    public record TidakTerjadwal(
            UUID idDelivery,
            UUID idOrder,
            AlasanTidakTerjadwal alasan,
            String keterangan
    ) {
    }

    public record RingkasanRencana(
            int jumlahTrip,
            int jumlahPengiriman,
            BigDecimal kmOptimasi,
            BigDecimal kmBaselineIndividual,
            BigDecimal kmBaselineUrutanMasuk,
            BigDecimal persenHemat
    ) {
    }

    public record HasilRencana(
            List<TripRencana> trips,
            List<TidakTerjadwal> tidakTerjadwal,
            Map<UUID, Integer> prioritasPerDelivery,
            List<String> peringatan,
            RingkasanRencana ringkasan,
            List<DiagnostikTidakDigabung> alasanTidakDigabung
    ) {
        public HasilRencana(
                List<TripRencana> trips,
                List<TidakTerjadwal> tidakTerjadwal,
                Map<UUID, Integer> prioritasPerDelivery,
                List<String> peringatan,
                RingkasanRencana ringkasan
        ) {
            this(trips, tidakTerjadwal, prioritasPerDelivery, peringatan, ringkasan, List.of());
        }
    }

    private record KandidatTerhitung(
            Kandidat kandidat,
            int matrixIndex,
            Instant createdAtEfektif,
            Instant deadlineEfektif,
            int skorPrioritas,
            double bearingDerajat,
            int sektor,
            double jarakDariTokoKm
    ) {
    }

    private record EvaluasiTrip(
            Instant berangkatPerkiraan,
            Instant pulangPerkiraan,
            BigDecimal totalJarakKm,
            int totalMenit,
            BigDecimal bebanKg,
            BigDecimal bebanLiter,
            List<BigDecimal> jarakRuasKm,
            List<Integer> menitRuas,
            List<Instant> estimasiTiba
    ) {
    }

    private static final class TripTerbuka {
        int nomorKurir;
        int gelombang;
        Instant earliestDeparture;
        final List<KandidatTerhitung> stops;
        EvaluasiTrip evaluasi;

        TripTerbuka(int nomorKurir, int gelombang, Instant earliestDeparture,
                    List<KandidatTerhitung> stops, EvaluasiTrip evaluasi) {
            this.nomorKurir = nomorKurir;
            this.gelombang = gelombang;
            this.earliestDeparture = earliestDeparture;
            this.stops = new ArrayList<>(stops);
            this.evaluasi = evaluasi;
        }
    }

    private record PilihanSisipan(
            TripTerbuka trip,
            int posisi,
            double deltaJarakKm,
            EvaluasiTrip evaluasiBaru
    ) {
    }

    private enum JenisPerbaikan {
        MERGE,
        RELOCATE,
        SWAP
    }

    private record LangkahPerbaikan(
            JenisPerbaikan jenis,
            double penghematanKm,
            int idxA,
            int idxB,
            List<KandidatTerhitung> stopsBaruA,
            EvaluasiTrip evalBaruA,
            List<KandidatTerhitung> stopsBaruB,
            EvaluasiTrip evalBaruB
    ) {
    }

    private record UrutanDenganEvaluasi(
            List<KandidatTerhitung> stops,
            EvaluasiTrip evaluasi
    ) {
    }

    /**
     * Menghitung sudut arah (bearing/azimuth) dalam derajat [0, 360) dari titik asal ke tujuan
     * (0 = Utara, 90 = Timur, 180 = Selatan, 270 = Barat).
     */
    public static double hitungBearingDerajat(
            double latAsal,
            double lonAsal,
            double latTujuan,
            double lonTujuan
    ) {
        double phi1 = Math.toRadians(latAsal);
        double phi2 = Math.toRadians(latTujuan);
        double dLambda = Math.toRadians(lonTujuan - lonAsal);
        double y = Math.sin(dLambda) * Math.cos(phi2);
        double x = Math.cos(phi1) * Math.sin(phi2)
                - Math.sin(phi1) * Math.cos(phi2) * Math.cos(dLambda);
        if (Math.abs(x) < 1e-12 && Math.abs(y) < 1e-12) {
            return 0.0;
        }
        double deg = Math.toDegrees(Math.atan2(y, x));
        double normalized = (deg + 360.0) % 360.0;
        return normalized >= 360.0 ? 0.0 : normalized;
    }

    /** Memetakan sudut bearing [0, 360) ke indeks sektor [0, sectorCount - 1]. */
    public static int hitungSektor(double bearingDerajat, int sectorCount) {
        int n = Math.max(1, sectorCount);
        double normalized = ((bearingDerajat % 360.0) + 360.0) % 360.0;
        int sektor = (int) Math.floor(normalized / (360.0 / n));
        return Math.min(n - 1, Math.max(0, sektor));
    }

    /** Menghitung selisih sudut terkecil [0, 180] antara dua bearing dalam derajat. */
    public static double selisihSudutDerajat(double bearingA, double bearingB) {
        double diff = Math.abs(bearingA - bearingB) % 360.0;
        return diff > 180.0 ? 360.0 - diff : diff;
    }

    /**
     * Menghitung waktu paparan maksimum (menit) sebuah paket di luar freezer
     * dari waktu berangkat trip hingga estimasi tiba di stop, lintas seluruh trip.
     */
    public static int hitungPaparanMaksMenit(HasilRencana hasil) {
        if (hasil == null || hasil.trips() == null || hasil.trips().isEmpty()) {
            return 0;
        }
        int maks = 0;
        for (TripRencana trip : hasil.trips()) {
            if (trip.berangkatPerkiraan() == null || trip.stops() == null) {
                continue;
            }
            for (StopRencana stop : trip.stops()) {
                if (stop.estimasiTiba() != null) {
                    int menit = (int) Math.max(0L,
                            Duration.between(trip.berangkatPerkiraan(), stop.estimasiTiba()).toMinutes());
                    if (menit > maks) {
                        maks = menit;
                    }
                }
            }
        }
        return maks;
    }

    /**
     * Mengurutkan kandidat secara deterministik berdasarkan deadline efektif ASC, createdAt ASC, idDelivery ASC.
     * Dipakai juga oleh service sebelum memotong batas max-deliveries untuk pemanggilan OSRM Table API.
     */
    public static List<Kandidat> urutkanKandidat(List<Kandidat> kandidatList, Konfigurasi config, Instant now) {
        if (kandidatList == null || kandidatList.isEmpty()) {
            return List.of();
        }
        return kandidatList.stream()
                .sorted(comparatorKandidat(config, now))
                .toList();
    }

    /** Menghitung skor prioritas integer (makin besar makin mendesak). */
    public static int hitungSkorPrioritas(Instant deadlineEfektif, Instant now) {
        long sisaMenit = Duration.between(now, deadlineEfektif).toMinutes();
        long skor = PRIORITAS_BASE - sisaMenit;
        if (skor < 1L) {
            return 1;
        }
        if (skor > 1_000_000L) {
            return 1_000_000;
        }
        return (int) skor;
    }

    /** Menghitung deadline efektif satu kandidat (memperhitungkan slotSelesai / default SLA dan bonus kedaluwarsa). */
    public static Instant hitungDeadlineEfektif(Kandidat k, Konfigurasi config, Instant now) {
        Instant created = k.createdAt() != null ? k.createdAt() : now;
        Instant deadlineDasar = (k.slotSelesai() != null)
                ? k.slotSelesai()
                : created.plus(Duration.ofMinutes(config.defaultSlaMinutes()));
        if (k.batchHampirKedaluwarsa()) {
            return deadlineDasar.minus(Duration.ofMinutes(config.expiryBonusMinutes()));
        }
        return deadlineDasar;
    }

    /**
     * Overload praktis saat matriks dibangun langsung dengan indeks: 0 = toko, i + 1 = kandidatList.get(i).
     */
    public static HasilRencana rencanakan(
            List<Kandidat> kandidatList,
            TableHasil matriks,
            Konfigurasi config,
            Instant now
    ) {
        Map<UUID, Integer> indeks = new LinkedHashMap<>();
        if (kandidatList != null) {
            for (int i = 0; i < kandidatList.size(); i++) {
                Kandidat k = kandidatList.get(i);
                if (k != null && k.idDelivery() != null) {
                    indeks.put(k.idDelivery(), i + 1);
                }
            }
        }
        return rencanakan(kandidatList, indeks, matriks, config, now);
    }

    /**
     * Fungsi perencanaan utama (murni & deterministik).
     *
     * @param kandidatList daftar kandidat delivery (termasuk yang mungkin tanpa koordinat atau berlebih)
     * @param indeksMatriks peta idDelivery -> indeks titik pada matriks (indeks 0 selalu toko)
     * @param matriks hasil RouteDistanceClient.table(...)
     * @param config konfigurasi armada & aturan bisnis
     * @param now waktu sekarang dari Clock
     */
    public static HasilRencana rencanakan(
            List<Kandidat> kandidatList,
            Map<UUID, Integer> indeksMatriks,
            TableHasil matriks,
            Konfigurasi config,
            Instant now
    ) {
        if (config == null) {
            throw new IllegalArgumentException("Konfigurasi perencanaan tidak boleh kosong");
        }
        if (config.avgSpeedKmh() <= 0) {
            throw new IllegalArgumentException("Kecepatan rata-rata motor harus lebih dari 0");
        }
        if (now == null) {
            throw new IllegalArgumentException("Waktu sekarang tidak boleh kosong");
        }

        List<TidakTerjadwal> tidakTerjadwal = new ArrayList<>();
        Map<UUID, Integer> prioritasPerDelivery = new LinkedHashMap<>();
        Set<String> peringatan = new LinkedHashSet<>();

        if (kandidatList == null || kandidatList.isEmpty()) {
            return new HasilRencana(
                    List.of(),
                    List.of(),
                    Map.of(),
                    List.of(),
                    new RingkasanRencana(0, 0, nol2(), nol2(), nol2(), nol2())
            );
        }

        String sumberRute = (matriks != null && matriks.sumberRute() != null)
                ? matriks.sumberRute()
                : "PERKIRAAN";
        if ("PERKIRAAN".equals(sumberRute)) {
            peringatan.add(DeliveryRoutePlanner.PERINGATAN_FALLBACK);
        }

        List<Kandidat> terurutPrioritas = urutkanKandidat(kandidatList, config, now);
        int jumlahKurir = Math.max(1, config.drivers());
        int maxDeliveries = Math.max(1, config.maxDeliveries());
        int sectorCount = config.sectorCountEfektif();
        Instant berangkatTerawalGelombang1 = now.plus(Duration.ofMinutes(Math.max(0, config.prepMinutes())));

        // 1. Validasi kandidat + hitung skor prioritas, bearing, sektor, dan jarak dari toko
        List<KandidatTerhitung> siapDijadwalkan = new ArrayList<>();
        int hitunganDalamBatas = 0;

        for (Kandidat k : terurutPrioritas) {
            Instant created = k.createdAt() != null ? k.createdAt() : now;
            Instant deadline = hitungDeadlineEfektif(k, config, now);
            int skor = hitungSkorPrioritas(deadline, now);
            prioritasPerDelivery.put(k.idDelivery(), skor);

            if (k.dataDimensiKosong()) {
                String idPesanan = k.idOrder() != null ? k.idOrder().toString() : k.idDelivery().toString();
                peringatan.add("Data berat/volume produk kosong untuk pesanan #" + idPesanan
                        + "; batas kapasitas tidak dapat divalidasi.");
            }

            if (!koordinatValid(k)) {
                tidakTerjadwal.add(new TidakTerjadwal(
                        k.idDelivery(), k.idOrder(), AlasanTidakTerjadwal.KOORDINAT_KOSONG,
                        "Pengiriman belum memiliki koordinat tujuan yang valid"));
                continue;
            }

            hitunganDalamBatas++;
            if (hitunganDalamBatas > maxDeliveries) {
                tidakTerjadwal.add(new TidakTerjadwal(
                        k.idDelivery(), k.idOrder(), AlasanTidakTerjadwal.DITUNDA_BATAS_PERENCANAAN,
                        "Melebihi batas maksimal " + maxDeliveries + " pengiriman per sekali perencanaan"));
                continue;
            }

            Integer idx = indeksMatriks != null ? indeksMatriks.get(k.idDelivery()) : null;
            if (idx == null || matriks == null || matriks.jarakKm() == null
                    || idx < 1 || idx >= matriks.jarakKm().length) {
                tidakTerjadwal.add(new TidakTerjadwal(
                        k.idDelivery(), k.idOrder(), AlasanTidakTerjadwal.DITUNDA_BATAS_PERENCANAAN,
                        "Titik pengiriman tidak tersedia pada matriks jarak"));
                continue;
            }

            BigDecimal berat = safeNonNeg(k.beratKg());
            BigDecimal volume = safeNonNeg(k.volumeLiter());
            if (berat.doubleValue() > config.maxWeightKg() || volume.doubleValue() > config.maxVolumeLiter()) {
                tidakTerjadwal.add(new TidakTerjadwal(
                        k.idDelivery(), k.idOrder(), AlasanTidakTerjadwal.KAPASITAS_TERLAMPAUI,
                        "Muatan pengiriman (" + berat.setScale(2, RoundingMode.HALF_UP) + " kg / "
                                + volume.setScale(2, RoundingMode.HALF_UP) + " L) melebihi kapasitas satu motor ("
                                + config.maxWeightKg() + " kg / " + config.maxVolumeLiter() + " L)"));
                continue;
            }

            if (k.slotMulai() != null && k.slotSelesai() != null && k.slotMulai().isAfter(k.slotSelesai())) {
                tidakTerjadwal.add(new TidakTerjadwal(
                        k.idDelivery(), k.idOrder(), AlasanTidakTerjadwal.SLOT_TIDAK_TERPENUHI,
                        "Rentang slot pengiriman tidak valid (slotMulai melewati slotSelesai)"));
                continue;
            }

            BigDecimal jarakDariToko = jarakMatriksKm(matriks, 0, idx);
            double bearing = hitungBearingDerajat(
                    config.storeLatitude(), config.storeLongitude(), k.latitude(), k.longitude());
            int sektor = hitungSektor(bearing, sectorCount);

            KandidatTerhitung kt = new KandidatTerhitung(
                    k, idx, created, deadline, skor, bearing, sektor, jarakDariToko.doubleValue());

            Instant referensiJamTunggal = (k.slotMulai() != null && k.slotMulai().isAfter(berangkatTerawalGelombang1))
                    ? k.slotMulai()
                    : berangkatTerawalGelombang1;
            int jamTunggal = referensiJamTunggal.atZone(config.zoneEfektif()).getHour();
            double kecepatanTunggal = EtaSpeedCalculator.kecepatanEfektif(
                    jamTunggal, config.faktorUntukJam(jamTunggal), config.avgSpeedKmh(), config.speedProfile());
            int menitDariToko = EtaSpeedCalculator.hitungMenitPerjalanan(jarakDariToko, kecepatanTunggal);
            if (menitDariToko > config.maxColdChainMinutes()) {
                tidakTerjadwal.add(new TidakTerjadwal(
                        k.idDelivery(), k.idOrder(), AlasanTidakTerjadwal.RANTAI_DINGIN,
                        "Waktu tempuh langsung dari toko (" + menitDariToko
                                + " menit) melampaui batas rantai dingin (" + config.maxColdChainMinutes() + " menit)"));
                continue;
            }

            EvaluasiTrip cekTunggal = evaluasiUrutan(List.of(kt), berangkatTerawalGelombang1, matriks, config);
            if (cekTunggal == null) {
                tidakTerjadwal.add(new TidakTerjadwal(
                        k.idDelivery(), k.idOrder(), AlasanTidakTerjadwal.SLOT_TIDAK_TERPENUHI,
                        "Perkiraan tiba tercepat melewati batas akhir slot pengiriman"));
                continue;
            }

            siapDijadwalkan.add(kt);
        }

        // 2. Urutkan kandidat menurut sektor (sektor dengan deadline paling mendesak dulu), lalu deadline & jarak
        List<KandidatTerhitung> kandidatTerurutSektor = urutkanUntukPenyisipan(siapDijadwalkan);

        // 3. Penyisipan per gelombang (kurir idle paralel lebih dulu, baru gelombang berurutan) + 2-opt & antar-trip
        Instant[] kurirSiapBerangkatPada = new Instant[jumlahKurir];
        for (int c = 0; c < jumlahKurir; c++) {
            kurirSiapBerangkatPada[c] = berangkatTerawalGelombang1;
        }

        List<TripTerbuka> semuaTripTerbuka = new ArrayList<>();
        List<KandidatTerhitung> sisaKandidat = new ArrayList<>(kandidatTerurutSektor);
        int gelombang = 1;

        while (!sisaKandidat.isEmpty()) {
            List<TripTerbuka> tripTerbuka = new ArrayList<>(jumlahKurir);
            boolean[] kurirDipakaiGelombangIni = new boolean[jumlahKurir];
            List<KandidatTerhitung> ditundaGelombangBerikutnya = new ArrayList<>();

            sisipkanKandidatKeGelombang(
                    sisaKandidat, tripTerbuka, kurirSiapBerangkatPada, kurirDipakaiGelombangIni,
                    gelombang, matriks, config, tidakTerjadwal, ditundaGelombangBerikutnya);

            if (tripTerbuka.isEmpty()) {
                // Pengaman anti-loop: jika tak satu pun tertampung pada gelombang ini
                for (KandidatTerhitung gagal : ditundaGelombangBerikutnya) {
                    tidakTerjadwal.add(new TidakTerjadwal(
                            gagal.kandidat().idDelivery(),
                            gagal.kandidat().idOrder(),
                            AlasanTidakTerjadwal.SLOT_TIDAK_TERPENUHI,
                            "Tidak ada jadwal kurir yang memenuhi kendala pengiriman"));
                }
                break;
            }

            // Perbaikan intra-trip 2-opt dan perbaikan antar-trip (merge, relocate, swap) pada gelombang ini
            for (TripTerbuka t : tripTerbuka) {
                optimasi2Opt(t, matriks, config);
            }
            boolean berubah = perbaikiAntarTripDalamGelombang(tripTerbuka, matriks, config);

            // Jika perbaikan membebaskan kurir idle atau ruang rantai dingin sementara masih ada kandidat ditunda, coba lagi di gelombang ini
            if (berubah && !ditundaGelombangBerikutnya.isEmpty()) {
                sinkronkanStatusKurirGelombang(tripTerbuka, kurirDipakaiGelombangIni);
                List<KandidatTerhitung> cobaUlang = new ArrayList<>(ditundaGelombangBerikutnya);
                ditundaGelombangBerikutnya.clear();
                sisipkanKandidatKeGelombang(
                        cobaUlang, tripTerbuka, kurirSiapBerangkatPada, kurirDipakaiGelombangIni,
                        gelombang, matriks, config, tidakTerjadwal, ditundaGelombangBerikutnya);
                for (TripTerbuka t : tripTerbuka) {
                    optimasi2Opt(t, matriks, config);
                }
                perbaikiAntarTripDalamGelombang(tripTerbuka, matriks, config);
            }

            tripTerbuka.sort(Comparator.comparingInt(t -> t.nomorKurir));
            for (TripTerbuka t : tripTerbuka) {
                semuaTripTerbuka.add(t);
                Instant dasarBerikutnya = t.evaluasi.pulangPerkiraan().isAfter(berangkatTerawalGelombang1)
                        ? t.evaluasi.pulangPerkiraan()
                        : berangkatTerawalGelombang1;
                kurirSiapBerangkatPada[t.nomorKurir - 1] = dasarBerikutnya
                        .plus(Duration.ofMinutes(Math.max(0, config.queueDelayMinutes())));
            }

            sisaKandidat = ditundaGelombangBerikutnya;
            gelombang++;
        }

        // 4. Perbaikan lintas gelombang (bila ada >= 2 gelombang) dan promosi ke kurir idle gelombang lebih awal bila memungkinkan
        if (semuaTripTerbuka.size() >= 2 && adaLebihDariSatuGelombang(semuaTripTerbuka)) {
            perbaikiLintasGelombang(semuaTripTerbuka, berangkatTerawalGelombang1, jumlahKurir, matriks, config);
        }

        semuaTripTerbuka.sort(Comparator
                .comparingInt((TripTerbuka t) -> t.gelombang)
                .thenComparingInt(t -> t.nomorKurir));

        // 5. Bangun penjelasan keputusan paralel/berurutan dan diagnostik pasangan trip berdekatan (read-only, tidak mengubah rencana)
        tambahkanPenjelasanPenjadwalan(semuaTripTerbuka, jumlahKurir, peringatan);
        List<DiagnostikTidakDigabung> alasanTidakDigabung = diagnosisPasanganTidakDigabung(
                semuaTripTerbuka, matriks, config);
        for (DiagnostikTidakDigabung diag : alasanTidakDigabung) {
            TripTerbuka a = semuaTripTerbuka.get(diag.indeksTripA());
            TripTerbuka b = semuaTripTerbuka.get(diag.indeksTripB());
            peringatan.add("Trip " + labelTrip(a) + " & " + labelTrip(b)
                    + " tidak digabung [" + diag.kode().name() + "]: " + diag.pesan());
        }

        List<TripRencana> semuaTrips = new ArrayList<>(semuaTripTerbuka.size());
        for (TripTerbuka t : semuaTripTerbuka) {
            semuaTrips.add(bangunTripRencana(t, matriks, sumberRute));
        }

        RingkasanRencana ringkasan = bangunRingkasan(semuaTrips);
        return new HasilRencana(
                List.copyOf(semuaTrips),
                List.copyOf(tidakTerjadwal),
                Collections.unmodifiableMap(prioritasPerDelivery),
                List.copyOf(peringatan),
                ringkasan,
                List.copyOf(alasanTidakDigabung)
        );
    }

    private static List<KandidatTerhitung> urutkanUntukPenyisipan(List<KandidatTerhitung> siapDijadwalkan) {
        if (siapDijadwalkan.size() <= 1) {
            return List.copyOf(siapDijadwalkan);
        }
        Map<Integer, Instant> deadlineTerawalPerSektor = new HashMap<>();
        for (KandidatTerhitung kt : siapDijadwalkan) {
            deadlineTerawalPerSektor.merge(kt.sektor(), kt.deadlineEfektif(),
                    (a, b) -> a.isBefore(b) ? a : b);
        }

        List<KandidatTerhitung> terurut = new ArrayList<>(siapDijadwalkan);
        terurut.sort(Comparator
                .comparing((KandidatTerhitung kt) -> deadlineTerawalPerSektor.get(kt.sektor()))
                .thenComparingInt(KandidatTerhitung::sektor)
                .thenComparing(KandidatTerhitung::deadlineEfektif)
                .thenComparingDouble(KandidatTerhitung::jarakDariTokoKm)
                .thenComparing(KandidatTerhitung::createdAtEfektif)
                .thenComparing(kt -> kt.kandidat().idDelivery().toString()));
        return terurut;
    }

    private static void sisipkanKandidatKeGelombang(
            List<KandidatTerhitung> kandidatList,
            List<TripTerbuka> tripTerbuka,
            Instant[] kurirSiapBerangkatPada,
            boolean[] kurirDipakaiGelombangIni,
            int gelombang,
            TableHasil matriks,
            Konfigurasi config,
            List<TidakTerjadwal> tidakTerjadwal,
            List<KandidatTerhitung> ditundaGelombangBerikutnya
    ) {
        for (KandidatTerhitung kt : kandidatList) {
            List<TripTerbuka> tripSearah = tripTerbuka.stream()
                    .filter(t -> searahDenganTrip(kt, t, config))
                    .toList();

            PilihanSisipan sisipanSearah = cariSisipanTerbaik(tripSearah, kt, matriks, config);
            PilihanSisipan sisipanSemua = cariSisipanTerbaik(tripTerbuka, kt, matriks, config);

            // Pilih kurir idle (belum dipakai di gelombang ini) sebelum membuka gelombang berurutan
            int kurirKosongIdx = pilihKurirTercepatBelumDipakai(kurirSiapBerangkatPada, kurirDipakaiGelombangIni);
            EvaluasiTrip evalTripBaru = null;
            if (kurirKosongIdx >= 0) {
                evalTripBaru = evaluasiUrutan(
                        List.of(kt), kurirSiapBerangkatPada[kurirKosongIdx], matriks, config);
            }

            if (sisipanSearah != null) {
                // Hindari memecah sektor yang sama ke banyak trip selama kendala terpenuhi,
                // kecuali membuka trip baru secara ketat menurunkan total km.
                if (evalTripBaru != null
                        && evalTripBaru.totalJarakKm().doubleValue() < sisipanSearah.deltaJarakKm() - EPSILON_KM) {
                    kurirDipakaiGelombangIni[kurirKosongIdx] = true;
                    tripTerbuka.add(new TripTerbuka(
                            kurirKosongIdx + 1,
                            gelombang,
                            kurirSiapBerangkatPada[kurirKosongIdx],
                            List.of(kt),
                            evalTripBaru
                    ));
                } else {
                    sisipanSearah.trip().stops.add(sisipanSearah.posisi(), kt);
                    sisipanSearah.trip().evaluasi = sisipanSearah.evaluasiBaru();
                }
                continue;
            }

            // Tidak ada trip searah yang dapat menerima kandidat ini (belum ada trip di sektor ini atau kendala penuh)
            boolean pilihTripBaru = false;
            if (evalTripBaru != null) {
                if (sisipanSemua == null) {
                    pilihTripBaru = true;
                } else if (evalTripBaru.totalJarakKm().doubleValue() <= sisipanSemua.deltaJarakKm() + EPSILON_KM) {
                    pilihTripBaru = true;
                } else if (lebihDekatKeTokoDaripadaKeTrip(kt, sisipanSemua.trip(), matriks)) {
                    pilihTripBaru = true;
                } else if (!searahDenganTrip(kt, sisipanSemua.trip(), config)) {
                    // Arah/sektor berbeda dan masih ada kurir idle -> jalankan paralel agar sektor berbeda tidak dicampur
                    pilihTripBaru = true;
                }
            }

            if (pilihTripBaru) {
                kurirDipakaiGelombangIni[kurirKosongIdx] = true;
                tripTerbuka.add(new TripTerbuka(
                        kurirKosongIdx + 1,
                        gelombang,
                        kurirSiapBerangkatPada[kurirKosongIdx],
                        List.of(kt),
                        evalTripBaru
                ));
            } else if (sisipanSemua != null) {
                sisipanSemua.trip().stops.add(sisipanSemua.posisi(), kt);
                sisipanSemua.trip().evaluasi = sisipanSemua.evaluasiBaru();
            } else if (kurirKosongIdx >= 0) {
                tidakTerjadwal.add(new TidakTerjadwal(
                        kt.kandidat().idDelivery(),
                        kt.kandidat().idOrder(),
                        AlasanTidakTerjadwal.SLOT_TIDAK_TERPENUHI,
                        "Tidak dapat memenuhi batas akhir slot pengiriman pada gelombang keberangkatan ke-" + gelombang));
            } else {
                ditundaGelombangBerikutnya.add(kt);
            }
        }
    }

    private static void sinkronkanStatusKurirGelombang(
            List<TripTerbuka> tripTerbuka,
            boolean[] kurirDipakaiGelombangIni
    ) {
        for (int i = 0; i < kurirDipakaiGelombangIni.length; i++) {
            kurirDipakaiGelombangIni[i] = false;
        }
        for (TripTerbuka t : tripTerbuka) {
            int idx = t.nomorKurir - 1;
            if (idx >= 0 && idx < kurirDipakaiGelombangIni.length) {
                kurirDipakaiGelombangIni[idx] = true;
            }
        }
    }

    private static boolean searahDenganTrip(
            KandidatTerhitung kandidat,
            TripTerbuka trip,
            Konfigurasi config
    ) {
        if (trip.stops.isEmpty()) {
            return false;
        }
        for (KandidatTerhitung s : trip.stops) {
            if (s.sektor() == kandidat.sektor()) {
                return true;
            }
        }
        double batasSudut = 180.0 / config.sectorCountEfektif();
        double bearingTrip = rataRataBearing(trip.stops);
        return selisihSudutDerajat(kandidat.bearingDerajat(), bearingTrip) <= batasSudut + EPSILON_DEG;
    }

    private static double rataRataBearing(List<KandidatTerhitung> stops) {
        if (stops.isEmpty()) {
            return 0.0;
        }
        double sumSin = 0.0;
        double sumCos = 0.0;
        for (KandidatTerhitung s : stops) {
            double rad = Math.toRadians(s.bearingDerajat());
            sumSin += Math.sin(rad);
            sumCos += Math.cos(rad);
        }
        if (Math.abs(sumSin) < 1e-12 && Math.abs(sumCos) < 1e-12) {
            return stops.get(0).bearingDerajat();
        }
        double deg = Math.toDegrees(Math.atan2(sumSin, sumCos));
        double normalized = (deg + 360.0) % 360.0;
        return normalized >= 360.0 ? 0.0 : normalized;
    }

    /**
     * Perbaikan antar-trip (merge, relocate, swap) pada trip dalam satu gelombang.
     * Diterima hanya bila seluruh kendala terpenuhi dan total km turun secara ketat.
     */
    private static boolean perbaikiAntarTripDalamGelombang(
            List<TripTerbuka> trips,
            TableHasil matriks,
            Konfigurasi config
    ) {
        int maxIterasi = config.improveIterationsEfektif();
        if (trips.size() < 2 || maxIterasi == 0) {
            return false;
        }

        boolean pernahBerubah = false;
        for (int iter = 0; iter < maxIterasi && trips.size() >= 2; iter++) {
            LangkahPerbaikan terbaik = cariLangkahPerbaikanTerbaik(trips, matriks, config);
            if (terbaik == null) {
                break;
            }

            pernahBerubah = true;
            if (terbaik.jenis() == JenisPerbaikan.MERGE) {
                TripTerbuka tripA = trips.get(terbaik.idxA());
                TripTerbuka tripB = trips.get(terbaik.idxB());
                if (tripB.earliestDeparture.isBefore(tripA.earliestDeparture)) {
                    tripA.earliestDeparture = tripB.earliestDeparture;
                    tripA.nomorKurir = Math.min(tripA.nomorKurir, tripB.nomorKurir);
                }
                tripA.stops.clear();
                tripA.stops.addAll(terbaik.stopsBaruA());
                tripA.evaluasi = terbaik.evalBaruA();
                trips.remove(terbaik.idxB());
                optimasi2Opt(tripA, matriks, config);
            } else if (terbaik.jenis() == JenisPerbaikan.RELOCATE) {
                TripTerbuka sumber = trips.get(terbaik.idxA());
                TripTerbuka tujuan = trips.get(terbaik.idxB());
                tujuan.stops.clear();
                tujuan.stops.addAll(terbaik.stopsBaruB());
                tujuan.evaluasi = terbaik.evalBaruB();
                if (terbaik.stopsBaruA().isEmpty()) {
                    trips.remove(terbaik.idxA());
                    optimasi2Opt(tujuan, matriks, config);
                } else {
                    sumber.stops.clear();
                    sumber.stops.addAll(terbaik.stopsBaruA());
                    sumber.evaluasi = terbaik.evalBaruA();
                    optimasi2Opt(sumber, matriks, config);
                    optimasi2Opt(tujuan, matriks, config);
                }
            } else {
                TripTerbuka tripA = trips.get(terbaik.idxA());
                TripTerbuka tripB = trips.get(terbaik.idxB());
                tripA.stops.clear();
                tripA.stops.addAll(terbaik.stopsBaruA());
                tripA.evaluasi = terbaik.evalBaruA();
                tripB.stops.clear();
                tripB.stops.addAll(terbaik.stopsBaruB());
                tripB.evaluasi = terbaik.evalBaruB();
                optimasi2Opt(tripA, matriks, config);
                optimasi2Opt(tripB, matriks, config);
            }
        }
        return pernahBerubah;
    }

    private static LangkahPerbaikan cariLangkahPerbaikanTerbaik(
            List<TripTerbuka> trips,
            TableHasil matriks,
            Konfigurasi config
    ) {
        LangkahPerbaikan terbaik = null;
        int n = trips.size();

        // 1. MERGE: gabungkan dua trip bila kendala terpenuhi dan total km turun
        for (int i = 0; i < n - 1; i++) {
            TripTerbuka a = trips.get(i);
            for (int j = i + 1; j < n; j++) {
                TripTerbuka b = trips.get(j);
                if (a.stops.size() + b.stops.size() > config.maxStopsPerTrip()) {
                    continue;
                }
                Instant depGabungan = a.earliestDeparture.isBefore(b.earliestDeparture)
                        ? a.earliestDeparture : b.earliestDeparture;
                UrutanDenganEvaluasi gabungan = bangunUrutanGabunganTerbaik(
                        a.stops, b.stops, depGabungan, matriks, config);
                if (gabungan == null) {
                    continue;
                }
                double kmLama = a.evaluasi.totalJarakKm().doubleValue()
                        + b.evaluasi.totalJarakKm().doubleValue();
                double hemat = kmLama - gabungan.evaluasi().totalJarakKm().doubleValue();
                if (hemat > EPSILON_KM) {
                    LangkahPerbaikan kandidat = new LangkahPerbaikan(
                            JenisPerbaikan.MERGE, hemat, i, j,
                            gabungan.stops(), gabungan.evaluasi(), List.of(), null);
                    if (langkahLebihBaik(terbaik, kandidat)) {
                        terbaik = kandidat;
                    }
                }
            }
        }

        // 2. RELOCATE: pindahkan 1 stop dari trip i ke posisi terbaik pada trip j
        for (int i = 0; i < n; i++) {
            TripTerbuka sumber = trips.get(i);
            for (int j = 0; j < n; j++) {
                if (i == j) {
                    continue;
                }
                TripTerbuka tujuan = trips.get(j);
                if (tujuan.stops.size() >= config.maxStopsPerTrip()) {
                    continue;
                }
                double kmLama = sumber.evaluasi.totalJarakKm().doubleValue()
                        + tujuan.evaluasi.totalJarakKm().doubleValue();

                for (int a = 0; a < sumber.stops.size(); a++) {
                    KandidatTerhitung dipindah = sumber.stops.get(a);
                    List<KandidatTerhitung> sisaSumber = new ArrayList<>(sumber.stops.size() - 1);
                    for (int idx = 0; idx < sumber.stops.size(); idx++) {
                        if (idx != a) {
                            sisaSumber.add(sumber.stops.get(idx));
                        }
                    }

                    EvaluasiTrip evalSumber = null;
                    double kmSumberBaru = 0.0;
                    if (!sisaSumber.isEmpty()) {
                        evalSumber = evaluasiUrutan(sisaSumber, sumber.earliestDeparture, matriks, config);
                        if (evalSumber == null) {
                            continue;
                        }
                        kmSumberBaru = evalSumber.totalJarakKm().doubleValue();
                    }

                    UrutanDenganEvaluasi sisipanTujuan = sisipkanDiPosisiTerbaik(
                            tujuan.stops, dipindah, tujuan.earliestDeparture, matriks, config);
                    if (sisipanTujuan == null) {
                        continue;
                    }
                    double kmBaru = kmSumberBaru + sisipanTujuan.evaluasi().totalJarakKm().doubleValue();
                    double hemat = kmLama - kmBaru;
                    if (hemat > EPSILON_KM) {
                        LangkahPerbaikan kandidat = new LangkahPerbaikan(
                                JenisPerbaikan.RELOCATE, hemat, i, j,
                                sisaSumber, evalSumber, sisipanTujuan.stops(), sisipanTujuan.evaluasi());
                        if (langkahLebihBaik(terbaik, kandidat)) {
                            terbaik = kandidat;
                        }
                    }
                }
            }
        }

        // 3. SWAP: tukar 1 stop dari trip i dengan 1 stop dari trip j
        for (int i = 0; i < n - 1; i++) {
            TripTerbuka tripA = trips.get(i);
            for (int j = i + 1; j < n; j++) {
                TripTerbuka tripB = trips.get(j);
                double kmLama = tripA.evaluasi.totalJarakKm().doubleValue()
                        + tripB.evaluasi.totalJarakKm().doubleValue();

                for (int a = 0; a < tripA.stops.size(); a++) {
                    KandidatTerhitung stopA = tripA.stops.get(a);
                    List<KandidatTerhitung> tanpaA = salinTanpaIndeks(tripA.stops, a);

                    for (int b = 0; b < tripB.stops.size(); b++) {
                        KandidatTerhitung stopB = tripB.stops.get(b);
                        List<KandidatTerhitung> tanpaB = salinTanpaIndeks(tripB.stops, b);

                        UrutanDenganEvaluasi baruA = sisipkanDiPosisiTerbaik(
                                tanpaA, stopB, tripA.earliestDeparture, matriks, config);
                        if (baruA == null) {
                            continue;
                        }
                        UrutanDenganEvaluasi baruB = sisipkanDiPosisiTerbaik(
                                tanpaB, stopA, tripB.earliestDeparture, matriks, config);
                        if (baruB == null) {
                            continue;
                        }

                        double kmBaru = baruA.evaluasi().totalJarakKm().doubleValue()
                                + baruB.evaluasi().totalJarakKm().doubleValue();
                        double hemat = kmLama - kmBaru;
                        if (hemat > EPSILON_KM) {
                            LangkahPerbaikan kandidat = new LangkahPerbaikan(
                                    JenisPerbaikan.SWAP, hemat, i, j,
                                    baruA.stops(), baruA.evaluasi(), baruB.stops(), baruB.evaluasi());
                            if (langkahLebihBaik(terbaik, kandidat)) {
                                terbaik = kandidat;
                            }
                        }
                    }
                }
            }
        }

        return terbaik;
    }

    private static boolean langkahLebihBaik(LangkahPerbaikan terbaikSaatIni, LangkahPerbaikan kandidat) {
        if (terbaikSaatIni == null) {
            return true;
        }
        if (kandidat.penghematanKm() > terbaikSaatIni.penghematanKm() + EPSILON_KM) {
            return true;
        }
        if (Math.abs(kandidat.penghematanKm() - terbaikSaatIni.penghematanKm()) <= EPSILON_KM) {
            return kandidat.jenis().ordinal() < terbaikSaatIni.jenis().ordinal();
        }
        return false;
    }

    /**
     * Perbaikan lintas gelombang: mencoba merge, relocate, swap antar trip lintas gelombang
     * serta mempromosikan trip gelombang berikutnya ke kurir idle di gelombang lebih awal bila memungkinkan.
     * Setiap langkah diverifikasi ulang jadwal gelombang hilir agar seluruh kendala tetap terpenuhi.
     */
    private static void perbaikiLintasGelombang(
            List<TripTerbuka> semuaTrips,
            Instant berangkatGelombang1,
            int jumlahKurir,
            TableHasil matriks,
            Konfigurasi config
    ) {
        int maxIterasi = config.improveIterationsEfektif();
        if (maxIterasi == 0 || semuaTrips.size() < 2) {
            return;
        }

        for (int iter = 0; iter < maxIterasi && semuaTrips.size() >= 2; iter++) {
            double totalKmSekarang = totalKmSemua(semuaTrips);
            List<TripTerbuka> snapshotTerbaik = null;
            double kmTerbaik = totalKmSekarang;
            int n = semuaTrips.size();

            // 1. Cross-wave MERGE
            for (int i = 0; i < n - 1; i++) {
                TripTerbuka a = semuaTrips.get(i);
                for (int j = i + 1; j < n; j++) {
                    TripTerbuka b = semuaTrips.get(j);
                    if (a.gelombang == b.gelombang || a.stops.size() + b.stops.size() > config.maxStopsPerTrip()) {
                        continue;
                    }
                    Instant depAwal = a.earliestDeparture.isBefore(b.earliestDeparture)
                            ? a.earliestDeparture : b.earliestDeparture;
                    UrutanDenganEvaluasi gabungan = bangunUrutanGabunganTerbaik(
                            a.stops, b.stops, depAwal, matriks, config);
                    if (gabungan == null) {
                        continue;
                    }
                    List<TripTerbuka> uji = klonTrips(semuaTrips);
                    uji.get(i).stops.clear();
                    uji.get(i).stops.addAll(gabungan.stops());
                    uji.remove(j);
                    promosikanKeKurirIdleBilaBisa(uji, jumlahKurir);
                    if (revalidasiJadwalLintasGelombang(uji, berangkatGelombang1, matriks, config)) {
                        double kmUji = totalKmSemua(uji);
                        if (kmUji < kmTerbaik - EPSILON_KM) {
                            kmTerbaik = kmUji;
                            snapshotTerbaik = uji;
                        }
                    }
                }
            }

            // 2. Cross-wave RELOCATE
            for (int i = 0; i < n; i++) {
                TripTerbuka sumber = semuaTrips.get(i);
                for (int j = 0; j < n; j++) {
                    if (i == j) {
                        continue;
                    }
                    TripTerbuka tujuan = semuaTrips.get(j);
                    if (sumber.gelombang == tujuan.gelombang || tujuan.stops.size() >= config.maxStopsPerTrip()) {
                        continue;
                    }
                    for (int a = 0; a < sumber.stops.size(); a++) {
                        KandidatTerhitung dipindah = sumber.stops.get(a);
                        List<KandidatTerhitung> sisaSumber = salinTanpaIndeks(sumber.stops, a);
                        UrutanDenganEvaluasi sisipanTujuan = sisipkanDiPosisiTerbaik(
                                tujuan.stops, dipindah, tujuan.earliestDeparture, matriks, config);
                        if (sisipanTujuan == null) {
                            continue;
                        }
                        List<TripTerbuka> uji = klonTrips(semuaTrips);
                        uji.get(j).stops.clear();
                        uji.get(j).stops.addAll(sisipanTujuan.stops());
                        if (sisaSumber.isEmpty()) {
                            uji.remove(i);
                            promosikanKeKurirIdleBilaBisa(uji, jumlahKurir);
                        } else {
                            uji.get(i).stops.clear();
                            uji.get(i).stops.addAll(sisaSumber);
                        }
                        if (revalidasiJadwalLintasGelombang(uji, berangkatGelombang1, matriks, config)) {
                            double kmUji = totalKmSemua(uji);
                            if (kmUji < kmTerbaik - EPSILON_KM) {
                                kmTerbaik = kmUji;
                                snapshotTerbaik = uji;
                            }
                        }
                    }
                }
            }

            // 3. Cross-wave SWAP
            for (int i = 0; i < n - 1; i++) {
                TripTerbuka tripA = semuaTrips.get(i);
                for (int j = i + 1; j < n; j++) {
                    TripTerbuka tripB = semuaTrips.get(j);
                    if (tripA.gelombang == tripB.gelombang) {
                        continue;
                    }
                    for (int a = 0; a < tripA.stops.size(); a++) {
                        KandidatTerhitung stopA = tripA.stops.get(a);
                        List<KandidatTerhitung> tanpaA = salinTanpaIndeks(tripA.stops, a);
                        for (int b = 0; b < tripB.stops.size(); b++) {
                            KandidatTerhitung stopB = tripB.stops.get(b);
                            List<KandidatTerhitung> tanpaB = salinTanpaIndeks(tripB.stops, b);

                            UrutanDenganEvaluasi baruA = sisipkanDiPosisiTerbaik(
                                    tanpaA, stopB, tripA.earliestDeparture, matriks, config);
                            if (baruA == null) {
                                continue;
                            }
                            UrutanDenganEvaluasi baruB = sisipkanDiPosisiTerbaik(
                                    tanpaB, stopA, tripB.earliestDeparture, matriks, config);
                            if (baruB == null) {
                                continue;
                            }

                            List<TripTerbuka> uji = klonTrips(semuaTrips);
                            uji.get(i).stops.clear();
                            uji.get(i).stops.addAll(baruA.stops());
                            uji.get(j).stops.clear();
                            uji.get(j).stops.addAll(baruB.stops());
                            if (revalidasiJadwalLintasGelombang(uji, berangkatGelombang1, matriks, config)) {
                                double kmUji = totalKmSemua(uji);
                                if (kmUji < kmTerbaik - EPSILON_KM) {
                                    kmTerbaik = kmUji;
                                    snapshotTerbaik = uji;
                                }
                            }
                        }
                    }
                }
            }

            if (snapshotTerbaik == null) {
                break;
            }
            semuaTrips.clear();
            semuaTrips.addAll(snapshotTerbaik);
            for (TripTerbuka t : semuaTrips) {
                optimasi2Opt(t, matriks, config);
            }
            revalidasiJadwalLintasGelombang(semuaTrips, berangkatGelombang1, matriks, config);
        }
    }

    private static void promosikanKeKurirIdleBilaBisa(List<TripTerbuka> trips, int jumlahKurir) {
        Map<Integer, Set<Integer>> kurirPerGelombang = new HashMap<>();
        for (TripTerbuka t : trips) {
            kurirPerGelombang.computeIfAbsent(t.gelombang, g -> new HashSet<>()).add(t.nomorKurir);
        }
        trips.sort(Comparator.comparingInt((TripTerbuka t) -> t.gelombang).thenComparingInt(t -> t.nomorKurir));
        for (TripTerbuka t : trips) {
            if (t.gelombang <= 1) {
                continue;
            }
            for (int targetGel = 1; targetGel < t.gelombang; targetGel++) {
                Set<Integer> terpakai = kurirPerGelombang.computeIfAbsent(targetGel, g -> new HashSet<>());
                if (terpakai.size() < jumlahKurir) {
                    for (int k = 1; k <= jumlahKurir; k++) {
                        if (!terpakai.contains(k)) {
                            kurirPerGelombang.getOrDefault(t.gelombang, Set.of()).remove(t.nomorKurir);
                            t.gelombang = targetGel;
                            t.nomorKurir = k;
                            terpakai.add(k);
                            break;
                        }
                    }
                    break;
                }
            }
        }
    }

    private static boolean revalidasiJadwalLintasGelombang(
            List<TripTerbuka> trips,
            Instant berangkatGelombang1,
            TableHasil matriks,
            Konfigurasi config
    ) {
        trips.sort(Comparator.comparingInt((TripTerbuka t) -> t.gelombang).thenComparingInt(t -> t.nomorKurir));
        Map<Integer, Instant> siapPadaPerKurir = new HashMap<>();
        for (TripTerbuka t : trips) {
            Instant earliest = siapPadaPerKurir.getOrDefault(t.nomorKurir, berangkatGelombang1);
            if (earliest.isBefore(berangkatGelombang1)) {
                earliest = berangkatGelombang1;
            }
            EvaluasiTrip ev = evaluasiUrutan(t.stops, earliest, matriks, config);
            if (ev == null) {
                return false;
            }
            t.earliestDeparture = earliest;
            t.evaluasi = ev;
            Instant dasar = ev.pulangPerkiraan().isAfter(berangkatGelombang1)
                    ? ev.pulangPerkiraan() : berangkatGelombang1;
            siapPadaPerKurir.put(t.nomorKurir, dasar.plus(Duration.ofMinutes(Math.max(0, config.queueDelayMinutes()))));
        }
        return true;
    }

    private static List<TripTerbuka> klonTrips(List<TripTerbuka> asal) {
        List<TripTerbuka> salinan = new ArrayList<>(asal.size());
        for (TripTerbuka t : asal) {
            salinan.add(new TripTerbuka(t.nomorKurir, t.gelombang, t.earliestDeparture, t.stops, t.evaluasi));
        }
        return salinan;
    }

    private static double totalKmSemua(List<TripTerbuka> trips) {
        double sum = 0.0;
        for (TripTerbuka t : trips) {
            sum += t.evaluasi.totalJarakKm().doubleValue();
        }
        return sum;
    }

    private static boolean adaLebihDariSatuGelombang(List<TripTerbuka> trips) {
        for (TripTerbuka t : trips) {
            if (t.gelombang > 1) {
                return true;
            }
        }
        return false;
    }

    private static UrutanDenganEvaluasi bangunUrutanGabunganTerbaik(
            List<KandidatTerhitung> stopsA,
            List<KandidatTerhitung> stopsB,
            Instant earliestDeparture,
            TableHasil matriks,
            Konfigurasi config
    ) {
        List<List<KandidatTerhitung>> kandidatUrutan = new ArrayList<>();

        // 1. Gabungan langsung & kebalikan
        List<KandidatTerhitung> ab = new ArrayList<>(stopsA.size() + stopsB.size());
        ab.addAll(stopsA);
        ab.addAll(stopsB);
        kandidatUrutan.add(ab);

        List<KandidatTerhitung> ba = new ArrayList<>(stopsA.size() + stopsB.size());
        ba.addAll(stopsB);
        ba.addAll(stopsA);
        kandidatUrutan.add(ba);

        // 2. Penyisipan greedy stopsB ke dalam stopsA
        List<KandidatTerhitung> greedyAB = sisipkanBerurutan(stopsA, stopsB, earliestDeparture, matriks, config);
        if (greedyAB != null) {
            kandidatUrutan.add(greedyAB);
        }

        // 3. Penyisipan greedy stopsA ke dalam stopsB
        List<KandidatTerhitung> greedyBA = sisipkanBerurutan(stopsB, stopsA, earliestDeparture, matriks, config);
        if (greedyBA != null) {
            kandidatUrutan.add(greedyBA);
        }

        UrutanDenganEvaluasi terbaik = null;
        for (List<KandidatTerhitung> urut : kandidatUrutan) {
            EvaluasiTrip ev = evaluasiUrutan(urut, earliestDeparture, matriks, config);
            if (ev == null) {
                continue;
            }
            TripTerbuka tmp = new TripTerbuka(1, 1, earliestDeparture, urut, ev);
            optimasi2Opt(tmp, matriks, config);
            if (terbaik == null
                    || tmp.evaluasi.totalJarakKm().compareTo(terbaik.evaluasi().totalJarakKm()) < 0) {
                terbaik = new UrutanDenganEvaluasi(List.copyOf(tmp.stops), tmp.evaluasi);
            }
        }
        return terbaik;
    }

    private static List<KandidatTerhitung> sisipkanBerurutan(
            List<KandidatTerhitung> dasar,
            List<KandidatTerhitung> tambahan,
            Instant earliestDeparture,
            TableHasil matriks,
            Konfigurasi config
    ) {
        List<KandidatTerhitung> saatIni = new ArrayList<>(dasar);
        for (KandidatTerhitung kt : tambahan) {
            UrutanDenganEvaluasi hasil = sisipkanDiPosisiTerbaik(saatIni, kt, earliestDeparture, matriks, config);
            if (hasil == null) {
                return null;
            }
            saatIni = new ArrayList<>(hasil.stops());
        }
        return saatIni;
    }

    private static UrutanDenganEvaluasi sisipkanDiPosisiTerbaik(
            List<KandidatTerhitung> dasar,
            KandidatTerhitung sisipan,
            Instant earliestDeparture,
            TableHasil matriks,
            Konfigurasi config
    ) {
        UrutanDenganEvaluasi terbaik = null;
        for (int pos = 0; pos <= dasar.size(); pos++) {
            List<KandidatTerhitung> coba = new ArrayList<>(dasar.size() + 1);
            coba.addAll(dasar);
            coba.add(pos, sisipan);
            EvaluasiTrip ev = evaluasiUrutan(coba, earliestDeparture, matriks, config);
            if (ev == null) {
                continue;
            }
            if (terbaik == null
                    || ev.totalJarakKm().compareTo(terbaik.evaluasi().totalJarakKm()) < 0
                    || (ev.totalJarakKm().compareTo(terbaik.evaluasi().totalJarakKm()) == 0
                            && paparanMaksDariEvaluasi(ev) < paparanMaksDariEvaluasi(terbaik.evaluasi()))) {
                terbaik = new UrutanDenganEvaluasi(List.copyOf(coba), ev);
            }
        }
        return terbaik;
    }

    private static List<KandidatTerhitung> salinTanpaIndeks(List<KandidatTerhitung> list, int skipIdx) {
        List<KandidatTerhitung> res = new ArrayList<>(Math.max(0, list.size() - 1));
        for (int i = 0; i < list.size(); i++) {
            if (i != skipIdx) {
                res.add(list.get(i));
            }
        }
        return res;
    }

    private static void tambahkanPenjelasanPenjadwalan(
            List<TripTerbuka> trips,
            int jumlahKurir,
            Set<String> peringatan
    ) {
        Map<Integer, List<Integer>> kurirPerGelombang = new LinkedHashMap<>();
        for (TripTerbuka t : trips) {
            kurirPerGelombang.computeIfAbsent(t.gelombang, g -> new ArrayList<>()).add(t.nomorKurir);
        }

        for (Map.Entry<Integer, List<Integer>> entry : kurirPerGelombang.entrySet()) {
            int gel = entry.getKey();
            List<Integer> kurirList = entry.getValue();
            if (kurirList.size() >= 2) {
                String daftarKurir = kurirList.stream()
                        .map(k -> "Kurir " + k)
                        .reduce((a, b) -> a + ", " + b)
                        .orElse("");
                peringatan.add("Penjadwalan paralel: " + kurirList.size() + " kurir (" + daftarKurir
                        + ") berangkat bersamaan pada gelombang ke-" + gel
                        + " karena tersedia kurir menganggur.");
            }
            if (gel >= 2) {
                peringatan.add("Gelombang berurutan ke-" + gel + ": seluruh " + jumlahKurir
                        + " kurir sudah terpakai pada gelombang sebelumnya, sehingga sebagian pengiriman dijadwalkan menunggu kurir kembali.");
            }
        }
    }

    /**
     * Diagnostik murni untuk daftar trip RENCANA tersimpan (dipakai oleh GET /api/deliveries/trips
     * tanpa memanggil OSRM maupun mengubah database).
     */
    public static List<DiagnostikTripTersimpan> diagnosisTripTersimpan(
            List<TripTersimpanUntukDiagnostik> tripList,
            double roadDistanceFactor,
            Konfigurasi config
    ) {
        if (tripList == null || tripList.size() < 2 || config == null
                || config.mergeDiagnoseRadiusKmEfektif() <= 0.0) {
            return List.of();
        }

        List<RouteDistanceClient.TitikKoordinat> titik = new ArrayList<>();
        titik.add(new RouteDistanceClient.TitikKoordinat(config.storeLatitude(), config.storeLongitude()));

        List<TripTersimpanUntukDiagnostik> tripLayak = new ArrayList<>();
        List<List<Integer>> indeksStopPerTrip = new ArrayList<>();
        List<List<Kandidat>> stopsLayakPerTrip = new ArrayList<>();

        for (TripTersimpanUntukDiagnostik t : tripList) {
            if (t == null || t.idTrip() == null || t.stops() == null || t.stops().isEmpty()
                    || t.berangkatPerkiraan() == null) {
                continue;
            }
            List<Kandidat> stopsValid = new ArrayList<>();
            List<Integer> idxStops = new ArrayList<>();
            for (Kandidat s : t.stops()) {
                if (koordinatValid(s)) {
                    idxStops.add(titik.size());
                    titik.add(new RouteDistanceClient.TitikKoordinat(s.latitude(), s.longitude()));
                    stopsValid.add(s);
                }
            }
            if (!stopsValid.isEmpty()) {
                tripLayak.add(t);
                indeksStopPerTrip.add(idxStops);
                stopsLayakPerTrip.add(stopsValid);
            }
        }

        if (tripLayak.size() < 2) {
            return List.of();
        }

        double faktorJalan = Double.isFinite(roadDistanceFactor) && roadDistanceFactor > 0
                ? roadDistanceFactor : 1.3;
        TableHasil matriks = RouteDistanceClient.fallbackTableHaversine(titik, faktorJalan, config.avgSpeedKmh());
        int sectorCount = config.sectorCountEfektif();

        List<TripTerbuka> tripTerbuka = new ArrayList<>(tripLayak.size());
        for (int ti = 0; ti < tripLayak.size(); ti++) {
            TripTersimpanUntukDiagnostik src = tripLayak.get(ti);
            List<Kandidat> stops = stopsLayakPerTrip.get(ti);
            List<Integer> idxs = indeksStopPerTrip.get(ti);
            BigDecimal bebanKgTrip = safeNonNeg(src.bebanKg());
            BigDecimal bebanLiterTrip = safeNonNeg(src.bebanLiter());
            BigDecimal kgPerStop = stops.isEmpty()
                    ? BigDecimal.ZERO
                    : bebanKgTrip.divide(BigDecimal.valueOf(stops.size()), 4, RoundingMode.HALF_UP);
            BigDecimal literPerStop = stops.isEmpty()
                    ? BigDecimal.ZERO
                    : bebanLiterTrip.divide(BigDecimal.valueOf(stops.size()), 4, RoundingMode.HALF_UP);

            List<KandidatTerhitung> ktList = new ArrayList<>(stops.size());
            for (int si = 0; si < stops.size(); si++) {
                Kandidat raw = stops.get(si);
                int mIdx = idxs.get(si);
                BigDecimal beratStop = (raw.beratKg() != null && raw.beratKg().compareTo(BigDecimal.ZERO) > 0)
                        ? raw.beratKg() : kgPerStop;
                BigDecimal volStop = (raw.volumeLiter() != null && raw.volumeLiter().compareTo(BigDecimal.ZERO) > 0)
                        ? raw.volumeLiter() : literPerStop;
                Kandidat normalized = new Kandidat(
                        raw.idDelivery(), raw.idOrder(), raw.latitude(), raw.longitude(),
                        beratStop, volStop, raw.slotMulai(), raw.slotSelesai(),
                        raw.createdAt() != null ? raw.createdAt() : src.berangkatPerkiraan(),
                        raw.batchHampirKedaluwarsa(), raw.dataDimensiKosong());
                double bearing = hitungBearingDerajat(
                        config.storeLatitude(), config.storeLongitude(), raw.latitude(), raw.longitude());
                int sektor = hitungSektor(bearing, sectorCount);
                Instant created = normalized.createdAt();
                Instant deadline = hitungDeadlineEfektif(normalized, config, src.berangkatPerkiraan());
                ktList.add(new KandidatTerhitung(
                        normalized, mIdx, created, deadline, 0, bearing, sektor,
                        jarakMatriksKm(matriks, 0, mIdx).doubleValue()));
            }

            EvaluasiTrip ev = new EvaluasiTrip(
                    src.berangkatPerkiraan(),
                    src.berangkatPerkiraan(),
                    BigDecimal.valueOf(hitungTotalJarakUrutan(ktList, matriks)).setScale(2, RoundingMode.HALF_UP),
                    0,
                    bebanKgTrip.setScale(3, RoundingMode.HALF_UP),
                    bebanLiterTrip.setScale(3, RoundingMode.HALF_UP),
                    List.of(), List.of(), List.of()
            );
            tripTerbuka.add(new TripTerbuka(src.nomorKurir(), 1, src.berangkatPerkiraan(), ktList, ev));
        }

        List<DiagnostikTidakDigabung> rawDiag = diagnosisPasanganTidakDigabung(tripTerbuka, matriks, config);
        List<DiagnostikTripTersimpan> hasil = new ArrayList<>(rawDiag.size());
        for (DiagnostikTidakDigabung d : rawDiag) {
            hasil.add(new DiagnostikTripTersimpan(
                    tripLayak.get(d.indeksTripA()).idTrip(),
                    tripLayak.get(d.indeksTripB()).idTrip(),
                    d.kode(),
                    d.pesan()
            ));
        }
        return List.copyOf(hasil);
    }

    /**
     * Diagnostik penggabungan hipotetis (read-only) untuk setiap pasangan trip dengan jarak antar-stop
     * terdekat <= config.mergeDiagnoseRadiusKmEfektif(). Tidak pernah memodifikasi trip.
     */
    private static List<DiagnostikTidakDigabung> diagnosisPasanganTidakDigabung(
            List<TripTerbuka> trips,
            TableHasil matriks,
            Konfigurasi config
    ) {
        double radiusKm = config.mergeDiagnoseRadiusKmEfektif();
        if (trips.size() < 2 || radiusKm <= 0.0) {
            return List.of();
        }
        List<DiagnostikTidakDigabung> hasil = new ArrayList<>();
        for (int i = 0; i < trips.size() - 1; i++) {
            TripTerbuka a = trips.get(i);
            for (int j = i + 1; j < trips.size(); j++) {
                TripTerbuka b = trips.get(j);
                double jarakTerdekat = jarakAntarStopTerdekatKm(a, b, matriks);
                if (jarakTerdekat > radiusKm + EPSILON_KM) {
                    continue;
                }
                DiagnostikTidakDigabung diag = simulasiDiagnostikGabungan(i, a, j, b, matriks, config);
                if (diag != null) {
                    hasil.add(diag);
                }
            }
        }
        return hasil;
    }

    private static double jarakAntarStopTerdekatKm(TripTerbuka a, TripTerbuka b, TableHasil matriks) {
        if (a.stops.isEmpty() || b.stops.isEmpty()) {
            return Double.POSITIVE_INFINITY;
        }
        double minDist = Double.POSITIVE_INFINITY;
        for (KandidatTerhitung sa : a.stops) {
            for (KandidatTerhitung sb : b.stops) {
                double d = Math.min(
                        matriks.jarakKm()[sa.matrixIndex()][sb.matrixIndex()],
                        matriks.jarakKm()[sb.matrixIndex()][sa.matrixIndex()]);
                if (d < minDist) {
                    minDist = d;
                }
            }
        }
        return minDist;
    }

    private static DiagnostikTidakDigabung simulasiDiagnostikGabungan(
            int idxA,
            TripTerbuka tripA,
            int idxB,
            TripTerbuka tripB,
            TableHasil matriks,
            Konfigurasi config
    ) {
        // Pilih trip yang lebih besar sebagai basis, sisipkan semua stop trip yang lebih kecil
        boolean aLebihBesar;
        if (tripA.stops.size() != tripB.stops.size()) {
            aLebihBesar = tripA.stops.size() > tripB.stops.size();
        } else {
            Instant depA = tripA.evaluasi.berangkatPerkiraan();
            Instant depB = tripB.evaluasi.berangkatPerkiraan();
            aLebihBesar = !depB.isBefore(depA);
        }
        TripTerbuka tripBesar = aLebihBesar ? tripA : tripB;
        TripTerbuka tripKecil = aLebihBesar ? tripB : tripA;

        // 1. Kendala jumlah stop
        int totalStops = tripA.stops.size() + tripB.stops.size();
        if (totalStops > config.maxStopsPerTrip()) {
            return new DiagnostikTidakDigabung(
                    idxA, idxB, KodeAlasanTidakDigabung.MAKS_STOP,
                    "Digabung melebihi batas maksimal stop (" + totalStops + " > batas "
                            + config.maxStopsPerTrip() + " stop)");
        }

        // 2. Kendala kapasitas berat & volume
        double totalBerat = tripA.evaluasi.bebanKg().doubleValue() + tripB.evaluasi.bebanKg().doubleValue();
        if (totalBerat > config.maxWeightKg() + 1e-6) {
            return new DiagnostikTidakDigabung(
                    idxA, idxB, KodeAlasanTidakDigabung.KAPASITAS,
                    String.format(Locale.US,
                            "Digabung melebihi kapasitas berat motor (%.1f > batas %.1f kg)",
                            totalBerat, config.maxWeightKg()));
        }
        double totalVolume = tripA.evaluasi.bebanLiter().doubleValue() + tripB.evaluasi.bebanLiter().doubleValue();
        if (totalVolume > config.maxVolumeLiter() + 1e-6) {
            return new DiagnostikTidakDigabung(
                    idxA, idxB, KodeAlasanTidakDigabung.KAPASITAS,
                    String.format(Locale.US,
                            "Digabung melebihi kapasitas volume motor (%.1f > batas %.1f L)",
                            totalVolume, config.maxVolumeLiter()));
        }

        // 3. Simulasi penyisipan tiap stop tripKecil ke tripBesar memakai logika penyisipan yang sama
        Instant depTerawal = tripA.evaluasi.berangkatPerkiraan().isBefore(tripB.evaluasi.berangkatPerkiraan())
                ? tripA.evaluasi.berangkatPerkiraan() : tripB.evaluasi.berangkatPerkiraan();
        Instant earliestBase = tripA.earliestDeparture.isBefore(tripB.earliestDeparture)
                ? tripA.earliestDeparture : tripB.earliestDeparture;
        Instant baseDeparture = depTerawal;

        List<KandidatTerhitung> basis = new ArrayList<>(tripBesar.stops);
        for (KandidatTerhitung stopDisisipkan : tripKecil.stops) {
            UrutanDenganEvaluasi layak = sisipkanDiPosisiTerbaik(
                    basis, stopDisisipkan, earliestBase, matriks, config);
            if (layak != null) {
                basis = new ArrayList<>(layak.stops());
                continue;
            }
            // Kendala PERTAMA ditemukan pada penyisipan stopDisisipkan
            return diagnosisKendalaPenyisipanStop(
                    idxA, idxB, basis, stopDisisipkan, baseDeparture, earliestBase, matriks, config);
        }
        return null;
    }

    private static DiagnostikTidakDigabung diagnosisKendalaPenyisipanStop(
            int idxA,
            int idxB,
            List<KandidatTerhitung> basis,
            KandidatTerhitung stopDisisipkan,
            Instant berangkatAcuan,
            Instant earliestBase,
            TableHasil matriks,
            Konfigurasi config
    ) {
        // Evaluasi semua posisi penyisipan untuk mencari pelanggaran rantai dingin vs slot/penundaan
        int minPaparanSemuaPosisi = Integer.MAX_VALUE;
        List<KandidatTerhitung> urutanLayakRantaiTerbaik = null;
        double kmLayakRantaiTerbaik = Double.POSITIVE_INFINITY;

        for (int pos = 0; pos <= basis.size(); pos++) {
            List<KandidatTerhitung> coba = new ArrayList<>(basis.size() + 1);
            coba.addAll(basis);
            coba.add(pos, stopDisisipkan);
            List<KandidatTerhitung> cobaTerbalik = new ArrayList<>(coba);
            Collections.reverse(cobaTerbalik);
            for (List<KandidatTerhitung> kandidatUrutan : List.of(coba, cobaTerbalik)) {
                int paparan = hitungPaparanMaksUrutan(kandidatUrutan, berangkatAcuan, matriks, config);
                if (paparan < minPaparanSemuaPosisi) {
                    minPaparanSemuaPosisi = paparan;
                }
                if (paparan <= config.maxColdChainMinutes()) {
                    double km = hitungTotalJarakUrutan(kandidatUrutan, matriks);
                    if (km < kmLayakRantaiTerbaik - EPSILON_KM
                            || (Math.abs(km - kmLayakRantaiTerbaik) <= EPSILON_KM
                                    && urutanLayakRantaiTerbaik != null
                                    && paparan < hitungPaparanMaksUrutan(
                                            urutanLayakRantaiTerbaik, berangkatAcuan, matriks, config))) {
                        kmLayakRantaiTerbaik = km;
                        urutanLayakRantaiTerbaik = kandidatUrutan;
                    }
                }
            }
        }

        // Cek juga kebalikan urutan terpendek agar angka paparan rantai dingin akurat
        if (urutanLayakRantaiTerbaik == null) {
            List<KandidatTerhitung> urutanTerpendek = bangunUrutanTerpendekTanpaBatasWaktu(
                    basis, List.of(stopDisisipkan), matriks);
            List<KandidatTerhitung> urutanTerbalik = new ArrayList<>(urutanTerpendek);
            Collections.reverse(urutanTerbalik);
            int paparanMin = Math.min(
                    minPaparanSemuaPosisi,
                    Math.min(
                            hitungPaparanMaksUrutan(urutanTerpendek, berangkatAcuan, matriks, config),
                            hitungPaparanMaksUrutan(urutanTerbalik, berangkatAcuan, matriks, config)
                    )
            );
            return new DiagnostikTidakDigabung(
                    idxA, idxB, KodeAlasanTidakDigabung.RANTAI_DINGIN,
                    "Digabung melanggar batas rantai dingin (paparan " + paparanMin
                            + " > batas " + config.maxColdChainMinutes() + " menit)");
        }

        // Rantai dingin terpenuhi -> pelanggaran disebabkan jendela slot atau toleransi penundaan
        ZoneId zone = config.zoneEfektif();
        List<Integer> offsets = hitungOffsetTibaMenit(urutanLayakRantaiTerbaik, berangkatAcuan, matriks, config);

        // Cari stop yang slotMulai-nya paling jauh setelah estimasi tiba jika berangkat pada berangkatAcuan
        int idxSlotTerjauh = -1;
        long selisihSebelumSlotMaks = 0L;
        Instant tibaTerlaluAwal = null;
        Instant berangkatDibutuhkan = berangkatAcuan;

        for (int i = 0; i < urutanLayakRantaiTerbaik.size(); i++) {
            Instant sm = urutanLayakRantaiTerbaik.get(i).kandidat().slotMulai();
            if (sm != null) {
                Instant tibaJikaBerangkatAcuan = berangkatAcuan.plus(Duration.ofMinutes(offsets.get(i)));
                if (tibaJikaBerangkatAcuan.isBefore(sm)) {
                    long selisih = Duration.between(tibaJikaBerangkatAcuan, sm).toMinutes();
                    if (selisih > selisihSebelumSlotMaks) {
                        selisihSebelumSlotMaks = selisih;
                        idxSlotTerjauh = i;
                        tibaTerlaluAwal = tibaJikaBerangkatAcuan;
                    }
                }
                Instant butuh = sm.minus(Duration.ofMinutes(offsets.get(i)));
                if (butuh.isAfter(berangkatDibutuhkan)) {
                    berangkatDibutuhkan = butuh;
                }
            }
        }

        if (idxSlotTerjauh >= 0 && selisihSebelumSlotMaks > 0) {
            KandidatTerhitung stopSlot = urutanLayakRantaiTerbaik.get(idxSlotTerjauh);
            Instant slotMulai = stopSlot.kandidat().slotMulai();

            // Cek apakah menunda keberangkatan ke berangkatDibutuhkan melanggar slotSelesai stop lain
            KandidatTerhitung stopLewatSlot = null;
            for (int i = 0; i < urutanLayakRantaiTerbaik.size(); i++) {
                Instant ss = urutanLayakRantaiTerbaik.get(i).kandidat().slotSelesai();
                if (ss != null) {
                    Instant tibaTertunda = berangkatDibutuhkan.plus(Duration.ofMinutes(offsets.get(i)));
                    if (tibaTertunda.isAfter(ss)) {
                        stopLewatSlot = urutanLayakRantaiTerbaik.get(i);
                        break;
                    }
                }
            }

            String label = labelOrder(stopSlot.kandidat());
            String jamSlot = formatJamWibTitik(slotMulai, zone);
            String jamBerangkat = formatJamWibTitik(berangkatAcuan, zone);
            String jamTibaAwal = formatJamWibTitik(tibaTerlaluAwal, zone);

            int toleransi = config.slotDelayToleranceMinutesEfektif();
            if (stopLewatSlot != null) {
                return new DiagnostikTidakDigabung(
                        idxA, idxB, KodeAlasanTidakDigabung.SLOT_BEDA_WAKTU,
                        label + " slot mulai " + jamSlot + ", trip lain berangkat " + jamBerangkat
                                + "; digabung berarti tiba " + jamTibaAwal + ", " + selisihSebelumSlotMaks
                                + " menit sebelum slot (menunda melewati batas slot "
                                + labelOrder(stopLewatSlot.kandidat()) + " pukul "
                                + formatJamWibTitik(stopLewatSlot.kandidat().slotSelesai(), zone) + ")");
            }

            if (toleransi > 0 && selisihSebelumSlotMaks > toleransi) {
                return new DiagnostikTidakDigabung(
                        idxA, idxB, KodeAlasanTidakDigabung.TUNDA_TERLALU_LAMA,
                        label + " slot mulai " + jamSlot + ", trip lain berangkat " + jamBerangkat
                                + "; digabung butuh tunda " + selisihSebelumSlotMaks
                                + " menit (melebihi toleransi " + toleransi + " menit, tiba awal "
                                + jamTibaAwal + ")");
            }

            return new DiagnostikTidakDigabung(
                    idxA, idxB, KodeAlasanTidakDigabung.SLOT_BEDA_WAKTU,
                    label + " slot mulai " + jamSlot + ", trip lain berangkat " + jamBerangkat
                            + "; digabung berarti tiba " + jamTibaAwal + ", " + selisihSebelumSlotMaks
                            + " menit sebelum slot");
        }

        // Kasus pelanggaran slotSelesai langsung (tanpa penundaan slotMulai)
        for (int i = 0; i < urutanLayakRantaiTerbaik.size(); i++) {
            KandidatTerhitung kt = urutanLayakRantaiTerbaik.get(i);
            Instant ss = kt.kandidat().slotSelesai();
            if (ss != null) {
                Instant tiba = earliestBase.plus(Duration.ofMinutes(offsets.get(i)));
                if (tiba.isAfter(ss)) {
                    long telat = Duration.between(ss, tiba).toMinutes();
                    return new DiagnostikTidakDigabung(
                            idxA, idxB, KodeAlasanTidakDigabung.SLOT_BEDA_WAKTU,
                            labelOrder(kt.kandidat()) + " batas akhir slot " + formatJamWibTitik(ss, zone)
                                    + ", digabung berarti tiba " + formatJamWibTitik(tiba, zone)
                                    + " (" + telat + " menit melewati slot)");
                }
            }
        }

        return new DiagnostikTidakDigabung(
                idxA, idxB, KodeAlasanTidakDigabung.SLOT_BEDA_WAKTU,
                "Jadwal slot waktu antar pengiriman tidak kompatibel untuk digabung");
    }

    private static List<Integer> hitungOffsetTibaMenit(
            List<KandidatTerhitung> urutan,
            Instant referensiBerangkat,
            TableHasil matriks,
            Konfigurasi config
    ) {
        if (urutan.isEmpty()) {
            return List.of();
        }
        int jamLokal = referensiBerangkat.atZone(config.zoneEfektif()).getHour();
        double faktor = config.faktorUntukJam(jamLokal);
        double kecepatanEfektif = EtaSpeedCalculator.kecepatanEfektif(
                jamLokal, faktor, config.avgSpeedKmh(), config.speedProfile());
        int stopMinutes = EtaSpeedCalculator.hitungMenitStop(config.stopMinutes(), faktor);

        List<Integer> menitRuas = new ArrayList<>(urutan.size());
        int prevIdx = 0;
        for (KandidatTerhitung kt : urutan) {
            BigDecimal km = jarakMatriksKm(matriks, prevIdx, kt.matrixIndex());
            menitRuas.add(EtaSpeedCalculator.hitungMenitPerjalanan(km, kecepatanEfektif));
            prevIdx = kt.matrixIndex();
        }
        return EtaSpeedCalculator
                .hitungEstimasiKumulatifDariBerangkat(referensiBerangkat, menitRuas, stopMinutes)
                .offsetTibaMenit();
    }

    private static String labelOrder(Kandidat k) {
        if (k.idOrder() != null) {
            String raw = k.idOrder().toString();
            return "Order #" + raw.substring(0, Math.min(8, raw.length()));
        }
        String raw = k.idDelivery() != null ? k.idDelivery().toString() : "unknown";
        return "Delivery #" + raw.substring(0, Math.min(8, raw.length()));
    }

    private static String formatJamWibTitik(Instant instant, ZoneId zone) {
        if (instant == null) {
            return "-";
        }
        return instant.atZone(zone).format(JAM_TITIK);
    }

    private static String labelTrip(TripTerbuka t) {
        return t.gelombang > 1
                ? "Kurir " + t.nomorKurir + " (gelombang " + t.gelombang + ")"
                : "Kurir " + t.nomorKurir;
    }

    private static List<KandidatTerhitung> bangunUrutanTerpendekTanpaBatasWaktu(
            List<KandidatTerhitung> stopsA,
            List<KandidatTerhitung> stopsB,
            TableHasil matriks
    ) {
        List<KandidatTerhitung> gabungan = new ArrayList<>(stopsA);
        for (KandidatTerhitung kt : stopsB) {
            int posTerbaik = 0;
            double kmTerbaik = Double.POSITIVE_INFINITY;
            for (int pos = 0; pos <= gabungan.size(); pos++) {
                List<KandidatTerhitung> coba = new ArrayList<>(gabungan.size() + 1);
                coba.addAll(gabungan);
                coba.add(pos, kt);
                double km = hitungTotalJarakUrutan(coba, matriks);
                if (km < kmTerbaik - EPSILON_KM) {
                    kmTerbaik = km;
                    posTerbaik = pos;
                }
            }
            gabungan.add(posTerbaik, kt);
        }

        // 2-opt sederhana berbasis jarak untuk estimasi paparan terendah yang realistis
        boolean membaik = true;
        int iter = 0;
        while (membaik && iter < MAX_2OPT_ITERATIONS) {
            membaik = false;
            iter++;
            double kmSaatIni = hitungTotalJarakUrutan(gabungan, matriks);
            outer:
            for (int i = 0; i < gabungan.size() - 1; i++) {
                for (int j = i + 1; j < gabungan.size(); j++) {
                    List<KandidatTerhitung> coba = new ArrayList<>(gabungan);
                    reverseSublist(coba, i, j);
                    double kmBaru = hitungTotalJarakUrutan(coba, matriks);
                    if (kmBaru < kmSaatIni - EPSILON_KM) {
                        gabungan = coba;
                        membaik = true;
                        break outer;
                    }
                }
            }
        }
        return gabungan;
    }

    private static double hitungTotalJarakUrutan(List<KandidatTerhitung> urutan, TableHasil matriks) {
        if (urutan.isEmpty()) {
            return 0.0;
        }
        double total = 0.0;
        int prev = 0;
        for (KandidatTerhitung kt : urutan) {
            total += jarakMatriksKm(matriks, prev, kt.matrixIndex()).doubleValue();
            prev = kt.matrixIndex();
        }
        total += jarakMatriksKm(matriks, prev, 0).doubleValue();
        return total;
    }

    private static int hitungPaparanMaksUrutan(
            List<KandidatTerhitung> urutan,
            Instant earliestDeparture,
            TableHasil matriks,
            Konfigurasi config
    ) {
        if (urutan.isEmpty()) {
            return 0;
        }
        int jamLokal = earliestDeparture.atZone(config.zoneEfektif()).getHour();
        double faktor = config.faktorUntukJam(jamLokal);
        double kecepatanEfektif = EtaSpeedCalculator.kecepatanEfektif(
                jamLokal, faktor, config.avgSpeedKmh(), config.speedProfile());
        int stopMinutes = EtaSpeedCalculator.hitungMenitStop(config.stopMinutes(), faktor);

        List<Integer> menitRuas = new ArrayList<>(urutan.size());
        int prevIdx = 0;
        for (KandidatTerhitung kt : urutan) {
            BigDecimal km = jarakMatriksKm(matriks, prevIdx, kt.matrixIndex());
            menitRuas.add(EtaSpeedCalculator.hitungMenitPerjalanan(km, kecepatanEfektif));
            prevIdx = kt.matrixIndex();
        }
        EtaSpeedCalculator.JadwalStopKumulatif jadwal = EtaSpeedCalculator
                .hitungEstimasiKumulatifDariBerangkat(earliestDeparture, menitRuas, stopMinutes);
        int maks = 0;
        for (int m : jadwal.offsetTibaMenit()) {
            if (m > maks) {
                maks = m;
            }
        }
        return maks;
    }

    private static Comparator<Kandidat> comparatorKandidat(Konfigurasi config, Instant now) {
        return Comparator
                .comparing((Kandidat k) -> hitungDeadlineEfektif(k, config, now))
                .thenComparing(k -> k.createdAt() != null ? k.createdAt() : now)
                .thenComparing(k -> k.idDelivery() != null ? k.idDelivery().toString() : "");
    }

    private static boolean koordinatValid(Kandidat k) {
        return k != null
                && k.latitude() != null && k.longitude() != null
                && Double.isFinite(k.latitude()) && Double.isFinite(k.longitude());
    }

    private static boolean lebihDekatKeTokoDaripadaKeTrip(
            KandidatTerhitung kandidat,
            TripTerbuka trip,
            TableHasil matriks
    ) {
        if (trip.stops.isEmpty()) {
            return false;
        }
        int kIdx = kandidat.matrixIndex();
        double jarakDariToko = matriks.jarakKm()[0][kIdx];
        double jarakMinKeTrip = Double.POSITIVE_INFINITY;
        for (KandidatTerhitung stop : trip.stops) {
            int sIdx = stop.matrixIndex();
            double d = Math.min(matriks.jarakKm()[sIdx][kIdx], matriks.jarakKm()[kIdx][sIdx]);
            if (d < jarakMinKeTrip) {
                jarakMinKeTrip = d;
            }
        }
        return jarakMinKeTrip > jarakDariToko + EPSILON_KM;
    }

    private static int pilihKurirTercepatBelumDipakai(Instant[] kurirSiapPada, boolean[] dipakai) {
        int bestIdx = -1;
        Instant bestTime = null;
        for (int i = 0; i < kurirSiapPada.length; i++) {
            if (dipakai[i]) {
                continue;
            }
            if (bestIdx == -1 || kurirSiapPada[i].isBefore(bestTime)) {
                bestIdx = i;
                bestTime = kurirSiapPada[i];
            }
        }
        return bestIdx;
    }

    private static PilihanSisipan cariSisipanTerbaik(
            List<TripTerbuka> tripTerbuka,
            KandidatTerhitung kandidat,
            TableHasil matriks,
            Konfigurasi config
    ) {
        PilihanSisipan terbaik = null;
        for (TripTerbuka trip : tripTerbuka) {
            if (trip.stops.size() >= config.maxStopsPerTrip()) {
                continue;
            }
            double jarakLama = trip.evaluasi.totalJarakKm().doubleValue();
            for (int pos = 0; pos <= trip.stops.size(); pos++) {
                List<KandidatTerhitung> coba = new ArrayList<>(trip.stops.size() + 1);
                coba.addAll(trip.stops);
                coba.add(pos, kandidat);

                EvaluasiTrip evalBaru = evaluasiUrutan(coba, trip.earliestDeparture, matriks, config);
                if (evalBaru == null) {
                    continue;
                }
                double delta = evalBaru.totalJarakKm().doubleValue() - jarakLama;
                if (lebihBaik(terbaik, trip, pos, delta, evalBaru)) {
                    terbaik = new PilihanSisipan(trip, pos, delta, evalBaru);
                }
            }
        }
        return terbaik;
    }

    private static boolean lebihBaik(
            PilihanSisipan terbaikSaatIni,
            TripTerbuka trip,
            int posisi,
            double delta,
            EvaluasiTrip evalBaru
    ) {
        if (terbaikSaatIni == null) {
            return true;
        }
        if (delta < terbaikSaatIni.deltaJarakKm() - EPSILON_KM) {
            return true;
        }
        if (Math.abs(delta - terbaikSaatIni.deltaJarakKm()) <= EPSILON_KM) {
            int cmpTotal = evalBaru.totalJarakKm().compareTo(terbaikSaatIni.evaluasiBaru().totalJarakKm());
            if (cmpTotal != 0) {
                return cmpTotal < 0;
            }
            int paparanBaru = paparanMaksDariEvaluasi(evalBaru);
            int paparanLama = paparanMaksDariEvaluasi(terbaikSaatIni.evaluasiBaru());
            if (paparanBaru != paparanLama) {
                return paparanBaru < paparanLama;
            }
            if (trip.nomorKurir != terbaikSaatIni.trip().nomorKurir) {
                return trip.nomorKurir < terbaikSaatIni.trip().nomorKurir;
            }
            return posisi < terbaikSaatIni.posisi();
        }
        return false;
    }

    private static int paparanMaksDariEvaluasi(EvaluasiTrip ev) {
        if (ev == null || ev.berangkatPerkiraan() == null || ev.estimasiTiba() == null || ev.estimasiTiba().isEmpty()) {
            return 0;
        }
        int maks = 0;
        for (Instant tiba : ev.estimasiTiba()) {
            int menit = (int) Math.max(0L, Duration.between(ev.berangkatPerkiraan(), tiba).toMinutes());
            if (menit > maks) {
                maks = menit;
            }
        }
        return maks;
    }

    /**
     * Mengevaluasi semua kendala keras (jumlah stop, kapasitas, rantai dingin, jendela slot dengan
     * penundaan keberangkatan) untuk satu urutan stop. Mengembalikan null bila tidak layak.
     */
    private static EvaluasiTrip evaluasiUrutan(
            List<KandidatTerhitung> urutan,
            Instant earliestDeparture,
            TableHasil matriks,
            Konfigurasi config
    ) {
        int m = urutan.size();
        if (m == 0 || m > config.maxStopsPerTrip()) {
            return null;
        }

        BigDecimal totalBerat = BigDecimal.ZERO;
        BigDecimal totalVolume = BigDecimal.ZERO;
        for (KandidatTerhitung kt : urutan) {
            totalBerat = totalBerat.add(safeNonNeg(kt.kandidat().beratKg()));
            totalVolume = totalVolume.add(safeNonNeg(kt.kandidat().volumeLiter()));
        }
        if (totalBerat.doubleValue() > config.maxWeightKg()
                || totalVolume.doubleValue() > config.maxVolumeLiter()) {
            return null;
        }

        int jamAwal = earliestDeparture.atZone(config.zoneEfektif()).getHour();
        EvaluasiTrip hasilAwal = evaluasiUrutanPadaJam(
                urutan, earliestDeparture, jamAwal, totalBerat, totalVolume, matriks, config);
        if (hasilAwal == null) {
            return null;
        }
        // Jika penundaan slotMulai memindahkan jam berangkat ke jam dengan profil kecepatan/kalibrasi berbeda, evaluasi ulang pada jam aktual
        int jamAktual = hasilAwal.berangkatPerkiraan().atZone(config.zoneEfektif()).getHour();
        if (jamAktual != jamAwal) {
            double vAwal = EtaSpeedCalculator.kecepatanEfektif(
                    jamAwal, config.faktorUntukJam(jamAwal), config.avgSpeedKmh(), config.speedProfile());
            double vAktual = EtaSpeedCalculator.kecepatanEfektif(
                    jamAktual, config.faktorUntukJam(jamAktual), config.avgSpeedKmh(), config.speedProfile());
            if (Math.abs(vAktual - vAwal) > 1e-6) {
                return evaluasiUrutanPadaJam(
                        urutan, earliestDeparture, jamAktual, totalBerat, totalVolume, matriks, config);
            }
        }
        return hasilAwal;
    }

    private static EvaluasiTrip evaluasiUrutanPadaJam(
            List<KandidatTerhitung> urutan,
            Instant earliestDeparture,
            int jamLokal,
            BigDecimal totalBerat,
            BigDecimal totalVolume,
            TableHasil matriks,
            Konfigurasi config
    ) {
        int m = urutan.size();
        double faktor = config.faktorUntukJam(jamLokal);
        double kecepatanEfektif = EtaSpeedCalculator.kecepatanEfektif(
                jamLokal, faktor, config.avgSpeedKmh(), config.speedProfile());
        int stopMinutes = EtaSpeedCalculator.hitungMenitStop(config.stopMinutes(), faktor);

        List<BigDecimal> jarakRuas = new ArrayList<>(m);
        List<Integer> menitRuas = new ArrayList<>(m);

        BigDecimal totalJarak = BigDecimal.ZERO;
        int prevIdx = 0; // Toko

        for (int i = 0; i < m; i++) {
            int curIdx = urutan.get(i).matrixIndex();
            BigDecimal km = jarakMatriksKm(matriks, prevIdx, curIdx);
            int menit = EtaSpeedCalculator.hitungMenitPerjalanan(km, kecepatanEfektif);

            jarakRuas.add(km);
            menitRuas.add(menit);
            totalJarak = totalJarak.add(km);
            prevIdx = curIdx;
        }

        // Hitung offset tiba kumulatif lewat fungsi murni bersama EtaSpeedCalculator
        EtaSpeedCalculator.JadwalStopKumulatif jadwalAwal = EtaSpeedCalculator
                .hitungEstimasiKumulatifDariBerangkat(earliestDeparture, menitRuas, stopMinutes);
        List<Integer> offsetTibaMenit = jadwalAwal.offsetTibaMenit();

        // Kendala rantai dingin: sama persis dengan DeliveryRoutePlanner (berangkat -> tiba di stop)
        for (int tibaMenit : offsetTibaMenit) {
            if (tibaMenit > config.maxColdChainMinutes()) {
                return null;
            }
        }

        // Jendela waktu: jika ada stop yang tiba lebih awal dari slotMulai, tunda keberangkatan trip
        // (tidak ada toleransi untuk tiba sebelum slotMulai)
        Instant berangkat = earliestDeparture;
        Instant slotMulaiPenggerak = null;
        for (int i = 0; i < m; i++) {
            Instant slotMulai = urutan.get(i).kandidat().slotMulai();
            if (slotMulai != null) {
                Instant butuhBerangkat = slotMulai.minus(Duration.ofMinutes(offsetTibaMenit.get(i)));
                if (butuhBerangkat.isAfter(berangkat)) {
                    berangkat = butuhBerangkat;
                    slotMulaiPenggerak = slotMulai;
                }
            }
        }

        // Toleransi penundaan keberangkatan (default 0): pesanan ber-slot hanya boleh menunda
        // trip berisi pesanan lain jika penundaan <= slotDelayToleranceMinutes.
        if (m >= 2 && slotMulaiPenggerak != null && berangkat.isAfter(earliestDeparture)) {
            int toleransiMenit = config.slotDelayToleranceMinutesEfektif();
            long penundaanMaksMenit = hitungPenundaanAntarStopMenit(
                    urutan, offsetTibaMenit, earliestDeparture, berangkat, slotMulaiPenggerak);
            if (penundaanMaksMenit > toleransiMenit) {
                return null;
            }
        }

        // Hitung waktu estimasi tiba final kumulatif dari waktu berangkat yang sudah disesuaikan slot
        EtaSpeedCalculator.JadwalStopKumulatif jadwalFinal = EtaSpeedCalculator
                .hitungEstimasiKumulatifDariBerangkat(berangkat, menitRuas, stopMinutes);
        List<Instant> estimasiTibaList = jadwalFinal.estimasiTiba();

        // Verifikasi seluruh stop masih memenuhi estimasiTiba <= slotSelesai setelah penundaan keberangkatan
        for (int i = 0; i < m; i++) {
            Instant slotSelesai = urutan.get(i).kandidat().slotSelesai();
            if (slotSelesai != null && estimasiTibaList.get(i).isAfter(slotSelesai)) {
                return null;
            }
        }

        // Ruas pulang dari stop terakhir kembali ke toko (indeks 0)
        BigDecimal jarakPulang = jarakMatriksKm(matriks, prevIdx, 0);
        int menitPulang = EtaSpeedCalculator.hitungMenitPerjalanan(jarakPulang, kecepatanEfektif);
        int totalMenit = jadwalFinal.totalMenitHinggaStopTerakhirSetelahJeda() + menitPulang;
        totalJarak = totalJarak.add(jarakPulang).setScale(2, RoundingMode.HALF_UP);
        Instant pulang = berangkat.plus(Duration.ofMinutes(totalMenit));

        return new EvaluasiTrip(
                berangkat,
                pulang,
                totalJarak,
                totalMenit,
                totalBerat.setScale(3, RoundingMode.HALF_UP),
                totalVolume.setScale(3, RoundingMode.HALF_UP),
                List.copyOf(jarakRuas),
                List.copyOf(menitRuas),
                List.copyOf(estimasiTibaList)
        );
    }

    private static long hitungPenundaanAntarStopMenit(
            List<KandidatTerhitung> urutan,
            List<Integer> offsetTibaMenit,
            Instant earliestDeparture,
            Instant berangkatTrip,
            Instant slotMulaiPenggerak
    ) {
        long maksTunda = 0L;
        for (int i = 0; i < urutan.size(); i++) {
            Instant sm = urutan.get(i).kandidat().slotMulai();
            if (sm != null && sm.equals(slotMulaiPenggerak)) {
                continue;
            }
            Instant berangkatIdealStop = earliestDeparture;
            if (sm != null) {
                Instant butuh = sm.minus(Duration.ofMinutes(offsetTibaMenit.get(i)));
                if (butuh.isAfter(berangkatIdealStop)) {
                    berangkatIdealStop = butuh;
                }
            }
            if (berangkatTrip.isAfter(berangkatIdealStop)) {
                long tunda = Duration.between(berangkatIdealStop, berangkatTrip).toMinutes();
                if (tunda > maksTunda) {
                    maksTunda = tunda;
                }
            }
        }
        return maksTunda;
    }

    /** Perbaikan 2-opt pada satu trip: diterima hanya bila semua kendala tetap terpenuhi dan total jarak turun. */
    private static void optimasi2Opt(TripTerbuka trip, TableHasil matriks, Konfigurasi config) {
        int m = trip.stops.size();
        if (m < 2) {
            return;
        }
        boolean adaPerbaikan = true;
        int iterasi = 0;
        while (adaPerbaikan && iterasi < MAX_2OPT_ITERATIONS) {
            adaPerbaikan = false;
            iterasi++;
            outer:
            for (int i = 0; i < m - 1; i++) {
                for (int j = i + 1; j < m; j++) {
                    List<KandidatTerhitung> kandidatUrutan = new ArrayList<>(trip.stops);
                    reverseSublist(kandidatUrutan, i, j);
                    EvaluasiTrip evalBaru = evaluasiUrutan(kandidatUrutan, trip.earliestDeparture, matriks, config);
                    if (evalBaru != null && evalBaru.totalJarakKm().compareTo(trip.evaluasi.totalJarakKm()) < 0) {
                        trip.stops.clear();
                        trip.stops.addAll(kandidatUrutan);
                        trip.evaluasi = evalBaru;
                        adaPerbaikan = true;
                        break outer;
                    }
                }
            }
        }
    }

    private static void reverseSublist(List<KandidatTerhitung> list, int from, int to) {
        int l = from;
        int r = to;
        while (l < r) {
            KandidatTerhitung tmp = list.get(l);
            list.set(l, list.get(r));
            list.set(r, tmp);
            l++;
            r--;
        }
    }

    private static TripRencana bangunTripRencana(TripTerbuka trip, TableHasil matriks, String sumberRute) {
        EvaluasiTrip ev = trip.evaluasi;
        List<StopRencana> stops = new ArrayList<>(trip.stops.size());
        for (int i = 0; i < trip.stops.size(); i++) {
            KandidatTerhitung kt = trip.stops.get(i);
            stops.add(new StopRencana(
                    i + 1,
                    kt.kandidat().idDelivery(),
                    kt.kandidat().idOrder(),
                    ev.jarakRuasKm().get(i),
                    ev.menitRuas().get(i),
                    ev.estimasiTiba().get(i),
                    kt.skorPrioritas()
            ));
        }

        BigDecimal kmIndividual = hitungBaselineIndividual(trip.stops, matriks);
        BigDecimal kmUrutanMasuk = hitungBaselineUrutanMasuk(trip.stops, matriks);

        return new TripRencana(
                trip.nomorKurir,
                trip.gelombang,
                ev.berangkatPerkiraan(),
                ev.pulangPerkiraan(),
                ev.totalJarakKm(),
                ev.totalMenit(),
                ev.bebanKg(),
                ev.bebanLiter(),
                sumberRute,
                kmIndividual,
                kmUrutanMasuk,
                List.copyOf(stops)
        );
    }

    private static BigDecimal hitungBaselineIndividual(List<KandidatTerhitung> stops, TableHasil matriks) {
        BigDecimal total = BigDecimal.ZERO;
        for (KandidatTerhitung kt : stops) {
            int idx = kt.matrixIndex();
            total = total.add(jarakMatriksKm(matriks, 0, idx)).add(jarakMatriksKm(matriks, idx, 0));
        }
        return total.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal hitungBaselineUrutanMasuk(List<KandidatTerhitung> stops, TableHasil matriks) {
        if (stops.isEmpty()) {
            return nol2();
        }
        List<KandidatTerhitung> urutMasuk = stops.stream()
                .sorted(Comparator
                        .comparing(KandidatTerhitung::createdAtEfektif)
                        .thenComparing(kt -> kt.kandidat().idDelivery().toString()))
                .toList();
        BigDecimal total = BigDecimal.ZERO;
        int prev = 0;
        for (KandidatTerhitung kt : urutMasuk) {
            total = total.add(jarakMatriksKm(matriks, prev, kt.matrixIndex()));
            prev = kt.matrixIndex();
        }
        total = total.add(jarakMatriksKm(matriks, prev, 0));
        return total.setScale(2, RoundingMode.HALF_UP);
    }

    private static RingkasanRencana bangunRingkasan(List<TripRencana> trips) {
        int jumlahPengiriman = 0;
        BigDecimal kmOptimasi = BigDecimal.ZERO;
        BigDecimal kmIndividual = BigDecimal.ZERO;
        BigDecimal kmUrutanMasuk = BigDecimal.ZERO;

        for (TripRencana t : trips) {
            jumlahPengiriman += t.stops().size();
            kmOptimasi = kmOptimasi.add(t.totalJarakKm());
            kmIndividual = kmIndividual.add(t.kmBaselineIndividual());
            kmUrutanMasuk = kmUrutanMasuk.add(t.kmBaselineUrutanMasuk());
        }

        kmOptimasi = kmOptimasi.setScale(2, RoundingMode.HALF_UP);
        kmIndividual = kmIndividual.setScale(2, RoundingMode.HALF_UP);
        kmUrutanMasuk = kmUrutanMasuk.setScale(2, RoundingMode.HALF_UP);

        BigDecimal persenHemat = nol2();
        if (kmIndividual.compareTo(BigDecimal.ZERO) > 0) {
            persenHemat = kmIndividual.subtract(kmOptimasi)
                    .multiply(BigDecimal.valueOf(100))
                    .divide(kmIndividual, 2, RoundingMode.HALF_UP);
        }

        return new RingkasanRencana(
                trips.size(),
                jumlahPengiriman,
                kmOptimasi,
                kmIndividual,
                kmUrutanMasuk,
                persenHemat
        );
    }

    private static BigDecimal jarakMatriksKm(TableHasil matriks, int dari, int ke) {
        double km = matriks.jarakKm()[dari][ke];
        if (!Double.isFinite(km) || km < 0) {
            km = 0.0;
        }
        return BigDecimal.valueOf(km).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal safeNonNeg(BigDecimal v) {
        if (v == null || v.compareTo(BigDecimal.ZERO) < 0) {
            return BigDecimal.ZERO;
        }
        return v;
    }

    private static BigDecimal nol2() {
        return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }
}
