package com.lezzat.b2b2c.frozenfood.service.core;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Sumber kebenaran tunggal (fungsi murni) untuk perhitungan kecepatan efektif per jam lokal,
 * faktor kalibrasi ETA, menit perjalanan ruas, dan menit berhenti (stop).
 *
 * Dipakai bersama oleh DeliveryRoutePlanner, DeliveryBatchPlanner, TripLifecycleService,
 * dan DeliveryPlanner agar rumus ETA tidak terduplikasi.
 */
public final class EtaSpeedCalculator {

    private static final double EPSILON = 1e-9;

    private EtaSpeedCalculator() {
    }

    /**
     * Memeriksa apakah jamLokal (0-23) berada di dalam rentang [dariJam, sampaiJam] inklusif.
     * Mendukung rentang melintasi tengah malam (mis. dariJam=20, sampaiJam=4).
     */
    public static boolean jamDalamRentang(int jamLokal, int dariJam, int sampaiJam) {
        int jam = Math.floorMod(jamLokal, 24);
        int dari = Math.floorMod(dariJam, 24);
        int sampai = Math.floorMod(sampaiJam, 24);
        if (dari <= sampai) {
            return jam >= dari && jam <= sampai;
        }
        return jam >= dari || jam <= sampai;
    }

    /**
     * Mengembalikan kecepatan dasar (km/jam) untuk jam lokal tertentu.
     * Jika speedProfile kosong/null, mengembalikan avgSpeedKmh (perilaku lama).
     */
    public static double kecepatanDasar(
            int jamLokal,
            double avgSpeedKmh,
            List<DeliveryProperties.SpeedSlot> speedProfile
    ) {
        if (avgSpeedKmh <= 0) {
            throw new IllegalArgumentException("Kecepatan rata-rata motor harus lebih dari 0");
        }
        if (speedProfile != null && !speedProfile.isEmpty()) {
            for (DeliveryProperties.SpeedSlot slot : speedProfile) {
                if (slot != null && slot.getKecepatanKmh() > 0
                        && jamDalamRentang(jamLokal, slot.getDariJam(), slot.getSampaiJam())) {
                    return slot.getKecepatanKmh();
                }
            }
        }
        return avgSpeedKmh;
    }

    /**
     * Fungsi murni kecepatan efektif (km/jam) berdasarkan profil jam lokal dan faktor kalibrasi ETA.
     * Faktor kalibrasi > 1.0 (aktual lebih lambat dari estimasi) menurunkan kecepatan efektif
     * sehingga menit perjalanan meningkat secara proporsional tanpa mengubah jarak.
     */
    public static double kecepatanEfektif(
            int jamLokal,
            double faktorKalibrasi,
            double avgSpeedKmh,
            List<DeliveryProperties.SpeedSlot> speedProfile
    ) {
        double dasar = kecepatanDasar(jamLokal, avgSpeedKmh, speedProfile);
        double faktor = normalisasiFaktor(faktorKalibrasi);
        return dasar / faktor;
    }

    public static double kecepatanEfektif(int jamLokal, double faktorKalibrasi, DeliveryProperties props) {
        return kecepatanEfektif(
                jamLokal,
                faktorKalibrasi,
                props.getMotor().getAvgSpeedKmh(),
                props.getSpeedProfile()
        );
    }

    /**
     * Menghitung menit perjalanan untuk satu ruas (jarakKm / kecepatanEfektif * 60, dibulatkan ke atas).
     * Saat speedProfile kosong dan faktorKalibrasi = 1.0, hasilnya identik dengan rumus lama.
     */
    public static int hitungMenitPerjalanan(BigDecimal jarakKm, double kecepatanEfektifKmh) {
        if (kecepatanEfektifKmh <= 0 || !Double.isFinite(kecepatanEfektifKmh)) {
            throw new IllegalArgumentException("Kecepatan rata-rata motor harus lebih dari 0");
        }
        if (jarakKm == null || jarakKm.compareTo(BigDecimal.ZERO) <= 0) {
            return 0;
        }
        return jarakKm.multiply(BigDecimal.valueOf(60))
                .divide(BigDecimal.valueOf(kecepatanEfektifKmh), 0, RoundingMode.CEILING)
                .intValueExact();
    }

