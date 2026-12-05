package com.lezzat.b2b2c.frozenfood.service;

import com.lezzat.b2b2c.frozenfood.dto.response.AlasanTidakDigabungResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.DeliverySelesaiResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryTrackingResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.TripResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.TripStopResponse;
import com.lezzat.b2b2c.frozenfood.entity.Delivery;
import com.lezzat.b2b2c.frozenfood.entity.DeliveryTrip;
import com.lezzat.b2b2c.frozenfood.entity.EtaBucket;
import com.lezzat.b2b2c.frozenfood.entity.EtaLog;
import com.lezzat.b2b2c.frozenfood.entity.Order;
import com.lezzat.b2b2c.frozenfood.entity.TripStatus;
import com.lezzat.b2b2c.frozenfood.exception.InvalidDeliveryStatusException;
import com.lezzat.b2b2c.frozenfood.exception.InvalidTripTransitionException;
import com.lezzat.b2b2c.frozenfood.repository.DeliveryRepository;
import com.lezzat.b2b2c.frozenfood.repository.DeliveryTripRepository;
import com.lezzat.b2b2c.frozenfood.repository.EtaLogRepository;
import com.lezzat.b2b2c.frozenfood.repository.OrderRepository;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryBatchPlanner;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryProperties;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryRoutePlanner;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryRoutePlanner.EstimasiStop;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryRoutePlanner.InputEstimasiStop;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryStatusMachine;
import com.lezzat.b2b2c.frozenfood.service.core.EtaSpeedCalculator;
import com.lezzat.b2b2c.frozenfood.service.core.RouteDistanceClient;
import com.lezzat.b2b2c.frozenfood.service.core.SmartDeliveryService;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class TripLifecycleService {

    private static final DateTimeFormatter JAM_MENIT = DateTimeFormatter.ofPattern("HH:mm");

    private final DeliveryTripRepository deliveryTripRepository;
    private final DeliveryRepository deliveryRepository;
    private final EtaLogRepository etaLogRepository;
    private final OrderRepository orderRepository;
    private final DeliveryProperties props;
    private final Clock clock;
    private final EtaCalibrationService etaCalibrationService;
    private final TripGeometryBackfillService tripGeometryBackfillService;

    @Autowired
    public TripLifecycleService(
            DeliveryTripRepository deliveryTripRepository,
            DeliveryRepository deliveryRepository,
            EtaLogRepository etaLogRepository,
            OrderRepository orderRepository,
            DeliveryProperties props,
            Clock clock,
            EtaCalibrationService etaCalibrationService,
            TripGeometryBackfillService tripGeometryBackfillService
    ) {
        this.deliveryTripRepository = deliveryTripRepository;
        this.deliveryRepository = deliveryRepository;
        this.etaLogRepository = etaLogRepository;
        this.orderRepository = orderRepository;
        this.props = props;
        this.clock = clock;
        this.etaCalibrationService = etaCalibrationService;
        this.tripGeometryBackfillService = tripGeometryBackfillService;
    }

    public TripLifecycleService(
            DeliveryTripRepository deliveryTripRepository,
            DeliveryRepository deliveryRepository,
            EtaLogRepository etaLogRepository,
            OrderRepository orderRepository,
            DeliveryProperties props,
            Clock clock,
            EtaCalibrationService etaCalibrationService
    ) {
        this(deliveryTripRepository, deliveryRepository, etaLogRepository, orderRepository,
                props, clock, etaCalibrationService, null);
    }

    public TripLifecycleService(
            DeliveryTripRepository deliveryTripRepository,
            DeliveryRepository deliveryRepository,
            EtaLogRepository etaLogRepository,
            OrderRepository orderRepository,
            DeliveryProperties props,
            Clock clock
    ) {
        this(deliveryTripRepository, deliveryRepository, etaLogRepository, orderRepository, props, clock, null, null);
    }

    @Transactional
    public List<TripResponse> daftarTrips(String status, LocalDate tanggal) {
        ZoneId zone = zoneId();
        List<DeliveryTrip> trips;
        if (status != null && !status.isBlank()) {
            TripStatus parsed = parseTripStatus(status);
            trips = deliveryTripRepository.findByStatusOrderByDibuatPadaDesc(parsed);
        } else {
            trips = deliveryTripRepository.findAllByOrderByDibuatPadaDesc();
        }

        if (tanggal != null) {
            Instant awalHari = tanggal.atStartOfDay(zone).toInstant();
            Instant akhirHari = tanggal.plusDays(1).atStartOfDay(zone).toInstant();
            trips = trips.stream()
                    .filter(t -> cocokTanggal(t, awalHari, akhirHari))
                    .toList();
        }

        if (trips.isEmpty()) {
            return List.of();
        }

        List<UUID> tripIds = trips.stream().map(DeliveryTrip::getIdTrip).toList();
        List<Delivery> semuaStops = deliveryRepository.findByTrip_IdTripInOrderByUrutanStopAsc(tripIds);
        Map<UUID, List<Delivery>> stopsByTrip = new LinkedHashMap<>();
        for (Delivery stop : semuaStops) {
            if (stop.getTrip() != null && stop.getTrip().getIdTrip() != null) {
                stopsByTrip.computeIfAbsent(stop.getTrip().getIdTrip(), k -> new ArrayList<>()).add(stop);
            }
        }

        if (tripGeometryBackfillService != null) {
            tripGeometryBackfillService.backfillJikaPerlu(trips, stopsByTrip);
        }

        // Diagnostik alasan tidak digabung hanya untuk trip berstatus RENCANA (read-only, tanpa OSRM)
        Map<UUID, List<AlasanTidakDigabungResponse>> alasanPerTripRencana =
                hitungDiagnostikRencana(trips, stopsByTrip, zone);

        List<TripResponse> hasil = new ArrayList<>(trips.size());
        for (DeliveryTrip trip : trips) {
            List<Delivery> stops = stopsByTrip.getOrDefault(trip.getIdTrip(), List.of());
            List<AlasanTidakDigabungResponse> alasanTrip = trip.getStatus() == TripStatus.RENCANA
                    ? alasanPerTripRencana.getOrDefault(trip.getIdTrip(), List.of())
                    : List.of();
            hasil.add(toTripResponse(trip, stops, List.of(), zone, alasanTrip));
        }
        return List.copyOf(hasil);
    }

    @Transactional
    public TripResponse mulaiTrip(UUID idTrip) {
        DeliveryTrip trip = findTripOrThrow(idTrip);
        if (trip.getStatus() != TripStatus.DISETUJUI) {
            throw new InvalidTripTransitionException(
                    "Perjalanan hanya dapat dimulai dari status DISETUJUI (status saat ini: "
                            + trip.getStatus() + ")");
        }

        List<Delivery> stops = deliveryRepository.findByTrip_IdTripOrderByUrutanStopAsc(idTrip);
        if (stops.isEmpty()) {
            throw new InvalidTripTransitionException(
                    "Perjalanan tidak dapat dimulai karena belum memiliki titik pengiriman");
        }

        for (Delivery stop : stops) {
            if (DeliveryStatusMachine.TERKIRIM.equals(stop.getStatusDelivery())
                    || DeliveryStatusMachine.DIBATALKAN.equals(stop.getStatusDelivery())) {
                throw new InvalidTripTransitionException(
                        "Perjalanan tidak dapat dimulai karena pengiriman " + stop.getIdDelivery()
                                + " sudah berstatus " + stop.getStatusDelivery());
            }
        }

        ZoneId zone = zoneId();
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        LocalDateTime nowWib = LocalDateTime.ofInstant(now, zone);
        DeliveryProperties.Motor motor = props.getMotor();
        int jamMulai = now.atZone(zone).getHour();
        double faktorKalibrasi = ambilFaktorKalibrasi(jamMulai);
        double kecepatanEfektif = EtaSpeedCalculator.kecepatanEfektif(jamMulai, faktorKalibrasi, props);
        int stopMenitEfektif = EtaSpeedCalculator.hitungMenitStop(motor.getStopMinutes(), faktorKalibrasi);

        List<InputEstimasiStop> inputs = siapkanInputEstimasi(stops, null, kecepatanEfektif, faktorKalibrasi);
        List<EstimasiStop> hasilEstimasi = DeliveryRoutePlanner.hitungEstimasiDariBerangkat(
                now, inputs, kecepatanEfektif, stopMenitEfektif);

        trip.setStatus(TripStatus.BERJALAN);
        trip.setBerangkatAktual(now);

        Map<UUID, EstimasiStop> estimasiById = new LinkedHashMap<>();
        for (EstimasiStop est : hasilEstimasi) {
            estimasiById.put(est.idDelivery(), est);
        }

        List<String> peringatan = new ArrayList<>();
        for (Delivery stop : stops) {
            EstimasiStop est = estimasiById.get(stop.getIdDelivery());
            stop.setStatusDelivery(DeliveryStatusMachine.DALAM_PERJALANAN);
            stop.setMenitEstimasiRuas(est.menitRuas());
            stop.setEstimasiTiba(LocalDateTime.ofInstant(est.estimasiTiba(), zone));
            stop.setUpdatedAt(nowWib);

            peringatan.addAll(evaluasiPeringatanStop(
                    stop, now, est.estimasiTiba(), motor.getMaxColdChainMinutes(), zone));

            sinkronOrderSaatBerjalan(stop);
        }

        Instant pulangPerkiraanBaru = hitungPulangPerkiraan(
                now, stops.get(stops.size() - 1), hasilEstimasi.get(hasilEstimasi.size() - 1).estimasiTiba(),
                trip.getTotalMenit());
        trip.setPulangPerkiraan(pulangPerkiraanBaru);

        deliveryRepository.saveAll(stops);
        DeliveryTrip savedTrip = deliveryTripRepository.save(trip);
        if (tripGeometryBackfillService != null) {
            tripGeometryBackfillService.backfillJikaPerlu(savedTrip, stops);
        }
        return toTripResponse(savedTrip, stops, peringatan, zone);
    }

    @Transactional
    public DeliverySelesaiResponse selesaikanDelivery(UUID idDelivery) {
        Delivery delivery = deliveryRepository.findByIdWithOrderCustomerAndTrip(idDelivery)
                .orElseThrow(() -> new EntityNotFoundException("Delivery dengan id " + idDelivery + " tidak ditemukan"));

        DeliveryTrip trip = delivery.getTrip();
        if (trip == null) {
            throw new InvalidTripTransitionException(
                    "Pengiriman " + idDelivery + " tidak tergabung dalam perjalanan (trip) mana pun");
        }
        if (trip.getStatus() != TripStatus.BERJALAN) {
            throw new InvalidTripTransitionException(
                    "Pengiriman hanya dapat diselesaikan saat perjalanan berstatus BERJALAN (status trip saat ini: "
                            + trip.getStatus() + ")");
        }
        if (DeliveryStatusMachine.TERKIRIM.equals(delivery.getStatusDelivery())
                || DeliveryStatusMachine.DIBATALKAN.equals(delivery.getStatusDelivery())
                || delivery.getAktualTiba() != null) {
            throw new InvalidTripTransitionException(
                    "Pengiriman " + idDelivery + " sudah berstatus " + delivery.getStatusDelivery()
                            + " dan tidak dapat diselesaikan lagi");
        }

        ZoneId zone = zoneId();
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        LocalDateTime nowWib = LocalDateTime.ofInstant(now, zone);
        DeliveryProperties.Motor motor = props.getMotor();

        List<Delivery> semuaStops = deliveryRepository.findByTrip_IdTripOrderByUrutanStopAsc(trip.getIdTrip());
        // Pastikan referensi objek target di dalam list konsisten
        Delivery target = semuaStops.stream()
                .filter(s -> s.getIdDelivery().equals(idDelivery))
                .findFirst()
                .orElse(delivery);

        Delivery stopSebelumnyaSelesai = cariStopSebelumnyaYangSelesai(semuaStops, target);
        Instant waktuMulaiRuas = (stopSebelumnyaSelesai != null && stopSebelumnyaSelesai.getAktualTiba() != null)
                ? stopSebelumnyaSelesai.getAktualTiba()
                : (trip.getBerangkatAktual() != null ? trip.getBerangkatAktual() : now);

        Delivery stopSebelumUrutan = cariStopSebelumUrutan(semuaStops, target);
        BigDecimal jarakRuasKm = resolveJarakRuasKm(target, stopSebelumUrutan);
        int estimasiMenitRuas = resolveMenitRuas(target, jarakRuasKm, motor.getAvgSpeedKmh());
        int aktualMenit = hitungAktualMenit(waktuMulaiRuas, now);

        ZonedDateTime waktuMulaiWib = waktuMulaiRuas.atZone(zone);
        String sumberRute = trip.getSumberRute() != null ? trip.getSumberRute() : target.getSumberJarak();

        target.setAktualTiba(now);
        target.setStatusDelivery(DeliveryStatusMachine.TERKIRIM);
        target.setUpdatedAt(nowWib);
        if (target.getOrder() != null) {
            Order order = target.getOrder();
            order.setStatus("SELESAI");
            orderRepository.save(order);
        }

        EtaLog etaLog = EtaLog.builder()
                .idDelivery(target.getIdDelivery())
                .idTrip(trip.getIdTrip())
                .jamBerangkat((short) waktuMulaiWib.getHour())
                .hariMinggu((short) waktuMulaiWib.getDayOfWeek().getValue())
                .jarakKm(jarakRuasKm)
                .estimasiMenit(estimasiMenitRuas)
                .aktualMenit(aktualMenit)
                .sumberRute(sumberRute)
                .dicatatPada(now)
                .build();
        etaLogRepository.save(etaLog);
        if (etaCalibrationService != null && props.getCalibration().isEnabled()) {
            etaCalibrationService.perbaruiBucketUntukJam(waktuMulaiWib.getHour());
        }

        // Stop tersisa dalam urutanStop asli (urutan TIDAK diubah)
        List<Delivery> stopTersisa = semuaStops.stream()
                .filter(s -> !s.getIdDelivery().equals(target.getIdDelivery()))
                .filter(s -> !sudahSelesaiAtauBatal(s))
                .toList();

        List<String> peringatan = new ArrayList<>();
        if (stopTersisa.isEmpty()) {
            trip.setStatus(TripStatus.SELESAI);
            trip.setSelesaiAktual(now);
        } else {
            int jamSekarang = now.atZone(zone).getHour();
            double faktorSekarang = ambilFaktorKalibrasi(jamSekarang);
            double kecepatanEfektif = EtaSpeedCalculator.kecepatanEfektif(jamSekarang, faktorSekarang, props);
            int stopMenitEfektif = EtaSpeedCalculator.hitungMenitStop(motor.getStopMinutes(), faktorSekarang);

            List<InputEstimasiStop> inputTersisa = siapkanInputEstimasi(
                    stopTersisa, target, kecepatanEfektif, faktorSekarang);
            List<EstimasiStop> estimasiBaru = DeliveryRoutePlanner.hitungUlangEstimasiStopTersisa(
                    now, inputTersisa, kecepatanEfektif, stopMenitEfektif);

            Map<UUID, EstimasiStop> estimasiMap = new LinkedHashMap<>();
            for (EstimasiStop est : estimasiBaru) {
                estimasiMap.put(est.idDelivery(), est);
            }

            Instant berangkatAktual = trip.getBerangkatAktual();
            for (Delivery s : stopTersisa) {
                EstimasiStop est = estimasiMap.get(s.getIdDelivery());
                s.setMenitEstimasiRuas(est.menitRuas());
                s.setEstimasiTiba(LocalDateTime.ofInstant(est.estimasiTiba(), zone));
                s.setUpdatedAt(nowWib);

                peringatan.addAll(evaluasiPeringatanStop(
                        s, berangkatAktual, est.estimasiTiba(), motor.getMaxColdChainMinutes(), zone));
            }

            Instant pulangPerkiraanBaru = hitungPulangPerkiraan(
                    berangkatAktual != null ? berangkatAktual : now,
                    stopTersisa.get(stopTersisa.size() - 1),
                    estimasiBaru.get(estimasiBaru.size() - 1).estimasiTiba(),
                    null);
            if (pulangPerkiraanBaru != null) {
                trip.setPulangPerkiraan(pulangPerkiraanBaru);
            }
        }

        deliveryRepository.saveAll(semuaStops);
        DeliveryTrip savedTrip = deliveryTripRepository.save(trip);

        return new DeliverySelesaiResponse(
                target.getIdDelivery(),
                target.getStatusDelivery(),
                toWibOffset(target.getAktualTiba(), zone),
                savedTrip.getIdTrip(),
                savedTrip.getStatus().name(),
                toWibOffset(savedTrip.getSelesaiAktual(), zone),
                semuaStops.stream().map(s -> toStopResponse(s, zone)).toList(),
                List.copyOf(peringatan)
        );
    }

    @Transactional
    public TripResponse batalkanTrip(UUID idTrip) {
        DeliveryTrip trip = findTripOrThrow(idTrip);
        if (trip.getStatus() != TripStatus.RENCANA && trip.getStatus() != TripStatus.DISETUJUI) {
            throw new InvalidTripTransitionException(
                    "Perjalanan hanya dapat dibatalkan saat berstatus RENCANA atau DISETUJUI (status saat ini: "
                            + trip.getStatus() + ")");
        }

        ZoneId zone = zoneId();
        LocalDateTime nowWib = LocalDateTime.ofInstant(clock.instant().truncatedTo(ChronoUnit.SECONDS), zone);
        List<Delivery> stops = deliveryRepository.findByTrip_IdTripOrderByUrutanStopAsc(idTrip);
        for (Delivery stop : stops) {
            stop.setTrip(null);
            stop.setUrutanStop(null);
            stop.setMenitEstimasiRuas(null);
            stop.setJarakRuasKm(null);
            stop.setUpdatedAt(nowWib);
        }

        trip.setStatus(TripStatus.DIBATALKAN);
        deliveryRepository.saveAll(stops);
        DeliveryTrip savedTrip = deliveryTripRepository.save(trip);
        return toTripResponse(savedTrip, List.of(), List.of(), zone);
    }

    @Transactional(readOnly = true)
    public DeliveryTrackingResponse getTracking(UUID idDelivery, Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new AccessDeniedException("Anda harus masuk terlebih dahulu untuk melihat pelacakan pengiriman");
        }

        Delivery delivery = deliveryRepository.findByIdWithOrderCustomerAndTrip(idDelivery)
                .orElseThrow(() -> new EntityNotFoundException("Delivery dengan id " + idDelivery + " tidak ditemukan"));

        boolean isAdmin = authentication.getAuthorities() != null
                && authentication.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));

        if (!isAdmin) {
            String ownerEmail = (delivery.getOrder() != null && delivery.getOrder().getCustomer() != null)
                    ? delivery.getOrder().getCustomer().getEmail()
                    : null;
            if (ownerEmail == null || !ownerEmail.equalsIgnoreCase(authentication.getName())) {
                throw new AccessDeniedException("Anda tidak memiliki akses untuk melihat pelacakan pengiriman ini");
            }
        }

        ZoneId zone = zoneId();
        Integer jumlahStopSebelumnya = null;
        if (delivery.getTrip() != null && delivery.getUrutanStop() != null) {
            if (sudahSelesaiAtauBatal(delivery)) {
                jumlahStopSebelumnya = 0;
            } else {
                List<Delivery> stopsTrip = deliveryRepository
                        .findByTrip_IdTripOrderByUrutanStopAsc(delivery.getTrip().getIdTrip());
                jumlahStopSebelumnya = hitungJumlahStopSebelumnya(stopsTrip, delivery.getUrutanStop());
            }
        }

        String sumberRute = (delivery.getTrip() != null && delivery.getTrip().getSumberRute() != null)
                ? delivery.getTrip().getSumberRute()
                : delivery.getSumberJarak();

        return new DeliveryTrackingResponse(
                delivery.getStatusDelivery(),
                delivery.getPelaksana(),
                toWibOffset(delivery.getSlotMulai(), zone),
                toWibOffset(delivery.getSlotSelesai(), zone),
                toWibOffset(delivery.getEstimasiTiba(), zone),
                delivery.getUrutanStop(),
                jumlahStopSebelumnya,
                toWibOffset(delivery.getAktualTiba(), zone),
                sumberRute
        );
    }

    /** Fungsi murni: menghitung durasi aktual dalam menit (pembulatan terdekat, minimal 0). */
    public static int hitungAktualMenit(Instant mulai, Instant selesai) {
        if (mulai == null || selesai == null) {
            return 0;
        }
        long detik = Duration.between(mulai, selesai).toSeconds();
        if (detik <= 0) {
            return 0;
        }
        return (int) Math.round(detik / 60.0);
    }

    /**
     * Fungsi murni: mengevaluasi peringatan rantai dingin (aturan sama dengan DeliveryRoutePlanner)
     * dan keterlambatan terhadap slot_selesai untuk satu stop.
     */
    public static List<String> evaluasiPeringatanStop(
            Delivery stop,
            Instant berangkatAktual,
            Instant estimasiTiba,
            int maxColdChainMinutes,
            ZoneId zone
    ) {
        List<String> peringatan = new ArrayList<>();
        if (stop == null || estimasiTiba == null) {
            return peringatan;
        }
        String labelStop = stop.getUrutanStop() != null ? "Stop #" + stop.getUrutanStop() : "Stop";
        if (DeliveryRoutePlanner.melebihiBatasRantaiDingin(berangkatAktual, estimasiTiba, maxColdChainMinutes)) {
            long menitDariBerangkat = (long) Math.ceil(Duration.between(berangkatAktual, estimasiTiba).toSeconds() / 60.0);
            peringatan.add(labelStop + " (pengiriman " + stop.getIdDelivery()
                    + "): perkiraan tiba melampaui batas rantai dingin (" + menitDariBerangkat
                    + " menit > " + maxColdChainMinutes + " menit dari waktu berangkat).");
        }
        if (stop.getSlotSelesai() != null && estimasiTiba.isAfter(stop.getSlotSelesai())) {
            String jamEstimasi = estimasiTiba.atZone(zone).format(JAM_MENIT);
            String jamBatas = stop.getSlotSelesai().atZone(zone).format(JAM_MENIT);
            peringatan.add(labelStop + " (pengiriman " + stop.getIdDelivery()
                    + "): perkiraan tiba (" + jamEstimasi
                    + " WIB) melampaui batas akhir slot pengiriman (" + jamBatas + " WIB).");
        }
        return peringatan;
    }

    /**
     * Fungsi murni: jumlah stop sebelum urutan target pada trip yang sama yang belum selesai.
     */
    public static int hitungJumlahStopSebelumnya(List<Delivery> stopsTrip, int urutanTarget) {
        if (stopsTrip == null || stopsTrip.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (Delivery s : stopsTrip) {
            if (s.getUrutanStop() != null
                    && s.getUrutanStop() < urutanTarget
                    && !sudahSelesaiAtauBatal(s)) {
                count++;
            }
        }
        return count;
    }

    private double ambilFaktorKalibrasi(int jamLokal) {
        if (etaCalibrationService == null) {
            return 1.0;
        }
        return etaCalibrationService.getFaktorUntukJam(jamLokal);
    }

    private List<InputEstimasiStop> siapkanInputEstimasi(
            List<Delivery> stops,
            Delivery titikAwalSebelumnya,
            double kecepatanEfektifKmh,
            double faktorKalibrasi
    ) {
        boolean adaProfilAtauKalibrasi = (props.getSpeedProfile() != null && !props.getSpeedProfile().isEmpty())
                || Math.abs(faktorKalibrasi - 1.0) > 1e-6;
        List<InputEstimasiStop> result = new ArrayList<>(stops.size());
        Delivery prev = titikAwalSebelumnya;
        for (Delivery stop : stops) {
            BigDecimal jarakKm = resolveJarakRuasKm(stop, prev);
            Integer menitRuas = stop.getMenitEstimasiRuas();
            if (jarakKm != null && (menitRuas == null || adaProfilAtauKalibrasi)) {
                menitRuas = EtaSpeedCalculator.hitungMenitPerjalanan(jarakKm, kecepatanEfektifKmh);
            } else if (menitRuas != null && adaProfilAtauKalibrasi) {
                menitRuas = EtaSpeedCalculator.hitungMenitStop(menitRuas, faktorKalibrasi);
            }
            result.add(new InputEstimasiStop(stop.getIdDelivery(), stop.getUrutanStop(), jarakKm, menitRuas));
            prev = stop;
        }
        return result;
    }

    private BigDecimal resolveJarakRuasKm(Delivery stop, Delivery stopSebelumnya) {
        if (stop.getJarakRuasKm() != null) {
            return stop.getJarakRuasKm();
        }
        if (stop.getLatitudeTujuan() == null || stop.getLongitudeTujuan() == null) {
            return null;
        }
        double asalLat;
        double asalLon;
        if (stopSebelumnya != null
                && stopSebelumnya.getLatitudeTujuan() != null
                && stopSebelumnya.getLongitudeTujuan() != null) {
            asalLat = stopSebelumnya.getLatitudeTujuan();
            asalLon = stopSebelumnya.getLongitudeTujuan();
        } else {
            asalLat = props.getStore().getLatitude();
            asalLon = props.getStore().getLongitude();
        }
        double km = SmartDeliveryService.haversineKm(
                asalLat, asalLon, stop.getLatitudeTujuan(), stop.getLongitudeTujuan())
                * props.getRoadDistanceFactor();
        return BigDecimal.valueOf(km).setScale(2, RoundingMode.HALF_UP);
    }

    private int resolveMenitRuas(Delivery stop, BigDecimal jarakKm, double avgSpeedKmh) {
        if (stop.getMenitEstimasiRuas() != null && stop.getMenitEstimasiRuas() >= 0) {
            return stop.getMenitEstimasiRuas();
        }
        return DeliveryRoutePlanner.hitungMenitPerjalanan(jarakKm, avgSpeedKmh);
    }

    private Instant hitungPulangPerkiraan(
            Instant berangkatAktual,
            Delivery stopTerakhir,
            Instant estimasiStopTerakhir,
            Integer fallbackTotalMenit
    ) {
        if (stopTerakhir != null && estimasiStopTerakhir != null
                && stopTerakhir.getLatitudeTujuan() != null
                && stopTerakhir.getLongitudeTujuan() != null) {
            double kmPulang = SmartDeliveryService.haversineKm(
                    stopTerakhir.getLatitudeTujuan(), stopTerakhir.getLongitudeTujuan(),
                    props.getStore().getLatitude(), props.getStore().getLongitude())
                    * props.getRoadDistanceFactor();
            BigDecimal jarakPulang = BigDecimal.valueOf(kmPulang).setScale(2, RoundingMode.HALF_UP);
            int menitPulang = DeliveryRoutePlanner.hitungMenitPerjalanan(jarakPulang, props.getMotor().getAvgSpeedKmh());
            return estimasiStopTerakhir.plus(Duration.ofMinutes(
                    Math.max(0, props.getMotor().getStopMinutes()) + menitPulang));
        }
        if (berangkatAktual != null && fallbackTotalMenit != null && fallbackTotalMenit >= 0) {
            return berangkatAktual.plus(Duration.ofMinutes(fallbackTotalMenit));
        }
        return estimasiStopTerakhir;
    }

    private Delivery cariStopSebelumnyaYangSelesai(List<Delivery> semuaStops, Delivery target) {
        Integer urutanTarget = target.getUrutanStop();
        if (urutanTarget != null) {
            Delivery kandidatUrutan = semuaStops.stream()
                    .filter(s -> !s.getIdDelivery().equals(target.getIdDelivery()))
                    .filter(s -> s.getAktualTiba() != null)
                    .filter(s -> s.getUrutanStop() != null && s.getUrutanStop() < urutanTarget)
                    .max(Comparator.comparing(Delivery::getUrutanStop))
                    .orElse(null);
            if (kandidatUrutan != null) {
                return kandidatUrutan;
            }
        }
        return semuaStops.stream()
                .filter(s -> !s.getIdDelivery().equals(target.getIdDelivery()))
                .filter(s -> s.getAktualTiba() != null)
                .max(Comparator.comparing(Delivery::getAktualTiba))
                .orElse(null);
    }

    private Delivery cariStopSebelumUrutan(List<Delivery> semuaStops, Delivery target) {
        if (target.getUrutanStop() == null) {
            return null;
        }
        return semuaStops.stream()
                .filter(s -> !s.getIdDelivery().equals(target.getIdDelivery()))
                .filter(s -> s.getUrutanStop() != null && s.getUrutanStop() < target.getUrutanStop())
                .max(Comparator.comparing(Delivery::getUrutanStop))
                .orElse(null);
    }

    private void sinkronOrderSaatBerjalan(Delivery stop) {
        if (stop.getOrder() == null) {
            return;
        }
        Order order = stop.getOrder();
        if ("DIBAYAR".equalsIgnoreCase(order.getStatus())
                || "LUNAS".equalsIgnoreCase(order.getStatus())
                || "DIPROSES".equalsIgnoreCase(order.getStatus())) {
            order.setStatus("DIKIRIM");
            orderRepository.save(order);
        }
    }

    private static boolean sudahSelesaiAtauBatal(Delivery delivery) {
        return DeliveryStatusMachine.TERKIRIM.equals(delivery.getStatusDelivery())
                || DeliveryStatusMachine.DIBATALKAN.equals(delivery.getStatusDelivery())
                || delivery.getAktualTiba() != null;
    }

    private boolean cocokTanggal(DeliveryTrip trip, Instant awalHari, Instant akhirHari) {
        Instant ref = trip.getBerangkatPerkiraan() != null
                ? trip.getBerangkatPerkiraan()
                : (trip.getBerangkatAktual() != null ? trip.getBerangkatAktual() : trip.getDibuatPada());
        return ref != null && !ref.isBefore(awalHari) && ref.isBefore(akhirHari);
    }

    private TripStatus parseTripStatus(String raw) {
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        try {
            return TripStatus.valueOf(normalized);
        } catch (IllegalArgumentException ex) {
            throw new InvalidDeliveryStatusException(
                    "Status trip '" + raw + "' tidak dikenal. Status yang valid: "
                            + Arrays.toString(TripStatus.values()));
        }
    }

    private DeliveryTrip findTripOrThrow(UUID idTrip) {
        return deliveryTripRepository.findById(idTrip)
                .orElseThrow(() -> new EntityNotFoundException("Perjalanan (trip) dengan id " + idTrip + " tidak ditemukan"));
    }

    private ZoneId zoneId() {
        String zone = (props != null && props.getSchedule() != null && props.getSchedule().getZone() != null)
                ? props.getSchedule().getZone()
                : "Asia/Jakarta";
        return ZoneId.of(zone);
    }

    private static OffsetDateTime toWibOffset(Instant instant, ZoneId zone) {
        return instant == null ? null : instant.atZone(zone).toOffsetDateTime();
    }

    private static OffsetDateTime toWibOffset(LocalDateTime localDateTime, ZoneId zone) {
        return localDateTime == null ? null : localDateTime.atZone(zone).toOffsetDateTime();
    }

    private Map<UUID, List<AlasanTidakDigabungResponse>> hitungDiagnostikRencana(
            List<DeliveryTrip> trips,
            Map<UUID, List<Delivery>> stopsByTrip,
            ZoneId zone
    ) {
        if (props == null || trips == null || trips.size() < 2) {
            return Map.of();
        }
        List<DeliveryBatchPlanner.TripTersimpanUntukDiagnostik> rencanaInputs = new ArrayList<>();
        for (DeliveryTrip trip : trips) {
            if (trip.getStatus() != TripStatus.RENCANA || trip.getIdTrip() == null) {
                continue;
            }
            List<Delivery> stops = stopsByTrip.getOrDefault(trip.getIdTrip(), List.of());
            if (stops.isEmpty()) {
                continue;
            }
            List<DeliveryBatchPlanner.Kandidat> kandidatStops = new ArrayList<>(stops.size());
            for (Delivery d : stops) {
                UUID idOrder = d.getOrder() != null ? d.getOrder().getIdOrder() : null;
                Instant createdAt = d.getCreatedAt() != null
                        ? d.getCreatedAt().atZone(zone).toInstant()
                        : trip.getBerangkatPerkiraan();
                kandidatStops.add(new DeliveryBatchPlanner.Kandidat(
                        d.getIdDelivery(),
                        idOrder,
                        d.getLatitudeTujuan(),
                        d.getLongitudeTujuan(),
                        BigDecimal.ZERO,
                        BigDecimal.ZERO,
                        d.getSlotMulai(),
                        d.getSlotSelesai(),
                        createdAt,
                        false
                ));
            }
            rencanaInputs.add(new DeliveryBatchPlanner.TripTersimpanUntukDiagnostik(
                    trip.getIdTrip(),
                    trip.getNomorKurir() != null ? trip.getNomorKurir() : 1,
                    trip.getBerangkatPerkiraan(),
                    trip.getBebanKg(),
                    trip.getBebanLiter(),
                    kandidatStops
            ));
        }
        if (rencanaInputs.size() < 2) {
            return Map.of();
        }

        Map<EtaBucket, Double> faktor = etaCalibrationService != null
                ? etaCalibrationService.getSemuaFaktorAktif()
                : Map.of();
        DeliveryBatchPlanner.Konfigurasi config = DeliveryBatchPlanner.Konfigurasi.dariProperties(props, faktor);
        List<DeliveryBatchPlanner.DiagnostikTripTersimpan> diagnostik =
                DeliveryBatchPlanner.diagnosisTripTersimpan(rencanaInputs, props.getRoadDistanceFactor(), config);
        if (diagnostik.isEmpty()) {
            return Map.of();
        }

        Map<UUID, List<AlasanTidakDigabungResponse>> perTrip = new LinkedHashMap<>();
        for (DeliveryBatchPlanner.DiagnostikTripTersimpan d : diagnostik) {
            AlasanTidakDigabungResponse resp = new AlasanTidakDigabungResponse(
                    d.idTripA(), d.idTripB(), d.kode().name(), d.pesan());
            perTrip.computeIfAbsent(d.idTripA(), k -> new ArrayList<>()).add(resp);
            perTrip.computeIfAbsent(d.idTripB(), k -> new ArrayList<>()).add(resp);
        }
        return perTrip;
    }

    private TripResponse toTripResponse(
            DeliveryTrip trip,
            List<Delivery> stops,
            List<String> peringatan,
            ZoneId zone
    ) {
        return toTripResponse(trip, stops, peringatan, zone, List.of());
    }

    private TripResponse toTripResponse(
            DeliveryTrip trip,
            List<Delivery> stops,
            List<String> peringatan,
            ZoneId zone,
            List<AlasanTidakDigabungResponse> alasanTidakDigabung
    ) {
        List<TripStopResponse> stopResponses = stops.stream()
                .map(s -> toStopResponse(s, zone))
                .toList();
        return new TripResponse(
                trip.getIdTrip(),
                trip.getNomorKurir(),
                trip.getStatus() != null ? trip.getStatus().name() : null,
                toWibOffset(trip.getBerangkatPerkiraan(), zone),
                toWibOffset(trip.getPulangPerkiraan(), zone),
                toWibOffset(trip.getBerangkatAktual(), zone),
                toWibOffset(trip.getSelesaiAktual(), zone),
                trip.getTotalJarakKm(),
                trip.getTotalMenit(),
                trip.getBebanKg(),
                trip.getBebanLiter(),
                trip.getSumberRute(),
                trip.getKmBaselineIndividual(),
                trip.getKmBaselineUrutanMasuk(),
                RouteDistanceClient.deserializeGarisRute(trip.getGarisRuteJson()),
                toWibOffset(trip.getDibuatPada(), zone),
                trip.getDisetujuiOleh(),
                toWibOffset(trip.getDisetujuiPada(), zone),
                stopResponses,
                List.copyOf(peringatan),
                alasanTidakDigabung != null ? List.copyOf(alasanTidakDigabung) : List.of()
        );
    }

    private TripStopResponse toStopResponse(Delivery d, ZoneId zone) {
        UUID idOrder = d.getOrder() != null ? d.getOrder().getIdOrder() : null;
        return new TripStopResponse(
                d.getIdDelivery(),
                idOrder,
                d.getUrutanStop(),
                d.getStatusDelivery(),
                d.getAlamatTujuan(),
                d.getLatitudeTujuan(),
                d.getLongitudeTujuan(),
                d.getJarakRuasKm(),
                d.getMenitEstimasiRuas(),
                toWibOffset(d.getEstimasiTiba(), zone),
                toWibOffset(d.getAktualTiba(), zone),
                toWibOffset(d.getSlotMulai(), zone),
                toWibOffset(d.getSlotSelesai(), zone),
                d.getPrioritas()
        );
    }
}
