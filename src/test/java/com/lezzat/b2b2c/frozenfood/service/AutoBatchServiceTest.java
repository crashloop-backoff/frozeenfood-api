package com.lezzat.b2b2c.frozenfood.service;

import com.lezzat.b2b2c.frozenfood.dto.response.AutoBatchResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryRouteResponse.GarisRute;
import com.lezzat.b2b2c.frozenfood.dto.response.SetujuiSemuaResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.SimulasiBatasRantaiDinginResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.TripResponse;
import com.lezzat.b2b2c.frozenfood.entity.Delivery;
import com.lezzat.b2b2c.frozenfood.entity.DeliveryTrip;
import com.lezzat.b2b2c.frozenfood.entity.Order;
import com.lezzat.b2b2c.frozenfood.entity.OrderItem;
import com.lezzat.b2b2c.frozenfood.entity.Product;
import com.lezzat.b2b2c.frozenfood.entity.ProductBatch;
import com.lezzat.b2b2c.frozenfood.entity.TripStatus;
import com.lezzat.b2b2c.frozenfood.exception.InvalidDeliveryRouteException;
import com.lezzat.b2b2c.frozenfood.exception.InvalidTripTransitionException;
import com.lezzat.b2b2c.frozenfood.repository.DeliveryRepository;
import com.lezzat.b2b2c.frozenfood.repository.DeliveryTripRepository;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryProperties;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryStatusMachine;
import com.lezzat.b2b2c.frozenfood.service.core.RouteDistanceClient;
import com.lezzat.b2b2c.frozenfood.service.core.RouteDistanceClient.GeoJsonLineString;
import com.lezzat.b2b2c.frozenfood.service.core.RouteDistanceClient.TableHasil;
import com.lezzat.b2b2c.frozenfood.service.core.RouteDistanceClient.TitikKoordinat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

class AutoBatchServiceTest {

    private static final ZoneId WIB = ZoneId.of("Asia/Jakarta");
    private static final Instant NOW = ZonedDateTime.of(2026, 11, 26, 10, 0, 0, 0, WIB).toInstant();

    private DeliveryTripRepository tripRepository;
    private DeliveryRepository deliveryRepository;
    private RouteDistanceClient routeDistanceClient;
    private DeliveryProperties props;
    private AutoBatchService service;

    @BeforeEach
    void setUp() {
        tripRepository = mock(DeliveryTripRepository.class);
        deliveryRepository = mock(DeliveryRepository.class);
        props = new DeliveryProperties();
        props.getUnit().setWeightToKg(1.0);
        props.getUnit().setVolumeToLiter(1.0);
        props.getRouting().setEnabled(false); // pakai fallback Haversine deterministik tanpa jaringan
        routeDistanceClient = new RouteDistanceClient(props);

        when(tripRepository.save(any(DeliveryTrip.class))).thenAnswer(inv -> {
            DeliveryTrip t = inv.getArgument(0);
            if (t.getIdTrip() == null) {
                t.setIdTrip(UUID.randomUUID());
            }
            return t;
        });
        when(deliveryRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));

