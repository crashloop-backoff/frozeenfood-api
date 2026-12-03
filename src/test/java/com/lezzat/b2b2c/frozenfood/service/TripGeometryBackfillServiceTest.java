package com.lezzat.b2b2c.frozenfood.service;

import com.lezzat.b2b2c.frozenfood.dto.response.TripResponse;
import com.lezzat.b2b2c.frozenfood.entity.Delivery;
import com.lezzat.b2b2c.frozenfood.entity.DeliveryTrip;
import com.lezzat.b2b2c.frozenfood.entity.TripStatus;
import com.lezzat.b2b2c.frozenfood.repository.DeliveryRepository;
import com.lezzat.b2b2c.frozenfood.repository.DeliveryTripRepository;
import com.lezzat.b2b2c.frozenfood.repository.EtaLogRepository;
import com.lezzat.b2b2c.frozenfood.repository.OrderRepository;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryProperties;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryStatusMachine;
import com.lezzat.b2b2c.frozenfood.service.core.RouteDistanceClient;
import com.lezzat.b2b2c.frozenfood.service.core.RouteDistanceClient.GeoJsonLineString;
import com.lezzat.b2b2c.frozenfood.service.core.RouteDistanceClient.TitikKoordinat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

class TripGeometryBackfillServiceTest {

    private static final ZoneId WIB = ZoneId.of("Asia/Jakarta");
    private static final Instant T0 = ZonedDateTime.of(2026, 11, 27, 10, 0, 0, 0, WIB).toInstant();

    private DeliveryTripRepository tripRepository;
    private RouteDistanceClient routeDistanceClient;
    private DeliveryProperties props;
    private MutableClock clock;
    private TripGeometryBackfillService backfillService;

    @BeforeEach
    void setUp() {
        tripRepository = mock(DeliveryTripRepository.class);
        routeDistanceClient = mock(RouteDistanceClient.class);
        props = new DeliveryProperties();
        props.getRouting().setEnabled(true);
        props.getRouting().setBackfillMaxPerRequest(3);
        clock = new MutableClock(T0, WIB);

        when(tripRepository.save(any(DeliveryTrip.class))).thenAnswer(inv -> inv.getArgument(0));
        backfillService = new TripGeometryBackfillService(tripRepository, routeDistanceClient, props, clock);
    }

    @Test
    void daftarTrips_tripTanpaGarisTerisiDanTidakMengubahJarakEtaAtauUrutanStop() {
        DeliveryRepository deliveryRepository = mock(DeliveryRepository.class);
        EtaLogRepository etaLogRepository = mock(EtaLogRepository.class);
        OrderRepository orderRepository = mock(OrderRepository.class);

        DeliveryTrip trip = buatTrip(TripStatus.DISETUJUI, null);
        BigDecimal jarakAwal = trip.getTotalJarakKm();
        Integer menitAwal = trip.getTotalMenit();
        Instant berangkatAwal = trip.getBerangkatPerkiraan();
        Instant pulangAwal = trip.getPulangPerkiraan();

        LocalDateTime etaStop1 = LocalDateTime.of(2026, 11, 27, 10, 15, 0);
        LocalDateTime etaStop2 = LocalDateTime.of(2026, 11, 27, 10, 32, 0);
        Delivery s1 = buatStop(trip, 1, -7.765, 110.372, etaStop1);
        Delivery s2 = buatStop(trip, 2, -7.785, 110.368, etaStop2);

        when(tripRepository.findAllByOrderByDibuatPadaDesc()).thenReturn(List.of(trip));
        when(deliveryRepository.findByTrip_IdTripInOrderByUrutanStopAsc(List.of(trip.getIdTrip())))
                .thenReturn(List.of(s1, s2));
        when(routeDistanceClient.route(anyList())).thenReturn(new GeoJsonLineString("LineString", List.of(
                List.of(110.371033, -7.756318),
                List.of(110.372000, -7.765000),
                List.of(110.368000, -7.785000),
                List.of(110.371033, -7.756318)
        )));

        TripLifecycleService lifecycle = new TripLifecycleService(
                tripRepository, deliveryRepository, etaLogRepository, orderRepository,
                props, clock, null, backfillService);

        List<TripResponse> hasil = lifecycle.daftarTrips(null, null);

        assertEquals(1, hasil.size());
        assertNotNull(hasil.get(0).garisRute());
        assertEquals("LineString", hasil.get(0).garisRute().type());
        assertEquals(4, hasil.get(0).garisRute().coordinates().size());
        assertNotNull(trip.getGarisRuteJson());

        // Verifikasi route() dipanggil sekali dengan urutan PP: toko -> stop1 -> stop2 -> toko
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<TitikKoordinat>> captor = ArgumentCaptor.forClass(List.class);
        verify(routeDistanceClient, times(1)).route(captor.capture());
        List<TitikKoordinat> titik = captor.getValue();
        assertEquals(4, titik.size());
        assertEquals(props.getStore().getLatitude(), titik.get(0).latitude(), 1e-6);
        assertEquals(-7.765, titik.get(1).latitude(), 1e-6);
        assertEquals(-7.785, titik.get(2).latitude(), 1e-6);
        assertEquals(props.getStore().getLatitude(), titik.get(3).latitude(), 1e-6);

        // Jarak, durasi, ETA, dan urutan stop tidak berubah
        assertEquals(jarakAwal, trip.getTotalJarakKm());
        assertEquals(menitAwal, trip.getTotalMenit());
        assertEquals(berangkatAwal, trip.getBerangkatPerkiraan());
        assertEquals(pulangAwal, trip.getPulangPerkiraan());
        assertEquals(1, s1.getUrutanStop());
        assertEquals(2, s2.getUrutanStop());
        assertEquals(etaStop1, s1.getEstimasiTiba());
        assertEquals(etaStop2, s2.getEstimasiTiba());

        // Baca kedua kali: trip sudah punya garis -> OSRM tidak dipanggil lagi
        List<TripResponse> hasilKedua = lifecycle.daftarTrips(null, null);
        assertNotNull(hasilKedua.get(0).garisRute());
        verify(routeDistanceClient, times(1)).route(anyList());
    }

