package com.lezzat.b2b2c.frozenfood.service;

import com.lezzat.b2b2c.frozenfood.dto.response.AlasanTidakDigabungResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.AutoBatchResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.RingkasanAutoBatchResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.SetujuiSemuaResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.SimulasiBatasRantaiDinginResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.TidakTerjadwalResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.TripResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.TripStopResponse;
import com.lezzat.b2b2c.frozenfood.entity.Delivery;
import com.lezzat.b2b2c.frozenfood.entity.DeliveryTrip;
import com.lezzat.b2b2c.frozenfood.entity.EtaBucket;
import com.lezzat.b2b2c.frozenfood.entity.Order;
import com.lezzat.b2b2c.frozenfood.entity.OrderItem;
import com.lezzat.b2b2c.frozenfood.entity.Product;
import com.lezzat.b2b2c.frozenfood.entity.ProductBatch;
import com.lezzat.b2b2c.frozenfood.entity.TripStatus;
import com.lezzat.b2b2c.frozenfood.exception.InvalidDeliveryRouteException;
import com.lezzat.b2b2c.frozenfood.exception.InvalidTripTransitionException;
import com.lezzat.b2b2c.frozenfood.repository.DeliveryRepository;
import com.lezzat.b2b2c.frozenfood.repository.DeliveryTripRepository;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryBatchPlanner;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryBatchPlanner.HasilRencana;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryBatchPlanner.Kandidat;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryBatchPlanner.Konfigurasi;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryBatchPlanner.RingkasanRencana;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryBatchPlanner.StopRencana;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryBatchPlanner.TripRencana;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryProperties;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryRoutePlanner;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryStatusMachine;
import com.lezzat.b2b2c.frozenfood.service.core.MuatanCalculator;
import com.lezzat.b2b2c.frozenfood.service.core.MuatanCalculator.ItemMuatan;
import com.lezzat.b2b2c.frozenfood.service.core.MuatanCalculator.Muatan;
import com.lezzat.b2b2c.frozenfood.service.core.RouteDistanceClient;
import com.lezzat.b2b2c.frozenfood.service.core.RouteDistanceClient.GeoJsonLineString;
import com.lezzat.b2b2c.frozenfood.service.core.RouteDistanceClient.TableHasil;
import com.lezzat.b2b2c.frozenfood.service.core.RouteDistanceClient.TitikKoordinat;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Orkestrasi perencana otomatis (auto-batching) dan persetujuan trip RENCANA -> DISETUJUI.
 * Menggunakan pessimistic lock (urutan konsisten: delivery_trips -> deliveries) untuk mencegah
 * race condition / rencana ganda saat dua admin memicu secara bersamaan.
 */
@Service
public class AutoBatchService {

    private static final String PELAKSANA_MOTOR = "MOTOR_TOKO";
    private static final List<String> STATUS_KANDIDAT = List.of(
            DeliveryStatusMachine.MENUNGGU_PICKUP,
            DeliveryStatusMachine.DISIAPKAN
    );
    private static final Set<TripStatus> STATUS_TRIP_TERIKAT_AKTIF = Set.of(
            TripStatus.DISETUJUI,
            TripStatus.BERJALAN,
            TripStatus.SELESAI
    );

    private final DeliveryTripRepository deliveryTripRepository;
    private final DeliveryRepository deliveryRepository;
    private final RouteDistanceClient routeDistanceClient;
    private final DeliveryProperties props;
    private final Clock clock;
    private final EtaCalibrationService etaCalibrationService;
    private final TripGeometryBackfillService tripGeometryBackfillService;

    @Autowired
    public AutoBatchService(
            DeliveryTripRepository deliveryTripRepository,
            DeliveryRepository deliveryRepository,
            RouteDistanceClient routeDistanceClient,
            DeliveryProperties props,
            Clock clock,
            EtaCalibrationService etaCalibrationService,
            TripGeometryBackfillService tripGeometryBackfillService
    ) {
        this.deliveryTripRepository = deliveryTripRepository;
        this.deliveryRepository = deliveryRepository;
        this.routeDistanceClient = routeDistanceClient;
        this.props = props;
        this.clock = clock;
        this.etaCalibrationService = etaCalibrationService;
        this.tripGeometryBackfillService = tripGeometryBackfillService;
    }

