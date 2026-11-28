package com.lezzat.b2b2c.frozenfood.service.core;

import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryEstimateResponse;
import com.lezzat.b2b2c.frozenfood.exception.DeliveryRadiusExceededException;
import com.lezzat.b2b2c.frozenfood.repository.DeliveryRepository;
import com.lezzat.b2b2c.frozenfood.service.EtaCalibrationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Otak Smart Delivery: memutuskan pelaksana (motor toko / pihak ketiga),
 * ongkir, dan jadwal. Hanya menghitung, tidak menyimpan apa pun.
 *
 * Keputusan moda berdasar kelayakan memakai fungsi murni tentukanModa(...)
 * dan kecepatan efektif dari EtaSpeedCalculator (satu sumber kebenaran dengan planner rute).
 */
@Service
public class DeliveryPlanner {

        private final SmartDeliveryService smartDeliveryService;
        private final DeliveryProperties props;
        private final DeliveryRepository deliveryRepository;
        private final EtaCalibrationService etaCalibrationService;

        @Autowired
        public DeliveryPlanner(
                        SmartDeliveryService smartDeliveryService,
                        DeliveryProperties props,
                        DeliveryRepository deliveryRepository,
                        EtaCalibrationService etaCalibrationService) {
                this.smartDeliveryService = smartDeliveryService;
                this.props = props;
                this.deliveryRepository = deliveryRepository;
                this.etaCalibrationService = etaCalibrationService;
        }

        public DeliveryPlanner(
                        SmartDeliveryService smartDeliveryService,
                        DeliveryProperties props,
                        DeliveryRepository deliveryRepository) {
                this(smartDeliveryService, props, deliveryRepository, null);
        }

        public record KeputusanModa(String pelaksana, String alasanMode, int menitTempuh) {
        }

        /**
         * Fungsi murni penentuan moda pengiriman (MOTOR_TOKO vs PIHAK_KETIGA) berdasar kelayakan:
         * 1. jarak > maxServiceKm -> ditolak (DeliveryRadiusExceededException).
         * 2. Jika data berat dan volume kosong (keduanya null/0): tidak menolak motor karena kapasitas,
         *    tetap memakai aturan jarak lama (<= maxRadiusKm -> MOTOR_TOKO, selain itu -> PIHAK_KETIGA)
         *    dengan alasanMode yang mencatat data dimensi kosong.
         * 3. jarak <= maxRadiusKm DAN muatan <= kapasitas motor DAN perjalanan sendirian tidak
         *    melanggar batas rantai dingin (aturan sama dengan DeliveryRoutePlanner) -> MOTOR_TOKO.
         * 4. Selain itu (sampai maxServiceKm) -> PIHAK_KETIGA.
         */
        public static KeputusanModa tentukanModa(
                        BigDecimal jarakKm,
                        BigDecimal beratKg,
                        BigDecimal volumeLiter,
                        double maxRadiusKm,
                        double maxServiceKm,
                        double maxWeightKg,
                        double maxVolumeLiter,
                        double kecepatanEfektifKmh,
                        int maxColdChainMinutes) {
                BigDecimal jarak = jarakKm != null ? jarakKm.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
                if (jarak.doubleValue() > maxServiceKm) {
                        throw new DeliveryRadiusExceededException("Jarak " + jarak
                                        + " km melebihi jangkauan pengiriman (maksimal "
                                        + formatAngka(maxServiceKm) + " km)");
                }

                BigDecimal berat = beratKg != null ? beratKg : BigDecimal.ZERO;
                BigDecimal volume = volumeLiter != null ? volumeLiter : BigDecimal.ZERO;
                boolean dimensiKosong = berat.compareTo(BigDecimal.ZERO) <= 0
                                && volume.compareTo(BigDecimal.ZERO) <= 0;

                int menitTempuh = EtaSpeedCalculator.hitungMenitPerjalanan(jarak, kecepatanEfektifKmh);

                if (jarak.doubleValue() > maxRadiusKm) {
                        String catatanDimensi = dimensiKosong ? " (data berat/volume produk kosong)" : "";
                        return new KeputusanModa(
                                        "PIHAK_KETIGA",
                                        "Jarak " + jarak + " km melebihi jangkauan motor toko ("
                                                        + formatAngka(maxRadiusKm) + " km)" + catatanDimensi,
                                        menitTempuh);
                }

                if (dimensiKosong) {
                        return new KeputusanModa(
                                        "MOTOR_TOKO",
                                        "Data berat/volume produk kosong; kelayakan motor toko ditentukan berdasarkan jarak ("
                                                        + jarak + " km <= " + formatAngka(maxRadiusKm) + " km)",
                                        menitTempuh);
                }

                boolean beratMelebihi = berat.doubleValue() > maxWeightKg;
                boolean volumeMelebihi = volume.doubleValue() > maxVolumeLiter;
                if (beratMelebihi || volumeMelebihi) {
                        String alasanKapasitas;
                        if (beratMelebihi && volumeMelebihi) {
                                alasanKapasitas = "Muatan " + formatAngka(berat) + " kg / " + formatAngka(volume)
                                                + " liter melebihi kapasitas motor (" + formatAngka(maxWeightKg)
                                                + " kg / " + formatAngka(maxVolumeLiter) + " liter)";
                        } else if (beratMelebihi) {
                                alasanKapasitas = "Muatan " + formatAngka(berat) + " kg melebihi kapasitas motor ("
                                                + formatAngka(maxWeightKg) + " kg)";
                        } else {
                                alasanKapasitas = "Volume muatan " + formatAngka(volume)
                                                + " liter melebihi kapasitas motor (" + formatAngka(maxVolumeLiter)
                                                + " liter)";
                        }
                        return new KeputusanModa("PIHAK_KETIGA", alasanKapasitas, menitTempuh);
                }

                if (menitTempuh > maxColdChainMinutes) {
                        return new KeputusanModa(
                                        "PIHAK_KETIGA",
                                        "Waktu tempuh " + menitTempuh + " menit melebihi batas rantai dingin ("
                                                        + maxColdChainMinutes + " menit)",
                                        menitTempuh);
                }

                return new KeputusanModa(
                                "MOTOR_TOKO",
                                "Dalam jangkauan, muatan muat di satu motor, waktu tempuh aman",
                                menitTempuh);
        }