    @Test
    void tripDenganGarisDibatalkanTanpaKoordinatAtauRoutingNonaktif_tidakMemicuClient() {
        String existingGeoJson = "{\"type\":\"LineString\",\"coordinates\":[[110.37,-7.75],[110.36,-7.79]]}";

        DeliveryTrip sudahAdaGaris = buatTrip(TripStatus.DISETUJUI, existingGeoJson);
        DeliveryTrip dibatalkan = buatTrip(TripStatus.DIBATALKAN, null);
        DeliveryTrip tanpaKoordinat = buatTrip(TripStatus.RENCANA, null);

        Map<UUID, List<Delivery>> stopsMap = new LinkedHashMap<>();
        stopsMap.put(sudahAdaGaris.getIdTrip(), List.of(buatStop(sudahAdaGaris, 1, -7.77, 110.37, null)));
        stopsMap.put(dibatalkan.getIdTrip(), List.of(buatStop(dibatalkan, 1, -7.78, 110.37, null)));
        stopsMap.put(tanpaKoordinat.getIdTrip(), List.of(buatStop(tanpaKoordinat, 1, null, null, null)));

        backfillService.backfillJikaPerlu(List.of(sudahAdaGaris, dibatalkan, tanpaKoordinat), stopsMap);

        verify(routeDistanceClient, never()).route(anyList());
        verify(tripRepository, never()).save(any());

        // Flag routing nonaktif -> juga tidak memanggil client walau trip layak
        props.getRouting().setEnabled(false);
        DeliveryTrip layak = buatTrip(TripStatus.RENCANA, null);
        backfillService.backfillJikaPerlu(layak, List.of(buatStop(layak, 1, -7.77, 110.37, null)));
        verify(routeDistanceClient, never()).route(anyList());
    }