    public AutoBatchService(
            DeliveryTripRepository deliveryTripRepository,
            DeliveryRepository deliveryRepository,
            RouteDistanceClient routeDistanceClient,
            DeliveryProperties props,
            Clock clock,
            EtaCalibrationService etaCalibrationService
    ) {
        this(deliveryTripRepository, deliveryRepository, routeDistanceClient, props, clock, etaCalibrationService, null);
    }

    public AutoBatchService(
            DeliveryTripRepository deliveryTripRepository,
            DeliveryRepository deliveryRepository,
            RouteDistanceClient routeDistanceClient,
            DeliveryProperties props,
            Clock clock
    ) {
        this(deliveryTripRepository, deliveryRepository, routeDistanceClient, props, clock, null, null);
    }

    private static final int SIMULASI_MAX_NILAI = 5;
    private static final int SIMULASI_MIN_MENIT = 30;
    private static final int SIMULASI_MAX_MENIT = 240;

    private record PersiapanRencana(
            List<Kandidat> semuaKandidat,
            Set<String> peringatanMuatan,
            Map<UUID, Integer> indeksMatriks,
            TableHasil tableHasil
    ) {
    }

    /**
     * Simulasi sensitivitas batas rantai dingin secara read-only TANPA menulis atau mengunci data DB.
     * Matriks jarak OSRM dihitung satu kali saja untuk seluruh skenario batasMenit (maks 5 nilai, rentang 30-240).
     */
    @Transactional(readOnly = true)
    public List<SimulasiBatasRantaiDinginResponse> simulasiBatasRantaiDingin(String rawBatasMenit) {
        List<Integer> daftarBatas = parseDanValidasiBatasMenit(rawBatasMenit);

        ZoneId zone = zoneId();
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        LocalDate hariIniWib = LocalDate.ofInstant(now, zone);

        List<Delivery> rawDeliveries = deliveryRepository.findKandidatReadOnly(PELAKSANA_MOTOR, STATUS_KANDIDAT);
        if (rawDeliveries.isEmpty()) {
            return daftarBatas.stream()
                    .map(b -> new SimulasiBatasRantaiDinginResponse(
                            b, 0, java.math.BigDecimal.ZERO.setScale(2), 0, 0))
                    .toList();
        }

        List<UUID> ids = rawDeliveries.stream().map(Delivery::getIdDelivery).toList();
        List<Delivery> hydrated = deliveryRepository.findAllByIdWithOrderItems(ids);
        Map<UUID, Delivery> deliveryById = new LinkedHashMap<>();
        for (Delivery d : hydrated) {
            deliveryById.put(d.getIdDelivery(), d);
        }
        for (Delivery d : rawDeliveries) {
            deliveryById.putIfAbsent(d.getIdDelivery(), d);
        }

        List<Delivery> kandidatDeliveries = deliveryById.values().stream()
                .filter(d -> d.getTrip() == null || !STATUS_TRIP_TERIKAT_AKTIF.contains(d.getTrip().getStatus()))
                .toList();

        if (kandidatDeliveries.isEmpty()) {
            return daftarBatas.stream()
                    .map(b -> new SimulasiBatasRantaiDinginResponse(
                            b, 0, java.math.BigDecimal.ZERO.setScale(2), 0, 0))
                    .toList();
        }

        Map<EtaBucket, Double> faktorPerBucket = etaCalibrationService != null
                ? etaCalibrationService.getSemuaFaktorAktif()
                : Map.of();
        Konfigurasi configDasar = Konfigurasi.dariProperties(props, faktorPerBucket);
        PersiapanRencana persiapan = siapkanKandidatDanMatriks(
                kandidatDeliveries, configDasar, hariIniWib, now, zone);

        List<SimulasiBatasRantaiDinginResponse> hasilList = new ArrayList<>(daftarBatas.size());
        for (int batas : daftarBatas) {
            Konfigurasi cfgSkenario = configDasar.withMaxColdChainMinutes(batas);
            HasilRencana hasil = DeliveryBatchPlanner.rencanakan(
                    persiapan.semuaKandidat(),
                    persiapan.indeksMatriks(),
                    persiapan.tableHasil(),
                    cfgSkenario,
                    now
            );
            int paparanMaks = DeliveryBatchPlanner.hitungPaparanMaksMenit(hasil);
            hasilList.add(new SimulasiBatasRantaiDinginResponse(
                    batas,
                    hasil.ringkasan().jumlahTrip(),
                    hasil.ringkasan().kmOptimasi(),
                    paparanMaks,
                    hasil.tidakTerjadwal().size()
            ));
        }
        return List.copyOf(hasilList);
    }