        /** Overload praktis untuk pemanggilan dari unit test atau konfigurasi DeliveryProperties. */
        public static KeputusanModa tentukanModa(
                        BigDecimal jarakKm,
                        BigDecimal beratKg,
                        BigDecimal volumeLiter,
                        DeliveryProperties props,
                        double maxRadiusKm,
                        double maxServiceKm,
                        int jamLokal,
                        double faktorKalibrasi) {
                DeliveryProperties.Motor m = props.getMotor();
                double kecepatanEfektif = EtaSpeedCalculator.kecepatanEfektif(jamLokal, faktorKalibrasi, props);
                return tentukanModa(
                                jarakKm, beratKg, volumeLiter,
                                maxRadiusKm, maxServiceKm,
                                m.getMaxWeightKg(), m.getMaxVolumeLiter(),
                                kecepatanEfektif, m.getMaxColdChainMinutes());
        }

        public DeliveryEstimateResponse rencanakan(double lat, double lon,
                        List<MuatanCalculator.ItemMuatan> items,
                        ZonedDateTime sekarang) {
                DeliveryProperties.Fee f = props.getFee();
                DeliveryProperties.Motor m = props.getMotor();
                DeliveryProperties.Schedule sc = props.getSchedule();
                ZoneId zone = ZoneId.of(sc.getZone());

                SmartDeliveryService.JarakHasil jarak = smartDeliveryService.hitungJarak(lat, lon);
                DeliveryFeeCalculator fee = new DeliveryFeeCalculator(f.getFreeKm(), f.getBaseFee(), f.getStepFee(),
                                f.getMaxFee());
                MuatanCalculator.Muatan muatan = new MuatanCalculator(
                                props.getUnit().getWeightToKg(), props.getUnit().getVolumeToLiter()).hitung(items);

                int jamBerangkat = sekarang.withZoneSameInstant(zone).plusMinutes(m.getPrepMinutes()).getHour();
                double faktorKalibrasi = etaCalibrationService != null
                                ? etaCalibrationService.getFaktorUntukJam(jamBerangkat)
                                : 1.0;
                double kecepatanEfektif = EtaSpeedCalculator.kecepatanEfektif(jamBerangkat, faktorKalibrasi, props);

                KeputusanModa keputusan = tentukanModa(
                                jarak.jarakKm(), muatan.beratKg(), muatan.volumeLiter(),
                                smartDeliveryService.getMaxRadiusKm(), smartDeliveryService.getMaxServiceKm(),
                                m.getMaxWeightKg(), m.getMaxVolumeLiter(),
                                kecepatanEfektif, m.getMaxColdChainMinutes());

                long sibukCount = deliveryRepository.countByPelaksanaAndStatusDeliveryIn(
                                "MOTOR_TOKO",
                                List.of(DeliveryStatusMachine.DISIAPKAN, DeliveryStatusMachine.DALAM_PERJALANAN));
                boolean semuaSibuk = sibukCount >= m.getDrivers();

                DeliveryScheduler scheduler = new DeliveryScheduler(sc.getOpen(), sc.getClose(), sc.getSameDayCutoff(),
                                zone, m.getPrepMinutes(), kecepatanEfektif, m.getQueueDelayMinutes());

                List<String> alasan = new ArrayList<>();
                alasan.add(keputusan.alasanMode());

                List<String> peringatan = new ArrayList<>(muatan.peringatan());
                if ("PERKIRAAN".equals(jarak.sumber())) {
                        peringatan.add("Jarak berupa perkiraan (garis lurus x faktor jalan), bukan rute asli");
                }

                String pelaksana = keputusan.pelaksana();
                boolean pihakKetiga = "PIHAK_KETIGA".equals(pelaksana);
                DeliveryScheduler.Jadwal jadwal = scheduler.jadwalkan(sekarang, jarak.jarakKm(),
                                !pihakKetiga && semuaSibuk);
                alasan.add(jadwal.keterangan());
                if (pihakKetiga) {
                        peringatan.add("Perlu konfirmasi admin: ongkir pihak ketiga diisi manual oleh owner; "
                                        + "angka ongkir di sini hanya estimasi dari rumus motor");
                }

                return new DeliveryEstimateResponse(
                                jarak.jarakKm(), jarak.sumber(), fee.bulatkanKm(jarak.jarakKm()),
                                pelaksana, pihakKetiga,
                                fee.hitung(jarak.jarakKm()), pihakKetiga,
                                jadwal.hariIni(), jadwal.estimasiTiba(), jadwal.menitPerjalanan(),
                                muatan.beratKg(), muatan.volumeLiter(), alasan, peringatan);
        }

        private static String formatAngka(BigDecimal v) {
                return v.stripTrailingZeros().toPlainString();
        }

        private static String formatAngka(double v) {
                return BigDecimal.valueOf(v).stripTrailingZeros().toPlainString();
        }
}