    @Test
    void kegagalanClient_tidakMenggagalkanResponsDanTidakDiulangDalam5Menit() {
        DeliveryTrip tripNull = buatTrip(TripStatus.RENCANA, null);
        DeliveryTrip tripException = buatTrip(TripStatus.DISETUJUI, null);
        Delivery s1 = buatStop(tripNull, 1, -7.77, 110.37, null);
        Delivery s2 = buatStop(tripException, 1, -7.78, 110.36, null);

        Map<UUID, List<Delivery>> stopsMap = Map.of(
                tripNull.getIdTrip(), List.of(s1),
                tripException.getIdTrip(), List.of(s2)
        );

        when(routeDistanceClient.route(anyList()))
                .thenReturn(null)
                .thenThrow(new RuntimeException("OSRM error simulasi"));

        // Percobaan 1 pada T0 -> keduanya gagal tetapi tidak melempar exception
        assertDoesNotThrow(() -> backfillService.backfillJikaPerlu(List.of(tripNull, tripException), stopsMap));
        assertNull(tripNull.getGarisRuteJson());
        assertNull(tripException.getGarisRuteJson());
        verify(routeDistanceClient, times(2)).route(anyList());
        verify(tripRepository, never()).save(any());

        // 4 menit kemudian (masih dalam jendela 5 menit) -> tidak dicoba ulang
        clock.advanceSeconds(4 * 60);
        backfillService.backfillJikaPerlu(List.of(tripNull, tripException), stopsMap);
        verify(routeDistanceClient, times(2)).route(anyList());

        // Setelah 5 menit penuh (total +5 menit dari T0) -> boleh dicoba ulang dan berhasil
        clock.advanceSeconds(60);
        reset(routeDistanceClient);
        when(routeDistanceClient.route(anyList())).thenReturn(new GeoJsonLineString("LineString", List.of(
                List.of(110.371033, -7.756318),
                List.of(110.370000, -7.770000),
                List.of(110.371033, -7.756318)
        )));

        backfillService.backfillJikaPerlu(List.of(tripNull, tripException), stopsMap);
        verify(routeDistanceClient, times(2)).route(anyList());
        assertNotNull(tripNull.getGarisRuteJson());
        assertNotNull(tripException.getGarisRuteJson());
    }

    @Test
    void batasMaxPerRequestBerlakuKetat() {
        props.getRouting().setBackfillMaxPerRequest(2);

        List<DeliveryTrip> trips = new ArrayList<>();
        Map<UUID, List<Delivery>> stopsMap = new LinkedHashMap<>();
        for (int i = 0; i < 5; i++) {
            DeliveryTrip t = buatTrip(TripStatus.DISETUJUI, null);
            trips.add(t);
            stopsMap.put(t.getIdTrip(), List.of(buatStop(t, 1, -7.76 - i * 0.005, 110.37, null)));
        }

        when(routeDistanceClient.route(anyList())).thenReturn(new GeoJsonLineString("LineString", List.of(
                List.of(110.371033, -7.756318),
                List.of(110.370000, -7.765000),
                List.of(110.371033, -7.756318)
        )));

        // Permintaan 1: maksimal 2 trip diisi
        backfillService.backfillJikaPerlu(trips, stopsMap);
        verify(routeDistanceClient, times(2)).route(anyList());
        assertNotNull(trips.get(0).getGarisRuteJson());
        assertNotNull(trips.get(1).getGarisRuteJson());
        assertNull(trips.get(2).getGarisRuteJson());
        assertNull(trips.get(3).getGarisRuteJson());
        assertNull(trips.get(4).getGarisRuteJson());

        // Permintaan 2: 2 trip berikutnya diisi (trip 0 & 1 dilewati karena sudah punya garis)
        backfillService.backfillJikaPerlu(trips, stopsMap);
        verify(routeDistanceClient, times(4)).route(anyList());
        assertNotNull(trips.get(2).getGarisRuteJson());
        assertNotNull(trips.get(3).getGarisRuteJson());
        assertNull(trips.get(4).getGarisRuteJson());
    }

    private DeliveryTrip buatTrip(TripStatus status, String garisRuteJson) {
        return DeliveryTrip.builder()
                .idTrip(UUID.randomUUID())
                .nomorKurir(1)
                .status(status)
                .berangkatPerkiraan(T0)
                .pulangPerkiraan(T0.plusSeconds(3600))
                .totalJarakKm(new BigDecimal("12.50"))
                .totalMenit(45)
                .sumberRute("RUTE_ASLI")
                .garisRuteJson(garisRuteJson)
                .dibuatPada(T0)
                .build();
    }

    private Delivery buatStop(DeliveryTrip trip, int urutan, Double lat, Double lon, LocalDateTime estTiba) {
        return Delivery.builder()
                .idDelivery(UUID.randomUUID())
                .trip(trip)
                .urutanStop(urutan)
                .alamatTujuan("Jl. Uji #" + urutan)
                .latitudeTujuan(lat)
                .longitudeTujuan(lon)
                .pelaksana("MOTOR_TOKO")
                .statusDelivery(DeliveryStatusMachine.MENUNGGU_PICKUP)
                .jarakRuasKm(new BigDecimal("3.00"))
                .menitEstimasiRuas(8)
                .estimasiTiba(estTiba)
                .build();
    }

    private static final class MutableClock extends Clock {
        private Instant current;
        private final ZoneId zone;

        MutableClock(Instant initial, ZoneId zone) {
            this.current = initial;
            this.zone = zone;
        }

        void advanceSeconds(long seconds) {
            this.current = this.current.plusSeconds(seconds);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableClock(current, zone);
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