    /** Mem-parse & memvalidasi parameter batasMenit (1..5 nilai bulat pada rentang 30..240). */
    public static List<Integer> parseDanValidasiBatasMenit(String rawBatasMenit) {
        if (rawBatasMenit == null || rawBatasMenit.isBlank()) {
            throw new InvalidDeliveryRouteException(
                    "Parameter batasMenit wajib diisi (1 sampai " + SIMULASI_MAX_NILAI
                            + " nilai antara " + SIMULASI_MIN_MENIT + "-" + SIMULASI_MAX_MENIT + " menit)");
        }
        String[] bagian = rawBatasMenit.split(",");
        if (bagian.length > SIMULASI_MAX_NILAI) {
            throw new InvalidDeliveryRouteException(
                    "Jumlah nilai batasMenit maksimal " + SIMULASI_MAX_NILAI
                            + " nilai (diterima " + bagian.length + ")");
        }
        List<Integer> hasil = new ArrayList<>(bagian.length);
        for (String tokenRaw : bagian) {
            String token = tokenRaw.trim();
            if (token.isEmpty()) {
                throw new InvalidDeliveryRouteException(
                        "Format batasMenit tidak valid: ditemukan nilai kosong di antara koma");
            }
            int nilai;
            try {
                nilai = Integer.parseInt(token);
            } catch (NumberFormatException ex) {
                throw new InvalidDeliveryRouteException(
                        "Nilai batasMenit '" + token + "' harus berupa bilangan bulat (menit)");
            }
            if (nilai < SIMULASI_MIN_MENIT || nilai > SIMULASI_MAX_MENIT) {
                throw new InvalidDeliveryRouteException(
                        "Nilai batasMenit " + nilai + " di luar rentang yang diizinkan ("
                                + SIMULASI_MIN_MENIT + "-" + SIMULASI_MAX_MENIT + " menit)");
            }
            hasil.add(nilai);
        }
        return List.copyOf(hasil);
    }

    private PersiapanRencana siapkanKandidatDanMatriks(
            List<Delivery> kandidatDeliveries,
            Konfigurasi config,
            LocalDate hariIniWib,
            Instant now,
            ZoneId zone
    ) {
        MuatanCalculator muatanCalc = new MuatanCalculator(
                props.getUnit().getWeightToKg(), props.getUnit().getVolumeToLiter());
        int batasHariExp = Math.max(0, props.getAutoBatch().getExpiryThresholdDays());

        List<Kandidat> semuaKandidat = new ArrayList<>(kandidatDeliveries.size());
        Set<String> peringatanMuatan = new LinkedHashSet<>();

        for (Delivery d : kandidatDeliveries) {
            List<ItemMuatan> items = itemsDariDelivery(d);
            Muatan muatan = muatanCalc.hitung(items);
            boolean dimensiKosong = DeliveryRoutePlanner.muatanTerhitungNolKarenaDataKosong(items, muatan);
            boolean hampirExp = adaBatchHampirKedaluwarsa(d, hariIniWib, batasHariExp);
            Instant createdAt = d.getCreatedAt() != null
                    ? d.getCreatedAt().atZone(zone).toInstant()
                    : now;
            UUID idOrder = d.getOrder() != null ? d.getOrder().getIdOrder() : null;

            semuaKandidat.add(new Kandidat(
                    d.getIdDelivery(),
                    idOrder,
                    d.getLatitudeTujuan(),
                    d.getLongitudeTujuan(),
                    muatan.beratKg(),
                    muatan.volumeLiter(),
                    d.getSlotMulai(),
                    d.getSlotSelesai(),
                    createdAt,
                    hampirExp,
                    dimensiKosong
            ));
            peringatanMuatan.addAll(muatan.peringatan());
        }

        List<Kandidat> kandidatBerkoordinatTerurut = DeliveryBatchPlanner.urutkanKandidat(
                semuaKandidat.stream()
                        .filter(k -> k.latitude() != null && k.longitude() != null
                                && Double.isFinite(k.latitude()) && Double.isFinite(k.longitude()))
                        .toList(),
                config,
                now
        );

        int jumlahUntukMatriks = Math.min(kandidatBerkoordinatTerurut.size(), config.maxDeliveries());
        Map<UUID, Integer> indeksMatriks = new LinkedHashMap<>();
        TableHasil tableHasil;

        if (jumlahUntukMatriks > 0) {
            List<TitikKoordinat> titik = new ArrayList<>(jumlahUntukMatriks + 1);
            titik.add(new TitikKoordinat(props.getStore().getLatitude(), props.getStore().getLongitude()));
            for (int i = 0; i < jumlahUntukMatriks; i++) {
                Kandidat k = kandidatBerkoordinatTerurut.get(i);
                indeksMatriks.put(k.idDelivery(), i + 1);
                titik.add(new TitikKoordinat(k.latitude(), k.longitude()));
            }
            tableHasil = routeDistanceClient.table(titik);
        } else {
            tableHasil = new TableHasil(new double[][]{{0.0}}, new double[][]{{0.0}}, "PERKIRAAN");
        }

        return new PersiapanRencana(semuaKandidat, peringatanMuatan, indeksMatriks, tableHasil);
    }

