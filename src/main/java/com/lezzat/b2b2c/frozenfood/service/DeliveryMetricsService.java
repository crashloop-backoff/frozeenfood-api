package com.lezzat.b2b2c.frozenfood.service;

import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryMetricsResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryMetricsResponse.KalibrasiRingkas;
import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryMetricsResponse.MetrikHarian;
import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryMetricsResponse.MetrikRencana;
import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryMetricsResponse.Periode;
import com.lezzat.b2b2c.frozenfood.dto.response.EtaCalibrationResponse;
import com.lezzat.b2b2c.frozenfood.entity.Delivery;
import com.lezzat.b2b2c.frozenfood.entity.DeliveryTrip;
import com.lezzat.b2b2c.frozenfood.entity.EtaLog;
import com.lezzat.b2b2c.frozenfood.entity.TripStatus;
import com.lezzat.b2b2c.frozenfood.exception.InvalidDeliveryRouteException;
import com.lezzat.b2b2c.frozenfood.repository.DeliveryRepository;
import com.lezzat.b2b2c.frozenfood.repository.DeliveryTripRepository;
import com.lezzat.b2b2c.frozenfood.repository.EtaLogRepository;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryProperties;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryRoutePlanner;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Layanan metrik evaluasi Smart Delivery (khusus ADMIN).
 * Seluruh kalkulasi agregasi ditempatkan di fungsi murni `hitungMetrik(...)` agar mudah diuji unit.
 */
@Service
@RequiredArgsConstructor
public class DeliveryMetricsService {

    private static final int DEFAULT_RENTANG_HARI = 30;

    private final DeliveryTripRepository deliveryTripRepository;
    private final DeliveryRepository deliveryRepository;
    private final EtaLogRepository etaLogRepository;
    private final EtaCalibrationService etaCalibrationService;
    private final DeliveryProperties props;
    private final Clock clock;

    @Transactional(readOnly = true)
    public DeliveryMetricsResponse getMetrik(LocalDate dari, LocalDate sampai) {
        ZoneId zone = zoneId();
        LocalDate hariIni = LocalDate.ofInstant(clock.instant(), zone);
        LocalDate tanggalSampai = sampai != null ? sampai : hariIni;
        LocalDate tanggalDari = dari != null ? dari : tanggalSampai.minusDays(DEFAULT_RENTANG_HARI - 1L);

        if (tanggalDari.isAfter(tanggalSampai)) {
            throw new InvalidDeliveryRouteException(
                    "Parameter 'dari' (" + tanggalDari + ") tidak boleh lebih lambat dari 'sampai' (" + tanggalSampai + ")");
        }

        Instant awal = tanggalDari.atStartOfDay(zone).toInstant();
        Instant akhir = tanggalSampai.plusDays(1).atStartOfDay(zone).toInstant();

        List<DeliveryTrip> tripSelesai = deliveryTripRepository.findByStatusOrderByDibuatPadaDesc(TripStatus.SELESAI)
                .stream()
                .filter(t -> dalamRentang(waktuReferensiSelesai(t), awal, akhir))
                .toList();

        List<DeliveryTrip> tripRencana = new ArrayList<>();
        tripRencana.addAll(deliveryTripRepository.findByStatusOrderByDibuatPadaDesc(TripStatus.RENCANA)
                .stream()
                .filter(t -> dalamRentang(waktuReferensiRencana(t), awal, akhir))
                .toList());
        tripRencana.addAll(deliveryTripRepository.findByStatusOrderByDibuatPadaDesc(TripStatus.DISETUJUI)
                .stream()
                .filter(t -> dalamRentang(waktuReferensiRencana(t), awal, akhir))
                .toList());

        List<UUID> semuaTripIds = new ArrayList<>(tripSelesai.size() + tripRencana.size());
        tripSelesai.forEach(t -> semuaTripIds.add(t.getIdTrip()));
        tripRencana.forEach(t -> semuaTripIds.add(t.getIdTrip()));

        Map<UUID, List<Delivery>> stopsByTrip = new LinkedHashMap<>();
        if (!semuaTripIds.isEmpty()) {
            for (Delivery d : deliveryRepository.findByTrip_IdTripInOrderByUrutanStopAsc(semuaTripIds)) {
                if (d.getTrip() != null && d.getTrip().getIdTrip() != null) {
                    stopsByTrip.computeIfAbsent(d.getTrip().getIdTrip(), k -> new ArrayList<>()).add(d);
                }
            }
        }

        List<EtaLog> etaLogs = etaLogRepository.findByDicatatPadaGreaterThanEqualAndDicatatPadaLessThan(awal, akhir);
        List<EtaCalibrationResponse> kalibrasi = etaCalibrationService.daftarKalibrasi();

        return hitungMetrik(
                tanggalDari,
                tanggalSampai,
                tripSelesai,
                tripRencana,
                stopsByTrip,
                etaLogs,
                kalibrasi,
                props.getMetrics().getOnTimeToleranceMinutes(),
                props.getMotor().getMaxColdChainMinutes(),
                zone
        );
    }

