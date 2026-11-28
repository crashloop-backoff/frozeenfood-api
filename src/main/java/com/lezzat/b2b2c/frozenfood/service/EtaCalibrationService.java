package com.lezzat.b2b2c.frozenfood.service;

import com.lezzat.b2b2c.frozenfood.dto.response.EtaCalibrationResponse;
import com.lezzat.b2b2c.frozenfood.entity.EtaBucket;
import com.lezzat.b2b2c.frozenfood.entity.EtaCalibration;
import com.lezzat.b2b2c.frozenfood.entity.EtaLog;
import com.lezzat.b2b2c.frozenfood.repository.EtaCalibrationRepository;
import com.lezzat.b2b2c.frozenfood.repository.EtaLogRepository;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Layanan kalibrasi faktor ETA otomatis berbasis median rasio (aktual_menit / estimasi_menit)
 * per bucket jam (PAGI 5-9, SIANG 10-15, SORE 16-19, MALAM 20-4) dari eta_log.
 */
@Service
@RequiredArgsConstructor
public class EtaCalibrationService {

    static final double OUTLIER_MIN_RATIO = 0.2;
    static final double OUTLIER_MAX_RATIO = 5.0;
    private static final BigDecimal FAKTOR_DEFAULT = new BigDecimal("1.000");

    private final EtaCalibrationRepository etaCalibrationRepository;
    private final EtaLogRepository etaLogRepository;
    private final DeliveryProperties props;
    private final Clock clock;

    public record HasilKalibrasiBucket(BigDecimal faktor, int jumlahSampel) {
    }

    /**
     * Fungsi murni: menghitung faktor kalibrasi = median(aktual / estimasi) dengan filter outlier
     * [0.2, 5.0], ambang sampel minimal, dan penjepitan [clampMin, clampMax].
     */
    public static HasilKalibrasiBucket hitungFaktorBucket(
            List<EtaLog> logsBucket,
            int minSamples,
            double clampMin,
            double clampMax
    ) {
        List<Double> rasioValid = new ArrayList<>();
        if (logsBucket != null) {
            for (EtaLog log : logsBucket) {
                if (log == null || log.getEstimasiMenit() == null || log.getAktualMenit() == null) {
                    continue;
                }
                int estimasi = log.getEstimasiMenit();
                int aktual = log.getAktualMenit();
                if (estimasi <= 0 || aktual < 0) {
                    continue;
                }
                double rasio = (double) aktual / (double) estimasi;
                if (rasio < OUTLIER_MIN_RATIO || rasio > OUTLIER_MAX_RATIO) {
                    continue;
                }
                rasioValid.add(rasio);
            }
        }

        int sampel = rasioValid.size();
        if (sampel < Math.max(1, minSamples)) {
            return new HasilKalibrasiBucket(FAKTOR_DEFAULT, sampel);
        }

        Collections.sort(rasioValid);
        double median;
        int mid = sampel / 2;
        if (sampel % 2 == 1) {
            median = rasioValid.get(mid);
        } else {
            median = (rasioValid.get(mid - 1) + rasioValid.get(mid)) / 2.0;
        }

        double clamped = Math.max(clampMin, Math.min(clampMax, median));
        return new HasilKalibrasiBucket(
                BigDecimal.valueOf(clamped).setScale(3, RoundingMode.HALF_UP),
                sampel
        );
    }

    @Transactional(readOnly = true)
    public List<EtaCalibrationResponse> daftarKalibrasi() {
        ZoneId zone = zoneId();
        Map<String, EtaCalibration> byBucket = etaCalibrationRepository.findAll().stream()
                .collect(Collectors.toMap(EtaCalibration::getBucket, Function.identity(), (a, b) -> a));

        List<EtaCalibrationResponse> hasil = new ArrayList<>(EtaBucket.values().length);
        for (EtaBucket bucket : EtaBucket.values()) {
            EtaCalibration entity = byBucket.get(bucket.name());
            if (entity == null) {
                hasil.add(new EtaCalibrationResponse(bucket.name(), FAKTOR_DEFAULT, 0, null));
            } else {
                hasil.add(toResponse(entity, zone));
            }
        }
        return List.copyOf(hasil);
    }

    /** Memperbarui kalibrasi untuk satu bucket saja (dipanggil setiap /selesai menulis eta_log). */
    @Transactional
    public EtaCalibrationResponse perbaruiBucketUntukJam(int jamBerangkatWib) {
        EtaBucket targetBucket = EtaBucket.dariJam(jamBerangkatWib);
        DeliveryProperties.Calibration cfg = props.getCalibration();
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant batasWindow = now.minus(Duration.ofDays(Math.max(1, cfg.getWindowDays())));

        List<EtaLog> logsBucket = etaLogRepository.findByDicatatPadaGreaterThanEqual(batasWindow).stream()
                .filter(l -> l.getJamBerangkat() != null && EtaBucket.dariJam(l.getJamBerangkat()) == targetBucket)
                .toList();

        HasilKalibrasiBucket hasil = hitungFaktorBucket(
                logsBucket, cfg.getMinSamples(), cfg.getClampMin(), cfg.getClampMax());

        EtaCalibration entity = etaCalibrationRepository.findById(targetBucket.name())
                .orElseGet(() -> EtaCalibration.builder().bucket(targetBucket.name()).build());
        entity.setFaktor(hasil.faktor());
        entity.setJumlahSampel(hasil.jumlahSampel());
        entity.setDiperbaruiPada(now);

        EtaCalibration saved = etaCalibrationRepository.save(entity);
        return toResponse(saved, zoneId());
    }