    /**
     * Menghitung rencana auto-batching dan menyimpannya sebagai trip berstatus RENCANA.
     * Idempoten: menghapus trip RENCANA lama beserta tautannya dalam transaksi yang sama sebelum menyimpan baru.
     */
    @Transactional
    public AutoBatchResponse rencanakanOtomatis() {
        ZoneId zone = zoneId();
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        LocalDateTime nowWib = LocalDateTime.ofInstant(now, zone);
        LocalDate hariIniWib = LocalDate.ofInstant(now, zone);

        // 1. Kunci secara konsisten (delivery_trips -> deliveries) agar tidak ada rencana ganda
        List<DeliveryTrip> tripRencanaLama = deliveryTripRepository.findByStatusForUpdate(TripStatus.RENCANA);
        List<Delivery> lockedDeliveries = deliveryRepository.findKandidatForUpdate(PELAKSANA_MOTOR, STATUS_KANDIDAT);

        // 2. Lepaskan tautan dan hapus trip RENCANA lama (idempoten)
        Set<UUID> idTripRencanaLama = new LinkedHashSet<>();
        for (DeliveryTrip t : tripRencanaLama) {
            idTripRencanaLama.add(t.getIdTrip());
        }
        if (!idTripRencanaLama.isEmpty()) {
            List<Delivery> terikatRencanaLama = deliveryRepository
                    .findByTrip_IdTripInOrderByUrutanStopAsc(idTripRencanaLama);
            for (Delivery d : terikatRencanaLama) {
                lepaskanDariTrip(d, nowWib);
            }
            for (Delivery d : lockedDeliveries) {
                if (d.getTrip() != null && idTripRencanaLama.contains(d.getTrip().getIdTrip())) {
                    lepaskanDariTrip(d, nowWib);
                }
            }
            deliveryRepository.saveAll(terikatRencanaLama);
            deliveryRepository.flush();
            deliveryTripRepository.deleteAll(tripRencanaLama);
            deliveryTripRepository.flush();
        }

        if (lockedDeliveries.isEmpty()) {
            return new AutoBatchResponse(
                    List.of(),
                    List.of(),
                    List.of(),
                    new RingkasanAutoBatchResponse(0, 0,
                            java.math.BigDecimal.ZERO.setScale(2),
                            java.math.BigDecimal.ZERO.setScale(2),
                            java.math.BigDecimal.ZERO.setScale(2),
                            java.math.BigDecimal.ZERO.setScale(2))
            );
        }

        // 3. Hydrate order -> items -> productBatch -> product & saring yang belum terikat trip aktif
        List<UUID> lockedIds = lockedDeliveries.stream().map(Delivery::getIdDelivery).toList();
        List<Delivery> hydrated = deliveryRepository.findAllByIdWithOrderItems(lockedIds);
        Map<UUID, Delivery> deliveryById = new LinkedHashMap<>();
        for (Delivery d : hydrated) {
            deliveryById.put(d.getIdDelivery(), d);
        }
        // Fallback untuk unit test mock bila findAllByIdWithOrderItems tidak mengembalikan sebagian
        for (Delivery d : lockedDeliveries) {
            deliveryById.putIfAbsent(d.getIdDelivery(), d);
        }

        List<Delivery> kandidatDeliveries = deliveryById.values().stream()
                .filter(d -> d.getTrip() == null || !STATUS_TRIP_TERIKAT_AKTIF.contains(d.getTrip().getStatus()))
                .toList();

        if (kandidatDeliveries.isEmpty()) {
            return new AutoBatchResponse(
                    List.of(),
                    List.of(),
                    List.of(),
                    new RingkasanAutoBatchResponse(0, 0,
                            java.math.BigDecimal.ZERO.setScale(2),
                            java.math.BigDecimal.ZERO.setScale(2),
                            java.math.BigDecimal.ZERO.setScale(2),
                            java.math.BigDecimal.ZERO.setScale(2))
            );
        }

        // 4-5. Konversi kandidat, muatan, flag kedaluwarsa, dan bangun matriks jarak satu kali
        Map<EtaBucket, Double> faktorPerBucket = etaCalibrationService != null
                ? etaCalibrationService.getSemuaFaktorAktif()
                : Map.of();
        Konfigurasi config = Konfigurasi.dariProperties(props, faktorPerBucket);
        PersiapanRencana persiapan = siapkanKandidatDanMatriks(
                kandidatDeliveries, config, hariIniWib, now, zone);
        Set<String> peringatanMuatan = persiapan.peringatanMuatan();

        // 6. Jalankan perencana murni
        HasilRencana hasil = DeliveryBatchPlanner.rencanakan(
                persiapan.semuaKandidat(), persiapan.indeksMatriks(), persiapan.tableHasil(), config, now);

        // 7. Simpan prioritas pada semua kandidat + simpan trip RENCANA & tautan delivery-nya
        List<Delivery> deliveryDiubah = new ArrayList<>();
        Set<UUID> deliverySudahDitandai = new LinkedHashSet<>();

        for (Map.Entry<UUID, Integer> entry : hasil.prioritasPerDelivery().entrySet()) {
            Delivery d = deliveryById.get(entry.getKey());
            if (d != null) {
                d.setPrioritas(entry.getValue());
                d.setUpdatedAt(nowWib);
                if (deliverySudahDitandai.add(d.getIdDelivery())) {
                    deliveryDiubah.add(d);
                }
            }
        }

        TitikKoordinat titikToko = new TitikKoordinat(
                props.getStore().getLatitude(), props.getStore().getLongitude());
        List<DeliveryTrip> savedTrips = new ArrayList<>(hasil.trips().size());
        List<List<Delivery>> stopsPerSavedTrip = new ArrayList<>(hasil.trips().size());
        for (TripRencana tr : hasil.trips()) {
            List<TitikKoordinat> titikTrip = new ArrayList<>(tr.stops().size() + 2);
            titikTrip.add(titikToko);
            for (StopRencana stop : tr.stops()) {
                Delivery d = deliveryById.get(stop.idDelivery());
                if (d != null && d.getLatitudeTujuan() != null && d.getLongitudeTujuan() != null
                        && Double.isFinite(d.getLatitudeTujuan()) && Double.isFinite(d.getLongitudeTujuan())) {
                    titikTrip.add(new TitikKoordinat(d.getLatitudeTujuan(), d.getLongitudeTujuan()));
                }
            }
            titikTrip.add(titikToko);

            GeoJsonLineString geometriRute = titikTrip.size() >= 3
                    ? routeDistanceClient.route(titikTrip)
                    : null;
            String garisRuteJson = RouteDistanceClient.serializeGeometry(geometriRute);

            DeliveryTrip entityTrip = DeliveryTrip.builder()
                    .nomorKurir(tr.nomorKurir())
                    .status(TripStatus.RENCANA)
                    .berangkatPerkiraan(tr.berangkatPerkiraan())
                    .pulangPerkiraan(tr.pulangPerkiraan())
                    .totalJarakKm(tr.totalJarakKm())
                    .totalMenit(tr.totalMenit())
                    .bebanKg(tr.bebanKg())
                    .bebanLiter(tr.bebanLiter())
                    .sumberRute(tr.sumberRute())
                    .kmBaselineIndividual(tr.kmBaselineIndividual())
                    .kmBaselineUrutanMasuk(tr.kmBaselineUrutanMasuk())
                    .garisRuteJson(garisRuteJson)
                    .dibuatPada(now)
                    .build();
            DeliveryTrip savedTrip = deliveryTripRepository.save(entityTrip);

            List<Delivery> stopsTrip = new ArrayList<>(tr.stops().size());
            for (StopRencana stop : tr.stops()) {
                Delivery d = deliveryById.get(stop.idDelivery());
                if (d != null) {
                    d.setTrip(savedTrip);
                    d.setUrutanStop(stop.urutanStop());
                    d.setJarakRuasKm(stop.jarakRuasKm());
                    d.setMenitEstimasiRuas(stop.menitEstimasiRuas());
                    d.setEstimasiTiba(LocalDateTime.ofInstant(stop.estimasiTiba(), zone));
                    d.setPrioritas(stop.prioritas());
                    d.setUpdatedAt(nowWib);
                    stopsTrip.add(d);
                    if (deliverySudahDitandai.add(d.getIdDelivery())) {
                        deliveryDiubah.add(d);
                    }
                }
            }
            savedTrips.add(savedTrip);
            stopsPerSavedTrip.add(stopsTrip);
        }

        if (!deliveryDiubah.isEmpty()) {
            deliveryRepository.saveAll(deliveryDiubah);
        }

        // Petakan diagnostik alasanTidakDigabung (berbasis indeks trip) ke UUID trip tersimpan
        List<AlasanTidakDigabungResponse> alasanTidakDigabungList = new ArrayList<>();
        Map<UUID, List<AlasanTidakDigabungResponse>> alasanPerTrip = new LinkedHashMap<>();
        if (hasil.alasanTidakDigabung() != null) {
            for (DeliveryBatchPlanner.DiagnostikTidakDigabung diag : hasil.alasanTidakDigabung()) {
                if (diag.indeksTripA() >= 0 && diag.indeksTripA() < savedTrips.size()
                        && diag.indeksTripB() >= 0 && diag.indeksTripB() < savedTrips.size()) {
                    UUID idA = savedTrips.get(diag.indeksTripA()).getIdTrip();
                    UUID idB = savedTrips.get(diag.indeksTripB()).getIdTrip();
                    AlasanTidakDigabungResponse item = new AlasanTidakDigabungResponse(
                            idA, idB, diag.kode().name(), diag.pesan());
                    alasanTidakDigabungList.add(item);
                    alasanPerTrip.computeIfAbsent(idA, k -> new ArrayList<>()).add(item);
                    alasanPerTrip.computeIfAbsent(idB, k -> new ArrayList<>()).add(item);
                }
            }
        }

        List<TripResponse> tripResponses = new ArrayList<>(savedTrips.size());
        for (int i = 0; i < savedTrips.size(); i++) {
            DeliveryTrip savedTrip = savedTrips.get(i);
            List<AlasanTidakDigabungResponse> alasanTrip = alasanPerTrip
                    .getOrDefault(savedTrip.getIdTrip(), List.of());
            tripResponses.add(toTripResponse(
                    savedTrip, stopsPerSavedTrip.get(i), List.of(), zone, alasanTrip));
        }

        Set<String> semuaPeringatan = new LinkedHashSet<>(hasil.peringatan());
        semuaPeringatan.addAll(peringatanMuatan);

        List<TidakTerjadwalResponse> tidakTerjadwalResponses = hasil.tidakTerjadwal().stream()
                .map(t -> new TidakTerjadwalResponse(
                        t.idDelivery(),
                        t.idOrder(),
                        t.alasan().name(),
                        t.keterangan()
                ))
                .toList();

        RingkasanRencana r = hasil.ringkasan();
        RingkasanAutoBatchResponse ringkasan = new RingkasanAutoBatchResponse(
                r.jumlahTrip(),
                r.jumlahPengiriman(),
                r.kmOptimasi(),
                r.kmBaselineIndividual(),
                r.kmBaselineUrutanMasuk(),
                r.persenHemat()
        );

        return new AutoBatchResponse(
                List.copyOf(tripResponses),
                tidakTerjadwalResponses,
                List.copyOf(semuaPeringatan),
                ringkasan,
                List.copyOf(alasanTidakDigabungList)
        );
    }