        service = new AutoBatchService(
                tripRepository, deliveryRepository, routeDistanceClient, props, Clock.fixed(NOW, WIB));
    }

    @Test
    void rencanakanOtomatis_idempotenMenghapusRencanaLamaDanMenyimpanPrioritasSertaFallbackPerkiraan() {
        DeliveryTrip rencanaLama = DeliveryTrip.builder()
                .idTrip(UUID.randomUUID())
                .nomorKurir(1)
                .status(TripStatus.RENCANA)
                .build();
        DeliveryTrip tripDisetujui = DeliveryTrip.builder()
                .idTrip(UUID.randomUUID())
                .nomorKurir(2)
                .status(TripStatus.DISETUJUI)
                .build();

        Delivery d1 = buatDelivery("Jl. Utara 1", -7.74, 110.37, 2.0, 4.0, LocalDate.of(2026, 11, 29)); // exp <= 7 hari!
        d1.setTrip(rencanaLama);
        d1.setUrutanStop(1);

        Delivery d2 = buatDelivery("Jl. Utara 2", -7.742, 110.372, 2.0, 4.0, LocalDate.of(2027, 6, 1));
        Delivery dSudahDisetujui = buatDelivery("Jl. Selatan", -7.80, 110.37, 2.0, 4.0, LocalDate.of(2027, 6, 1));
        dSudahDisetujui.setTrip(tripDisetujui);

        // Simulasi panggilan ke-1 (ada rencanaLama) lalu panggilan ke-2 (menghapus trip RENCANA hasil ke-1)
        List<DeliveryTrip> simpananRencana = new ArrayList<>(List.of(rencanaLama));
        when(tripRepository.findByStatusForUpdate(TripStatus.RENCANA))
                .thenAnswer(inv -> new ArrayList<>(simpananRencana));
        doAnswer(inv -> {
            simpananRencana.clear();
            return null;
        }).when(tripRepository).deleteAll(anyIterable());
        when(tripRepository.save(any(DeliveryTrip.class))).thenAnswer(inv -> {
            DeliveryTrip t = inv.getArgument(0);
            if (t.getIdTrip() == null) {
                t.setIdTrip(UUID.randomUUID());
            }
            simpananRencana.add(t);
            return t;
        });

        when(deliveryRepository.findKandidatForUpdate(eq("MOTOR_TOKO"), anyCollection()))
                .thenReturn(List.of(d1, d2, dSudahDisetujui));
        when(deliveryRepository.findByTrip_IdTripInOrderByUrutanStopAsc(anyCollection()))
                .thenAnswer(inv -> List.of(d1));
        when(deliveryRepository.findAllByIdWithOrderItems(anyCollection()))
                .thenReturn(List.of(d1, d2, dSudahDisetujui));

        AutoBatchResponse res1 = service.rencanakanOtomatis();
        AutoBatchResponse res2 = service.rencanakanOtomatis();

        // Rencana lama dihapus pada tiap panggilan
        verify(tripRepository, times(2)).deleteAll(anyIterable());

        // Kedua panggilan menghasilkan struktur trip, jumlah pengiriman, dan jarak optimasi yang identik (idempoten)
        assertEquals(1, res1.trips().size());
        assertEquals(res1.trips().size(), res2.trips().size());
        assertEquals(2, res1.ringkasan().jumlahPengiriman());
        assertEquals(res1.ringkasan(), res2.ringkasan());
        assertEquals("PERKIRAAN", res1.trips().get(0).sumberRute());
        assertTrue(res1.peringatan().stream().anyMatch(p -> p.contains("estimasi garis lurus")));

        // dSudahDisetujui tidak boleh tersentuh (tetap di tripDisetujui)
        assertEquals(tripDisetujui, dSudahDisetujui.getTrip());

        // d1 (batch hampir kedaluwarsa dalam 3 hari) mendapat prioritas lebih tinggi daripada d2
        assertTrue(d1.getPrioritas() > d2.getPrioritas());
    }

    @Test
    void setujuiTrip_validBerubahDisetujui_danMenolak409BilaDeliverySudahBerubah() {
        DeliveryTrip trip = DeliveryTrip.builder()
                .idTrip(UUID.randomUUID())
                .nomorKurir(1)
                .status(TripStatus.RENCANA)
                .build();
        Delivery d1 = buatDelivery("Jl. Kaliurang", -7.75, 110.37, 2.0, 4.0, LocalDate.of(2027, 1, 1));
        d1.setTrip(trip);
        d1.setUrutanStop(1);

        when(tripRepository.findByIdForUpdate(trip.getIdTrip())).thenReturn(Optional.of(trip));
        when(deliveryRepository.findByTripIdForUpdate(trip.getIdTrip())).thenReturn(List.of(d1));

        Authentication admin = new UsernamePasswordAuthenticationToken(
                "admin@lezzat.com", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));

        TripResponse disetujui = service.setujuiTrip(trip.getIdTrip(), admin);
        assertEquals("DISETUJUI", disetujui.status());
        assertEquals("admin@lezzat.com", disetujui.disetujuiOleh());
        assertEquals(NOW, trip.getDisetujuiPada());

        // Kasus ditolak: delivery sudah DIBATALKAN saat mencoba setujui trip RENCANA lain
        DeliveryTrip trip2 = DeliveryTrip.builder()
                .idTrip(UUID.randomUUID())
                .nomorKurir(1)
                .status(TripStatus.RENCANA)
                .build();
        Delivery dBatal = buatDelivery("Jl. Batal", -7.75, 110.37, 2.0, 4.0, LocalDate.of(2027, 1, 1));
        dBatal.setTrip(trip2);
        dBatal.setStatusDelivery(DeliveryStatusMachine.DIBATALKAN);

        when(tripRepository.findByIdForUpdate(trip2.getIdTrip())).thenReturn(Optional.of(trip2));
        when(deliveryRepository.findByTripIdForUpdate(trip2.getIdTrip())).thenReturn(List.of(dBatal));

        InvalidTripTransitionException ex = assertThrows(
                InvalidTripTransitionException.class,
                () -> service.setujuiTrip(trip2.getIdTrip(), admin));
        assertTrue(ex.getMessage().contains("DIBATALKAN"));
        assertEquals(TripStatus.RENCANA, trip2.getStatus());
    }

    @Test
    void setujuiSemuaRencana_menyetujuiYangValidDanMelewatiYangTidakValid() {
        DeliveryTrip tripValid = DeliveryTrip.builder()
                .idTrip(UUID.randomUUID()).nomorKurir(1).status(TripStatus.RENCANA).build();
        DeliveryTrip tripTidakValid = DeliveryTrip.builder()
                .idTrip(UUID.randomUUID()).nomorKurir(2).status(TripStatus.RENCANA).build();

        Delivery dOk = buatDelivery("Jl. Valid", -7.75, 110.37, 2.0, 4.0, LocalDate.of(2027, 1, 1));
        dOk.setTrip(tripValid);
        dOk.setUrutanStop(1);

        Delivery dDiambilLain = buatDelivery("Jl. Lain", -7.76, 110.37, 2.0, 4.0, LocalDate.of(2027, 1, 1));
        dDiambilLain.setTrip(tripValid); // tidak lagi menunjuk ke tripTidakValid!

        when(tripRepository.findByStatusForUpdate(TripStatus.RENCANA))
                .thenReturn(List.of(tripValid, tripTidakValid));
        when(deliveryRepository.findByTripIdForUpdate(tripValid.getIdTrip())).thenReturn(List.of(dOk));
        when(deliveryRepository.findByTripIdForUpdate(tripTidakValid.getIdTrip())).thenReturn(List.of(dDiambilLain));

        Authentication admin = new UsernamePasswordAuthenticationToken(
                "admin@lezzat.com", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));

        SetujuiSemuaResponse res = service.setujuiSemuaRencana(admin);
        assertEquals(1, res.jumlahDisetujui());
        assertEquals(TripStatus.DISETUJUI, tripValid.getStatus());
        assertEquals(TripStatus.RENCANA, tripTidakValid.getStatus());
        assertEquals(1, res.peringatan().size());
    }

    @Test
    void rencanakanOtomatis_memanggilRouteSekaliPerTripMenyimpanGarisRuteDanTidakDipanggilUlangSaatSetujui() {
        RouteDistanceClient mockClient = mock(RouteDistanceClient.class);
        AutoBatchService svc = new AutoBatchService(
                tripRepository, deliveryRepository, mockClient, props, Clock.fixed(NOW, WIB));

        // 2 delivery masing-masing 10 kg (kapasitas motor 15 kg) -> pasti dipecah menjadi 2 trip
        Delivery d1 = buatDelivery("Jl. Utara", -7.740, 110.370, 10.0, 5.0, LocalDate.of(2027, 6, 1));
        Delivery d2 = buatDelivery("Jl. Selatan", -7.790, 110.365, 10.0, 5.0, LocalDate.of(2027, 6, 1));

        when(tripRepository.findByStatusForUpdate(TripStatus.RENCANA)).thenReturn(List.of());
        when(deliveryRepository.findKandidatForUpdate(eq("MOTOR_TOKO"), anyCollection()))
                .thenReturn(List.of(d1, d2));
        when(deliveryRepository.findAllByIdWithOrderItems(anyCollection()))
                .thenReturn(List.of(d1, d2));

        double[][] jarak = {
                {0.0, 2.5, 4.0},
                {2.5, 0.0, 5.5},
                {4.0, 5.5, 0.0}
        };
        double[][] durasi = {
                {0.0, 6.0, 10.0},
                {6.0, 0.0, 14.0},
                {10.0, 14.0, 0.0}
        };
        when(mockClient.table(anyList())).thenReturn(new TableHasil(jarak, durasi, "RUTE_ASLI"));
        when(mockClient.route(anyList())).thenAnswer(inv -> {
            List<TitikKoordinat> pts = inv.getArgument(0);
            List<List<Double>> coords = pts.stream()
                    .map(t -> List.of(t.longitude(), t.latitude()))
                    .toList();
            return new GeoJsonLineString("LineString", coords);
        });

        List<DeliveryTrip> tersimpan = new ArrayList<>();
        when(tripRepository.save(any(DeliveryTrip.class))).thenAnswer(inv -> {
            DeliveryTrip t = inv.getArgument(0);
            if (t.getIdTrip() == null) {
                t.setIdTrip(UUID.randomUUID());
            }
            tersimpan.add(t);
            return t;
        });

        AutoBatchResponse res = svc.rencanakanOtomatis();

        assertEquals(2, res.trips().size());
        // route(...) dipanggil tepat sekali per trip (2 trip -> 2 kali), dengan format PP toko -> stop -> toko
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<TitikKoordinat>> routeCaptor = ArgumentCaptor.forClass(List.class);
        verify(mockClient, times(2)).route(routeCaptor.capture());
        for (List<TitikKoordinat> pts : routeCaptor.getAllValues()) {
            assertEquals(3, pts.size());
            assertEquals(props.getStore().getLatitude(), pts.get(0).latitude(), 1e-6);
            assertEquals(props.getStore().getLongitude(), pts.get(0).longitude(), 1e-6);
            assertEquals(props.getStore().getLatitude(), pts.get(2).latitude(), 1e-6);
            assertEquals(props.getStore().getLongitude(), pts.get(2).longitude(), 1e-6);
        }

        // Entity menyimpan garisRuteJson dan TripResponse mendeserialisasi ke objek GarisRute
        for (int i = 0; i < 2; i++) {
            assertNotNull(tersimpan.get(i).getGarisRuteJson());
            GarisRute gr = res.trips().get(i).garisRute();
            assertNotNull(gr);
            assertEquals("LineString", gr.type());
            assertEquals(3, gr.coordinates().size());
            assertEquals("RUTE_ASLI", res.trips().get(i).sumberRute());
        }

        // Saat setujuiTrip, OSRM TIDAK dipanggil lagi dan garisRute tetap dimuat dari penyimpanan
        DeliveryTrip tripPertama = tersimpan.get(0);
        Delivery stopTripPertama = d1.getTrip() == tripPertama ? d1 : d2;
        when(tripRepository.findByIdForUpdate(tripPertama.getIdTrip())).thenReturn(Optional.of(tripPertama));
        when(deliveryRepository.findByTripIdForUpdate(tripPertama.getIdTrip())).thenReturn(List.of(stopTripPertama));
        Authentication admin = new UsernamePasswordAuthenticationToken(
                "admin@lezzat.com", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));

        TripResponse disetujui = svc.setujuiTrip(tripPertama.getIdTrip(), admin);
        assertNotNull(disetujui.garisRute());
        assertEquals("LineString", disetujui.garisRute().type());
        verify(mockClient, times(2)).route(anyList());
    }

    @Test
    void rencanakanOtomatis_saatRouteMengembalikanNullTripTetapTersimpanDanSumberRuteTidakBerubah() {
        RouteDistanceClient mockClient = mock(RouteDistanceClient.class);
        AutoBatchService svc = new AutoBatchService(
                tripRepository, deliveryRepository, mockClient, props, Clock.fixed(NOW, WIB));

        Delivery d1 = buatDelivery("Jl. Kaliurang", -7.745, 110.372, 2.0, 4.0, LocalDate.of(2027, 6, 1));
        when(tripRepository.findByStatusForUpdate(TripStatus.RENCANA)).thenReturn(List.of());
        when(deliveryRepository.findKandidatForUpdate(eq("MOTOR_TOKO"), anyCollection())).thenReturn(List.of(d1));
        when(deliveryRepository.findAllByIdWithOrderItems(anyCollection())).thenReturn(List.of(d1));

        when(mockClient.table(anyList())).thenReturn(new TableHasil(
                new double[][]{{0.0, 2.0}, {2.0, 0.0}},
                new double[][]{{0.0, 5.0}, {5.0, 0.0}},
                "RUTE_ASLI"
        ));
        when(mockClient.route(anyList())).thenReturn(null);

        ArgumentCaptor<DeliveryTrip> savedCaptor = ArgumentCaptor.forClass(DeliveryTrip.class);
        AutoBatchResponse res = svc.rencanakanOtomatis();

        assertEquals(1, res.trips().size());
        verify(mockClient, times(1)).route(anyList());
        verify(tripRepository, times(1)).save(savedCaptor.capture());

        assertNull(savedCaptor.getValue().getGarisRuteJson());
        assertNull(res.trips().get(0).garisRute());
        // Semantik sumberRute tetap mengikuti hasil tabel (RUTE_ASLI), tidak diubah menjadi PERKIRAAN
        assertEquals("RUTE_ASLI", res.trips().get(0).sumberRute());
    }

    @Test
    void rencanakanOtomatis_tripMultiStopMengirimUrutanFinalKeRouteDanEstimasiTibaMonoton() {
        RouteDistanceClient mockClient = mock(RouteDistanceClient.class);
        AutoBatchService svc = new AutoBatchService(
                tripRepository, deliveryRepository, mockClient, props, Clock.fixed(NOW, WIB));

        // 3 stop dalam 1 koridor selatan -> masuk 1 trip yang sama (1 kurir)
        props.getMotor().setDrivers(1);
        Delivery d1 = buatDelivery("Jl. Stop 1", -7.765, 110.371, 2.0, 4.0, LocalDate.of(2027, 6, 1));
        Delivery d2 = buatDelivery("Jl. Stop 2", -7.775, 110.371, 2.0, 4.0, LocalDate.of(2027, 6, 1));
        Delivery d3 = buatDelivery("Jl. Stop 3", -7.785, 110.371, 2.0, 4.0, LocalDate.of(2027, 6, 1));

        when(tripRepository.findByStatusForUpdate(TripStatus.RENCANA)).thenReturn(List.of());
        when(deliveryRepository.findKandidatForUpdate(eq("MOTOR_TOKO"), anyCollection()))
                .thenReturn(List.of(d1, d2, d3));
        when(deliveryRepository.findAllByIdWithOrderItems(anyCollection()))
                .thenReturn(List.of(d1, d2, d3));

        when(mockClient.table(anyList())).thenAnswer(inv -> {
            List<TitikKoordinat> pts = inv.getArgument(0);
            TableHasil fb = RouteDistanceClient.fallbackTableHaversine(pts, 1.3, 25.0);
            return new TableHasil(fb.jarakKm(), fb.durasiMenit(), "RUTE_ASLI");
        });
        when(mockClient.route(anyList())).thenAnswer(inv -> {
            List<TitikKoordinat> pts = inv.getArgument(0);
            List<List<Double>> coords = pts.stream()
                    .map(t -> List.of(t.longitude(), t.latitude()))
                    .toList();
            return new GeoJsonLineString("LineString", coords);
        });

        AutoBatchResponse res = svc.rencanakanOtomatis();

        assertEquals(1, res.trips().size());
        TripResponse trip = res.trips().get(0);
        assertEquals(3, trip.stops().size());

        // route() dipanggil sekali dengan [toko, stop1, stop2, stop3, toko] mengikuti urutan final stop
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<TitikKoordinat>> routeCaptor = ArgumentCaptor.forClass(List.class);
        verify(mockClient, times(1)).route(routeCaptor.capture());
        List<TitikKoordinat> sent = routeCaptor.getValue();
        assertEquals(5, sent.size());
        assertEquals(props.getStore().getLatitude(), sent.get(0).latitude(), 1e-6);
        assertEquals(trip.stops().get(0).latitudeTujuan(), sent.get(1).latitude(), 1e-6);
        assertEquals(trip.stops().get(1).latitudeTujuan(), sent.get(2).latitude(), 1e-6);
        assertEquals(trip.stops().get(2).latitudeTujuan(), sent.get(3).latitude(), 1e-6);
        assertEquals(props.getStore().getLatitude(), sent.get(4).latitude(), 1e-6);

        // TripResponse memuat garisRute yang dideserialisasi
        assertNotNull(trip.garisRute());
        assertEquals("LineString", trip.garisRute().type());
        assertEquals(5, trip.garisRute().coordinates().size());

        // Estimasi tiba pada TripResponse naik monoton dengan selisih tepat = menitEstimasiRuas + stopMinutes (5)
        for (int i = 1; i < trip.stops().size(); i++) {
            var prev = trip.stops().get(i - 1);
            var curr = trip.stops().get(i);
            assertFalse(curr.estimasiTiba().isBefore(prev.estimasiTiba()));
            long selisih = java.time.Duration.between(prev.estimasiTiba(), curr.estimasiTiba()).toMinutes();
            assertEquals(5L + curr.menitEstimasiRuas(), selisih);
        }
    }

    @Test
    void simulasiBatasRantaiDingin_tidakMenulisKeDbDanHanyaPanggilTableSatuKali() {
        RouteDistanceClient mockClient = mock(RouteDistanceClient.class);
        AutoBatchService svc = new AutoBatchService(
                tripRepository, deliveryRepository, mockClient, props, Clock.fixed(NOW, WIB));

        // 4 pengiriman searah Timur Laut (total 2.4 kg)
        Delivery d1 = buatDelivery("Jl. NE 1", -7.710, 110.405, 0.6, 1.0, LocalDate.of(2027, 6, 1));
        Delivery d2 = buatDelivery("Jl. NE 2", -7.690, 110.425, 0.6, 1.0, LocalDate.of(2027, 6, 1));
        Delivery d3 = buatDelivery("Jl. NE 3", -7.665, 110.445, 0.6, 1.0, LocalDate.of(2027, 6, 1));
        Delivery d4 = buatDelivery("Jl. NE 4", -7.640, 110.465, 0.6, 1.0, LocalDate.of(2027, 6, 1));
        List<Delivery> kandidat = List.of(d1, d2, d3, d4);

        when(deliveryRepository.findKandidatReadOnly(eq("MOTOR_TOKO"), anyCollection())).thenReturn(kandidat);
        when(deliveryRepository.findAllByIdWithOrderItems(anyCollection())).thenReturn(kandidat);
        when(mockClient.table(anyList())).thenAnswer(inv -> {
            List<TitikKoordinat> pts = inv.getArgument(0);
            TableHasil fb = RouteDistanceClient.fallbackTableHaversine(pts, 1.3, 25.0);
            return new TableHasil(fb.jarakKm(), fb.durasiMenit(), "RUTE_ASLI");
        });

        List<SimulasiBatasRantaiDinginResponse> hasil = svc.simulasiBatasRantaiDingin("60, 90, 120");

        assertEquals(3, hasil.size());
        assertEquals(60, hasil.get(0).batasMenit());
        assertEquals(90, hasil.get(1).batasMenit());
        assertEquals(120, hasil.get(2).batasMenit());

        // Batas 60 -> 2 trip; batas 120 -> 1 trip dengan totalKm lebih rendah dan paparan lebih tinggi
        assertEquals(2, hasil.get(0).jumlahTrip());
        assertEquals(1, hasil.get(2).jumlahTrip());
        assertTrue(hasil.get(2).totalKm().compareTo(hasil.get(0).totalKm()) < 0);
        assertTrue(hasil.get(0).paparanMaksMenit() <= 60);
        assertTrue(hasil.get(2).paparanMaksMenit() > 60 && hasil.get(2).paparanMaksMenit() <= 120);
        assertEquals(0, hasil.get(0).jumlahTidakTerjadwal());
        assertEquals(0, hasil.get(2).jumlahTidakTerjadwal());

        // Matriks jarak hanya dipanggil SATU KALI untuk 3 skenario, dan route() tidak dipanggil
        verify(mockClient, times(1)).table(anyList());
        verify(mockClient, never()).route(anyList());

        // ZERO penulisan atau locking ke database
        verify(deliveryRepository, never()).findKandidatForUpdate(any(), anyCollection());
        verify(deliveryRepository, never()).save(any());
        verify(deliveryRepository, never()).saveAll(any());
        verify(deliveryRepository, never()).flush();
        verifyNoInteractions(tripRepository);
    }

    @Test
    void simulasiBatasRantaiDingin_menolakLebihDariLimaNilaiAtauDiLuarRentang30Sampai240() {
        assertThrows(InvalidDeliveryRouteException.class,
                () -> service.simulasiBatasRantaiDingin("30,60,90,120,150,180"));
        assertThrows(InvalidDeliveryRouteException.class,
                () -> service.simulasiBatasRantaiDingin("29,60"));
        assertThrows(InvalidDeliveryRouteException.class,
                () -> service.simulasiBatasRantaiDingin("60,241"));
        assertThrows(InvalidDeliveryRouteException.class,
                () -> service.simulasiBatasRantaiDingin(""));
        assertThrows(InvalidDeliveryRouteException.class,
                () -> service.simulasiBatasRantaiDingin("60,abc"));

        verifyNoInteractions(deliveryRepository);
        verifyNoInteractions(tripRepository);
    }

    private Delivery buatDelivery(String alamat, double lat, double lon, double berat, double volume, LocalDate exp) {
        Product p = Product.builder()
                .idProduk("PRD-" + UUID.randomUUID().toString().substring(0, 5))
                .namaProduk("Frozen Nugget")
                .berat(BigDecimal.valueOf(berat))
                .volume(BigDecimal.valueOf(volume))
                .build();
        ProductBatch batch = ProductBatch.builder()
                .idProdBatch("B-" + UUID.randomUUID().toString().substring(0, 6))
                .product(p)
                .tanggalExp(exp)
                .build();
        OrderItem item = OrderItem.builder()
                .idOrderItem(UUID.randomUUID())
                .productBatch(batch)
                .quantity(1)
                .build();
        Order order = Order.builder()
                .idOrder(UUID.randomUUID())
                .items(List.of(item))
                .build();
        return Delivery.builder()
                .idDelivery(UUID.randomUUID())
                .order(order)
                .alamatTujuan(alamat)
                .latitudeTujuan(lat)
                .longitudeTujuan(lon)
                .pelaksana("MOTOR_TOKO")
                .statusDelivery(DeliveryStatusMachine.MENUNGGU_PICKUP)
                .createdAt(LocalDateTime.of(2026, 11, 26, 9, 30, 0))
                .build();
    }
}