    /** Hitung ulang penuh seluruh 4 bucket (PAGI, SIANG, SORE, MALAM). */
    @Transactional
    public List<EtaCalibrationResponse> hitungUlangSemua() {
        DeliveryProperties.Calibration cfg = props.getCalibration();
        ZoneId zone = zoneId();
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant batasWindow = now.minus(Duration.ofDays(Math.max(1, cfg.getWindowDays())));

        List<EtaLog> semuaLogs = etaLogRepository.findByDicatatPadaGreaterThanEqual(batasWindow);
        Map<EtaBucket, List<EtaLog>> byBucket = new EnumMap<>(EtaBucket.class);
        for (EtaBucket b : EtaBucket.values()) {
            byBucket.put(b, new ArrayList<>());
        }
        for (EtaLog log : semuaLogs) {
            if (log.getJamBerangkat() != null) {
                byBucket.get(EtaBucket.dariJam(log.getJamBerangkat())).add(log);
            }
        }

        Map<String, EtaCalibration> existing = etaCalibrationRepository.findAll().stream()
                .collect(Collectors.toMap(EtaCalibration::getBucket, Function.identity(), (a, b) -> a));

        List<EtaCalibration> toSave = new ArrayList<>(EtaBucket.values().length);
        for (EtaBucket bucket : EtaBucket.values()) {
            HasilKalibrasiBucket hasil = hitungFaktorBucket(
                    byBucket.get(bucket), cfg.getMinSamples(), cfg.getClampMin(), cfg.getClampMax());
            EtaCalibration entity = existing.getOrDefault(
                    bucket.name(),
                    EtaCalibration.builder().bucket(bucket.name()).build());
            entity.setFaktor(hasil.faktor());
            entity.setJumlahSampel(hasil.jumlahSampel());
            entity.setDiperbaruiPada(now);
            toSave.add(entity);
        }

        etaCalibrationRepository.saveAll(toSave);
        return toSave.stream().map(e -> toResponse(e, zone)).toList();
    }

    /** Mengambil faktor aktif untuk jam lokal tertentu (1.0 bila kalibrasi dinonaktifkan atau belum ada). */
    @Transactional(readOnly = true)
    public double getFaktorUntukJam(int jamLokal) {
        if (!props.getCalibration().isEnabled()) {
            return 1.0;
        }
        EtaBucket bucket = EtaBucket.dariJam(jamLokal);
        return etaCalibrationRepository.findById(bucket.name())
                .map(EtaCalibration::getFaktor)
                .map(BigDecimal::doubleValue)
                .orElse(1.0);
    }

    /** Mengambil peta faktor aktif seluruh 4 bucket dalam 1 query (1.0 semua bila kalibrasi nonaktif). */
    @Transactional(readOnly = true)
    public Map<EtaBucket, Double> getSemuaFaktorAktif() {
        Map<EtaBucket, Double> map = new EnumMap<>(EtaBucket.class);
        for (EtaBucket b : EtaBucket.values()) {
            map.put(b, 1.0);
        }
        if (!props.getCalibration().isEnabled()) {
            return map;
        }
        for (EtaCalibration entity : etaCalibrationRepository.findAll()) {
            try {
                EtaBucket bucket = EtaBucket.valueOf(entity.getBucket());
                if (entity.getFaktor() != null) {
                    map.put(bucket, entity.getFaktor().doubleValue());
                }
            } catch (IllegalArgumentException ignored) {
                // Abaikan bucket tidak dikenal
            }
        }
        return map;
    }

    private ZoneId zoneId() {
        String zone = (props != null && props.getSchedule() != null && props.getSchedule().getZone() != null)
                ? props.getSchedule().getZone()
                : "Asia/Jakarta";
        return ZoneId.of(zone);
    }

    private static EtaCalibrationResponse toResponse(EtaCalibration entity, ZoneId zone) {
        OffsetDateTime diperbarui = entity.getDiperbaruiPada() == null
                ? null
                : entity.getDiperbaruiPada().atZone(zone).toOffsetDateTime();
        return new EtaCalibrationResponse(
                entity.getBucket(),
                entity.getFaktor() != null ? entity.getFaktor() : FAKTOR_DEFAULT,
                entity.getJumlahSampel() != null ? entity.getJumlahSampel() : 0,
                diperbarui
        );
    }
}