    /**
     * Menyetujui satu trip RENCANA -> DISETUJUI setelah memvalidasi ulang semua stop masih layak.
     */
    @Transactional
    public TripResponse setujuiTrip(UUID idTrip, Authentication authentication) {
        DeliveryTrip trip = deliveryTripRepository.findByIdForUpdate(idTrip)
                .orElseThrow(() -> new EntityNotFoundException("Perjalanan (trip) dengan id " + idTrip + " tidak ditemukan"));

        if (trip.getStatus() != TripStatus.RENCANA) {
            throw new InvalidTripTransitionException(
                    "Perjalanan hanya dapat disetujui dari status RENCANA (status saat ini: "
                            + trip.getStatus() + ")");
        }

        List<Delivery> stops = deliveryRepository.findByTripIdForUpdate(idTrip);
        String masalah = validasiKelayakanStopsUntukPersetujuan(trip, stops);
        if (masalah != null) {
            throw new InvalidTripTransitionException(masalah);
        }

        ZoneId zone = zoneId();
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        String admin = resolveNamaAdmin(authentication);

        trip.setStatus(TripStatus.DISETUJUI);
        trip.setDisetujuiOleh(admin);
        trip.setDisetujuiPada(now);
        DeliveryTrip saved = deliveryTripRepository.save(trip);
        if (tripGeometryBackfillService != null) {
            tripGeometryBackfillService.backfillJikaPerlu(saved, stops);
        }

        return toTripResponse(saved, stops, List.of(), zone);
    }