    /**
     * Fungsi murni: menghitung seluruh metrik aktual (trip SELESAI), metrik rencana (RENCANA/DISETUJUI),
     * ketepatan waktu, pelanggaran rantai dingin, MAE ETA, dan rincian harian.
     * Semua pembagian aman dari pembagian nol (persen mengembalikan null saat penyebut 0).
     */
    public static DeliveryMetricsResponse hitungMetrik(
            LocalDate dari,
            LocalDate sampai,
            List<DeliveryTrip> tripSelesai,
            List<DeliveryTrip> tripRencana,
            Map<UUID, List<Delivery>> stopsByTrip,
            List<EtaLog> etaLogs,
            List<EtaCalibrationResponse> kalibrasiList,
            int toleransiTepatWaktuMenit,
            int maxColdChainMinutes,
            ZoneId zone
    ) {
        List<DeliveryTrip> selesai = tripSelesai != null ? tripSelesai : List.of();
        List<DeliveryTrip> rencana = tripRencana != null ? tripRencana : List.of();
        Map<UUID, List<Delivery>> stopsMap = stopsByTrip != null ? stopsByTrip : Map.of();

        int jumlahTrip = selesai.size();
        int jumlahPengiriman = 0;
        BigDecimal kmOptimasi = BigDecimal.ZERO;
        BigDecimal kmBaselineIndividual = BigDecimal.ZERO;
        BigDecimal kmBaselineUrutanMasuk = BigDecimal.ZERO;
        long totalMenitTrip = 0L;
        int totalDievaluasiTepatWaktu = 0;
        int totalTepatWaktu = 0;
        int pelanggaranRantaiDinginTrip = 0;

        // Agregasi harian (terurut tanggal ASC)
        Map<LocalDate, HarianAcc> harianMap = new TreeMap<>();

        for (DeliveryTrip trip : selesai) {
            List<Delivery> stops = stopsMap.getOrDefault(trip.getIdTrip(), List.of());
            BigDecimal kmTrip = safeZero(trip.getTotalJarakKm());
            BigDecimal kmBaseInd = safeZero(trip.getKmBaselineIndividual());
            BigDecimal kmBaseMasuk = safeZero(trip.getKmBaselineUrutanMasuk());

            jumlahPengiriman += stops.size();
            kmOptimasi = kmOptimasi.add(kmTrip);
            kmBaselineIndividual = kmBaselineIndividual.add(kmBaseInd);
            kmBaselineUrutanMasuk = kmBaselineUrutanMasuk.add(kmBaseMasuk);
            totalMenitTrip += durasiMenitTripAktual(trip);

            Instant waktuRef = waktuReferensiSelesai(trip);
            LocalDate tglHari = waktuRef != null ? LocalDate.ofInstant(waktuRef, zone) : dari;
            HarianAcc acc = harianMap.computeIfAbsent(tglHari, k -> new HarianAcc());
            acc.trip++;
            acc.km = acc.km.add(kmTrip);
            acc.kmBaseline = acc.kmBaseline.add(kmBaseInd);

            Instant maxAktualTibaTrip = null;
            for (Delivery stop : stops) {
                if (stop.getAktualTiba() != null) {
                    if (maxAktualTibaTrip == null || stop.getAktualTiba().isAfter(maxAktualTibaTrip)) {
                        maxAktualTibaTrip = stop.getAktualTiba();
                    }
                }
                Boolean tepatWaktu = evaluasiTepatWaktu(stop, toleransiTepatWaktuMenit, zone);
                if (tepatWaktu != null) {
                    totalDievaluasiTepatWaktu++;
                    acc.dievaluasi++;
                    if (tepatWaktu) {
                        totalTepatWaktu++;
                        acc.tepatWaktu++;
                    }
                }
            }

            if (trip.getBerangkatAktual() != null && maxAktualTibaTrip != null
                    && DeliveryRoutePlanner.melebihiBatasRantaiDingin(
                    trip.getBerangkatAktual(), maxAktualTibaTrip, maxColdChainMinutes)) {
                pelanggaranRantaiDinginTrip++;
            }
        }

        kmOptimasi = kmOptimasi.setScale(2, RoundingMode.HALF_UP);
        kmBaselineIndividual = kmBaselineIndividual.setScale(2, RoundingMode.HALF_UP);
        kmBaselineUrutanMasuk = kmBaselineUrutanMasuk.setScale(2, RoundingMode.HALF_UP);

        BigDecimal persenHematInd = hitungPersenHemat(kmBaselineIndividual, kmOptimasi);
        BigDecimal persenHematMasuk = hitungPersenHemat(kmBaselineUrutanMasuk, kmOptimasi);

        BigDecimal menitRataRata = jumlahPengiriman > 0
                ? BigDecimal.valueOf(totalMenitTrip)
                .divide(BigDecimal.valueOf(jumlahPengiriman), 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

        BigDecimal tepatWaktuPersen = hitungPersen(totalTepatWaktu, totalDievaluasiTepatWaktu);
        BigDecimal maeEtaMenit = hitungMaeEta(etaLogs);

        List<KalibrasiRingkas> kalibrasiRingkas = kalibrasiList == null
                ? List.of()
                : kalibrasiList.stream()
                .map(k -> new KalibrasiRingkas(k.bucket(), k.faktor(), k.jumlahSampel()))
                .toList();

        List<MetrikHarian> perHari = new ArrayList<>(harianMap.size());
        for (Map.Entry<LocalDate, HarianAcc> e : harianMap.entrySet()) {
            HarianAcc a = e.getValue();
            perHari.add(new MetrikHarian(
                    e.getKey(),
                    a.trip,
                    a.km.setScale(2, RoundingMode.HALF_UP),
                    a.kmBaseline.setScale(2, RoundingMode.HALF_UP),
                    hitungPersen(a.tepatWaktu, a.dievaluasi)
            ));
        }

        MetrikRencana metrikRencana = hitungMetrikRencana(rencana, stopsMap);

        return new DeliveryMetricsResponse(
                new Periode(dari, sampai),
                jumlahTrip,
                jumlahPengiriman,
                kmOptimasi,
                kmBaselineIndividual,
                kmBaselineUrutanMasuk,
                persenHematInd,
                persenHematMasuk,
                menitRataRata,
                tepatWaktuPersen,
                pelanggaranRantaiDinginTrip,
                maeEtaMenit,
                kalibrasiRingkas,
                List.copyOf(perHari),
                metrikRencana
        );
    }

    /**
     * Evaluasi tepat waktu satu stop:
     * - Bila ada slotSelesai: aktual_tiba <= slot_selesai.
     * - Bila tidak ada slotSelesai: aktual_tiba <= estimasi_tiba + toleransiMenit.
     * - Mengembalikan null bila stop tidak punya aktual_tiba atau tidak punya acuan waktu.
     */
    public static Boolean evaluasiTepatWaktu(Delivery stop, int toleransiMenit, ZoneId zone) {
        if (stop == null || stop.getAktualTiba() == null) {
            return null;
        }
        Instant aktual = stop.getAktualTiba();
        if (stop.getSlotSelesai() != null) {
            return !aktual.isAfter(stop.getSlotSelesai());
        }
        if (stop.getEstimasiTiba() != null) {
            Instant batasEstimasi = stop.getEstimasiTiba().atZone(zone).toInstant()
                    .plus(Duration.ofMinutes(Math.max(0, toleransiMenit)));
            return !aktual.isAfter(batasEstimasi);
        }
        return null;
    }

    private static MetrikRencana hitungMetrikRencana(
            List<DeliveryTrip> tripsRencana,
            Map<UUID, List<Delivery>> stopsMap
    ) {
        int jumlahPengiriman = 0;
        BigDecimal kmOpt = BigDecimal.ZERO;
        BigDecimal kmInd = BigDecimal.ZERO;
        BigDecimal kmMasuk = BigDecimal.ZERO;

        for (DeliveryTrip t : tripsRencana) {
            jumlahPengiriman += stopsMap.getOrDefault(t.getIdTrip(), List.of()).size();
            kmOpt = kmOpt.add(safeZero(t.getTotalJarakKm()));
            kmInd = kmInd.add(safeZero(t.getKmBaselineIndividual()));
            kmMasuk = kmMasuk.add(safeZero(t.getKmBaselineUrutanMasuk()));
        }

        kmOpt = kmOpt.setScale(2, RoundingMode.HALF_UP);
        kmInd = kmInd.setScale(2, RoundingMode.HALF_UP);
        kmMasuk = kmMasuk.setScale(2, RoundingMode.HALF_UP);

        return new MetrikRencana(
                tripsRencana.size(),
                jumlahPengiriman,
                kmOpt,
                kmInd,
                kmMasuk,
                hitungPersenHemat(kmInd, kmOpt),
                hitungPersenHemat(kmMasuk, kmOpt)
        );
    }

    private static BigDecimal hitungMaeEta(List<EtaLog> etaLogs) {
        if (etaLogs == null || etaLogs.isEmpty()) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        long totalAbsError = 0L;
        int count = 0;
        for (EtaLog log : etaLogs) {
            if (log != null && log.getEstimasiMenit() != null && log.getAktualMenit() != null) {
                totalAbsError += Math.abs((long) log.getEstimasiMenit() - log.getAktualMenit());
                count++;
            }
        }
        if (count == 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        return BigDecimal.valueOf(totalAbsError)
                .divide(BigDecimal.valueOf(count), 2, RoundingMode.HALF_UP);
    }

    private static long durasiMenitTripAktual(DeliveryTrip trip) {
        if (trip.getBerangkatAktual() != null && trip.getSelesaiAktual() != null) {
            long detik = Duration.between(trip.getBerangkatAktual(), trip.getSelesaiAktual()).toSeconds();
            return detik <= 0 ? 0L : Math.round(detik / 60.0);
        }
        return trip.getTotalMenit() != null && trip.getTotalMenit() > 0 ? trip.getTotalMenit() : 0L;
    }

    private static BigDecimal hitungPersenHemat(BigDecimal baseline, BigDecimal optimasi) {
        if (baseline == null || baseline.compareTo(BigDecimal.ZERO) <= 0) {
            return null;
        }
        return baseline.subtract(optimasi)
                .multiply(BigDecimal.valueOf(100))
                .divide(baseline, 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal hitungPersen(int pembilang, int penyebut) {
        if (penyebut <= 0) {
            return null;
        }
        return BigDecimal.valueOf(pembilang)
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(penyebut), 2, RoundingMode.HALF_UP);
    }

    private static Instant waktuReferensiSelesai(DeliveryTrip t) {
        if (t.getSelesaiAktual() != null) {
            return t.getSelesaiAktual();
        }
        if (t.getBerangkatAktual() != null) {
            return t.getBerangkatAktual();
        }
        return t.getDibuatPada();
    }

    private static Instant waktuReferensiRencana(DeliveryTrip t) {
        if (t.getBerangkatPerkiraan() != null) {
            return t.getBerangkatPerkiraan();
        }
        return t.getDibuatPada();
    }

    private static boolean dalamRentang(Instant waktu, Instant awal, Instant akhir) {
        return waktu != null && !waktu.isBefore(awal) && waktu.isBefore(akhir);
    }

    private static BigDecimal safeZero(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private ZoneId zoneId() {
        String zone = (props != null && props.getSchedule() != null && props.getSchedule().getZone() != null)
                ? props.getSchedule().getZone()
                : "Asia/Jakarta";
        return ZoneId.of(zone);
    }

    private static final class HarianAcc {
        int trip = 0;
        BigDecimal km = BigDecimal.ZERO;
        BigDecimal kmBaseline = BigDecimal.ZERO;
        int dievaluasi = 0;
        int tepatWaktu = 0;
    }
}