    /**
     * Menghitung menit berhenti (stop) terkalibrasi: stopMinutes * faktorKalibrasi (dibulatkan ke atas).
     * Saat faktor = 1.0, mengembalikan stopMinutes apa adanya.
     */
    public static int hitungMenitStop(int stopMinutes, double faktorKalibrasi) {
        if (stopMinutes <= 0) {
            return 0;
        }
        double faktor = normalisasiFaktor(faktorKalibrasi);
        if (Math.abs(faktor - 1.0) < EPSILON) {
            return stopMinutes;
        }
        return BigDecimal.valueOf(stopMinutes)
                .multiply(BigDecimal.valueOf(faktor))
                .setScale(0, RoundingMode.CEILING)
                .intValueExact();
    }

    public static double normalisasiFaktor(double faktorKalibrasi) {
        if (!Double.isFinite(faktorKalibrasi) || faktorKalibrasi <= 0) {
            return 1.0;
        }
        return faktorKalibrasi;
    }

    /** Hasil perhitungan ETA kumulatif sepanjang urutan stop pada satu perjalanan. */
    public record JadwalStopKumulatif(
            List<Integer> offsetTibaMenit,
            List<Instant> estimasiTiba,
            int totalMenitHinggaStopTerakhirSetelahJeda
    ) {
    }

    /**
     * Fungsi murni bersama (satu sumber kebenaran) untuk menghitung estimasi tiba kumulatif
     * sepanjang urutan stop:
     * - tiba(stop 1) = waktuAcuan + jedaAwalMenit + menitRuas(1)
     * - berangkat dari stop k = tiba(k) + stopMinutesEfektif
     * - tiba(k+1) = berangkat dari stop k + menitRuas(k+1)
     *
     * Urutan estimasiTiba dijamin selalu naik monoton (tidak pernah menurun).
     * Untuk keberangkatan dari toko, gunakan jedaAwalMenit = 0.
     * Untuk hitung ulang sisa stop setelah satu stop selesai, gunakan jedaAwalMenit = stopMinutesEfektif.
     */
    public static JadwalStopKumulatif hitungEstimasiKumulatif(
            Instant waktuAcuan,
            List<Integer> menitPerRuas,
            int stopMinutesEfektif,
            int jedaAwalMenit
    ) {
        if (waktuAcuan == null) {
            throw new IllegalArgumentException("Waktu acuan keberangkatan tidak boleh kosong");
        }
        int jedaStop = Math.max(0, stopMinutesEfektif);
        int kumulatifMenit = Math.max(0, jedaAwalMenit);
        if (menitPerRuas == null || menitPerRuas.isEmpty()) {
            return new JadwalStopKumulatif(List.of(), List.of(), kumulatifMenit);
        }

        List<Integer> offsets = new ArrayList<>(menitPerRuas.size());
        List<Instant> estimasi = new ArrayList<>(menitPerRuas.size());

        for (Integer rawMenit : menitPerRuas) {
            int menitRuas = rawMenit != null && rawMenit > 0 ? rawMenit : 0;
            int tibaMenit = kumulatifMenit + menitRuas;
            offsets.add(tibaMenit);
            estimasi.add(waktuAcuan.plus(Duration.ofMinutes(tibaMenit)));
            kumulatifMenit = tibaMenit + jedaStop;
        }

        return new JadwalStopKumulatif(List.copyOf(offsets), List.copyOf(estimasi), kumulatifMenit);
    }

    /** Overload untuk keberangkatan dari toko (jedaAwalMenit = 0). */
    public static JadwalStopKumulatif hitungEstimasiKumulatifDariBerangkat(
            Instant berangkat,
            List<Integer> menitPerRuas,
            int stopMinutesEfektif
    ) {
        return hitungEstimasiKumulatif(berangkat, menitPerRuas, stopMinutesEfektif, 0);
    }
}