    /**
     * Menyetujui seluruh trip RENCANA yang seluruh stop-nya masih valid; trip yang tidak valid dilewati dengan peringatan.
     */
    @Transactional
    public SetujuiSemuaResponse setujuiSemuaRencana(Authentication authentication) {
        List<DeliveryTrip> rencanaList = deliveryTripRepository.findByStatusForUpdate(TripStatus.RENCANA);
        if (rencanaList.isEmpty()) {
            return new SetujuiSemuaResponse(0, List.of(), List.of());
        }

        ZoneId zone = zoneId();
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        String admin = resolveNamaAdmin(authentication);

        List<DeliveryTrip> tripDisetujui = new ArrayList<>();
        Map<UUID, List<Delivery>> stopsPerTrip = new LinkedHashMap<>();
        List<String> peringatan = new ArrayList<>();

        for (DeliveryTrip trip : rencanaList) {
            List<Delivery> stops = deliveryRepository.findByTripIdForUpdate(trip.getIdTrip());
            String masalah = validasiKelayakanStopsUntukPersetujuan(trip, stops);
            if (masalah != null) {
                peringatan.add("Trip " + trip.getIdTrip() + " dilewati: " + masalah);
                continue;
            }
            trip.setStatus(TripStatus.DISETUJUI);
            trip.setDisetujuiOleh(admin);
            trip.setDisetujuiPada(now);
            DeliveryTrip saved = deliveryTripRepository.save(trip);
            tripDisetujui.add(saved);
            stopsPerTrip.put(saved.getIdTrip(), stops);
        }

        if (tripGeometryBackfillService != null && !tripDisetujui.isEmpty()) {
            tripGeometryBackfillService.backfillJikaPerlu(tripDisetujui, stopsPerTrip);
        }

        List<TripResponse> disetujui = new ArrayList<>(tripDisetujui.size());
        for (DeliveryTrip saved : tripDisetujui) {
            List<Delivery> stops = stopsPerTrip.getOrDefault(saved.getIdTrip(), List.of());
            disetujui.add(toTripResponse(saved, stops, List.of(), zone));
        }

        return new SetujuiSemuaResponse(disetujui.size(), List.copyOf(disetujui), List.copyOf(peringatan));
    }

    /** Mengembalikan pesan error Bahasa Indonesia jika ada delivery yang tidak layak disetujui, atau null bila valid. */
    private String validasiKelayakanStopsUntukPersetujuan(DeliveryTrip trip, List<Delivery> stops) {
        if (stops == null || stops.isEmpty()) {
            return "Perjalanan tidak dapat disetujui karena belum memiliki titik pengiriman";
        }
        for (Delivery stop : stops) {
            if (stop.getTrip() == null || !trip.getIdTrip().equals(stop.getTrip().getIdTrip())) {
                return "Pengiriman " + stop.getIdDelivery()
                        + " sudah terikat pada perjalanan lain dan tidak lagi berada pada trip ini";
            }
            if (!PELAKSANA_MOTOR.equals(stop.getPelaksana())) {
                return "Pengiriman " + stop.getIdDelivery()
                        + " bukan pelaksana MOTOR_TOKO (" + stop.getPelaksana() + ")";
            }
            if (stop.getStatusDelivery() == null || !STATUS_KANDIDAT.contains(stop.getStatusDelivery())) {
                return "Pengiriman " + stop.getIdDelivery()
                        + " tidak lagi berstatus layak (status saat ini: " + stop.getStatusDelivery() + ")";
            }
            if (stop.getLatitudeTujuan() == null || stop.getLongitudeTujuan() == null
                    || !Double.isFinite(stop.getLatitudeTujuan()) || !Double.isFinite(stop.getLongitudeTujuan())) {
                return "Pengiriman " + stop.getIdDelivery() + " tidak memiliki koordinat tujuan yang valid";
            }
        }
        return null;
    }

    private static void lepaskanDariTrip(Delivery d, LocalDateTime nowWib) {
        d.setTrip(null);
        d.setUrutanStop(null);
        d.setMenitEstimasiRuas(null);
        d.setJarakRuasKm(null);
        d.setUpdatedAt(nowWib);
    }

    private static List<ItemMuatan> itemsDariDelivery(Delivery d) {
        List<ItemMuatan> items = new ArrayList<>();
        Order order = d.getOrder();
        if (order == null || order.getItems() == null) {
            return items;
        }
        for (OrderItem it : order.getItems()) {
            if (it == null || it.getProductBatch() == null || it.getProductBatch().getProduct() == null) {
                continue;
            }
            Product p = it.getProductBatch().getProduct();
            int qty = it.getQuantity() == null ? 0 : it.getQuantity();
            items.add(new ItemMuatan(p.getNamaProduk(), p.getBerat(), p.getVolume(), qty));
        }
        return items;
    }

    static boolean adaBatchHampirKedaluwarsa(Delivery d, LocalDate hariIniWib, int batasHari) {
        Order order = d.getOrder();
        if (order == null || order.getItems() == null) {
            return false;
        }
        LocalDate batasTanggal = hariIniWib.plusDays(batasHari);
        for (OrderItem it : order.getItems()) {
            if (it == null) {
                continue;
            }
            ProductBatch batch = it.getProductBatch();
            if (batch != null && batch.getTanggalExp() != null && !batch.getTanggalExp().isAfter(batasTanggal)) {
                return true;
            }
        }
        return false;
    }

    private static String resolveNamaAdmin(Authentication authentication) {
        if (authentication != null && authentication.getName() != null && !authentication.getName().isBlank()) {
            return authentication.getName();
        }
        return "ADMIN";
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

    private static OffsetDateTime toWibOffset(LocalDateTime ldt, ZoneId zone) {
        return ldt == null ? null : ldt.atZone(zone).toOffsetDateTime();
    }

    private TripResponse toTripResponse(
            DeliveryTrip trip,
            Collection<Delivery> stops,
            List<String> peringatan,
            ZoneId zone
    ) {
        return toTripResponse(trip, stops, peringatan, zone, List.of());
    }

    private TripResponse toTripResponse(
            DeliveryTrip trip,
            Collection<Delivery> stops,
            List<String> peringatan,
            ZoneId zone,
            List<AlasanTidakDigabungResponse> alasanTidakDigabung
    ) {
        List<TripStopResponse> stopResponses = stops.stream()
                .map(d -> new TripStopResponse(
                        d.getIdDelivery(),
                        d.getOrder() != null ? d.getOrder().getIdOrder() : null,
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
                ))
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
}
