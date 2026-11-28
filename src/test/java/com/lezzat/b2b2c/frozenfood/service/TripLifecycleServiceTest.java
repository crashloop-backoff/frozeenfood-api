package com.lezzat.b2b2c.frozenfood.service;

import com.lezzat.b2b2c.frozenfood.dto.response.DeliverySelesaiResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryTrackingResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.TripResponse;
import com.lezzat.b2b2c.frozenfood.entity.Customer;
import com.lezzat.b2b2c.frozenfood.entity.Delivery;
import com.lezzat.b2b2c.frozenfood.entity.DeliveryTrip;
import com.lezzat.b2b2c.frozenfood.entity.EtaLog;
import com.lezzat.b2b2c.frozenfood.entity.Order;
import com.lezzat.b2b2c.frozenfood.entity.TripStatus;
import com.lezzat.b2b2c.frozenfood.exception.InvalidDeliveryStatusException;
import com.lezzat.b2b2c.frozenfood.exception.InvalidTripTransitionException;
import com.lezzat.b2b2c.frozenfood.repository.DeliveryRepository;
import com.lezzat.b2b2c.frozenfood.repository.DeliveryTripRepository;
import com.lezzat.b2b2c.frozenfood.repository.EtaLogRepository;
import com.lezzat.b2b2c.frozenfood.repository.OrderRepository;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryProperties;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryStatusMachine;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.access.AccessDeniedException;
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
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

class TripLifecycleServiceTest {

    private static final ZoneId WIB = ZoneId.of("Asia/Jakarta");
    // Kamis, 26 Nov 2026 pukul 10:00:00 WIB (DayOfWeek = THURSDAY = 4)
    private static final Instant JAM_10_00 = ZonedDateTime.of(2026, 11, 26, 10, 0, 0, 0, WIB).toInstant();

    private DeliveryTripRepository tripRepository;
    private DeliveryRepository deliveryRepository;
    private EtaLogRepository etaLogRepository;
    private OrderRepository orderRepository;
    private DeliveryProperties props;

    @BeforeEach
    void setUp() {
        tripRepository = mock(DeliveryTripRepository.class);
        deliveryRepository = mock(DeliveryRepository.class);
        etaLogRepository = mock(EtaLogRepository.class);
        orderRepository = mock(OrderRepository.class);
        props = new DeliveryProperties();
        when(tripRepository.save(any(DeliveryTrip.class))).thenAnswer(inv -> inv.getArgument(0));
        when(deliveryRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        when(etaLogRepository.save(any(EtaLog.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private TripLifecycleService buatService(Instant waktuSekarang) {
        Clock clock = Clock.fixed(waktuSekarang, WIB);
        return new TripLifecycleService(
                tripRepository, deliveryRepository, etaLogRepository, orderRepository, props, clock);
    }

    @Test
    void mulaiTrip_dariDisetujui_berubahBerjalanDanHitungUlangEstimasiSemuaStop() {
        DeliveryTrip trip = buatTrip(TripStatus.DISETUJUI);
        Delivery s1 = buatStop(trip, 1, new BigDecimal("2.00"), 5, "budi@mail.com", "DIBAYAR");
        Delivery s2 = buatStop(trip, 2, new BigDecimal("5.00"), 12, "siti@mail.com", "DIBAYAR");

        when(tripRepository.findById(trip.getIdTrip())).thenReturn(Optional.of(trip));
        when(deliveryRepository.findByTrip_IdTripOrderByUrutanStopAsc(trip.getIdTrip())).thenReturn(List.of(s1, s2));

        TripLifecycleService service = buatService(JAM_10_00);
        TripResponse res = service.mulaiTrip(trip.getIdTrip());

        assertEquals("BERJALAN", res.status());
        assertEquals(JAM_10_00, trip.getBerangkatAktual());
        assertEquals(DeliveryStatusMachine.DALAM_PERJALANAN, s1.getStatusDelivery());
        assertEquals(DeliveryStatusMachine.DALAM_PERJALANAN, s2.getStatusDelivery());
        assertEquals("DIPROSES", s1.getOrder().getStatus());
        assertEquals("DIPROSES", s2.getOrder().getStatus());

        // Stop 1 = 10:00 + 5 menit = 10:05 WIB
        assertEquals(LocalDateTime.of(2026, 11, 26, 10, 5, 0), s1.getEstimasiTiba());
        // Stop 2 = 10:05 + 5 (stop) + 12 (ruas2) = 10:22 WIB
        assertEquals(LocalDateTime.of(2026, 11, 26, 10, 22, 0), s2.getEstimasiTiba());
        assertEquals(2, res.stops().size());
        assertTrue(res.peringatan().isEmpty());
    }

    @Test
    void mulaiTrip_dariStatusBukanDisetujui_melemparInvalidTripTransition() {
        for (TripStatus invalid : List.of(TripStatus.RENCANA, TripStatus.BERJALAN, TripStatus.SELESAI, TripStatus.DIBATALKAN)) {
            DeliveryTrip trip = buatTrip(invalid);
            when(tripRepository.findById(trip.getIdTrip())).thenReturn(Optional.of(trip));

            TripLifecycleService service = buatService(JAM_10_00);
            InvalidTripTransitionException ex = assertThrows(
                    InvalidTripTransitionException.class,
                    () -> service.mulaiTrip(trip.getIdTrip()));
            assertTrue(ex.getMessage().contains("DISETUJUI"));
        }
    }

    @Test
    void selesaikanDelivery_stopPertama_tulisEtaLogHitungUlangStopTersisaDanPeringatanRantaiDingin() {
        DeliveryTrip trip = buatTrip(TripStatus.BERJALAN);
        trip.setBerangkatAktual(JAM_10_00);
        trip.setSumberRute("RUTE_ASLI");

        Delivery s1 = buatStop(trip, 1, new BigDecimal("2.00"), 5, "budi@mail.com", "DIPROSES");
        s1.setStatusDelivery(DeliveryStatusMachine.DALAM_PERJALANAN);
        Delivery s2 = buatStop(trip, 2, new BigDecimal("8.00"), 20, "siti@mail.com", "DIPROSES");
        s2.setStatusDelivery(DeliveryStatusMachine.DALAM_PERJALANAN);
        // Slot selesai stop 2 pukul 10:55 WIB
        s2.setSlotSelesai(ZonedDateTime.of(2026, 11, 26, 10, 55, 0, 0, WIB).toInstant());

        when(deliveryRepository.findByIdWithOrderCustomerAndTrip(s1.getIdDelivery())).thenReturn(Optional.of(s1));
        when(deliveryRepository.findByTrip_IdTripOrderByUrutanStopAsc(trip.getIdTrip())).thenReturn(List.of(s1, s2));

        // Stop 1 baru selesai pukul 10:40 WIB (terlambat 35 menit -> 40 menit dari berangkat!)
        // Stop 2 estimasi baru: 10:40 + 5 (stop) + 20 (ruas2) = 11:05 WIB
        // 11:05 WIB = 65 menit dari 10:00 (> 60 menit batas rantai dingin) DAN > 10:55 (slotSelesai)!
        Instant jam1040 = ZonedDateTime.of(2026, 11, 26, 10, 40, 0, 0, WIB).toInstant();
        TripLifecycleService service = buatService(jam1040);

        DeliverySelesaiResponse res = service.selesaikanDelivery(s1.getIdDelivery());

        assertEquals(DeliveryStatusMachine.TERKIRIM, res.statusDelivery());
        assertEquals("SELESAI", s1.getOrder().getStatus());
        assertEquals(jam1040, s1.getAktualTiba());
        assertEquals("BERJALAN", res.statusTrip());
        assertNull(res.selesaiAktualTrip());

        // Urutan stop 2 tidak berubah, estimasi baru = 11:05 WIB
        assertEquals(2, s2.getUrutanStop());
        assertEquals(LocalDateTime.of(2026, 11, 26, 11, 5, 0), s2.getEstimasiTiba());

        // Verifikasi eta_log ditulis dengan data ruas 1 (dari berangkat_aktual)
        ArgumentCaptor<EtaLog> etaCaptor = ArgumentCaptor.forClass(EtaLog.class);
        verify(etaLogRepository, times(1)).save(etaCaptor.capture());
        EtaLog log = etaCaptor.getValue();
        assertEquals(s1.getIdDelivery(), log.getIdDelivery());
        assertEquals(trip.getIdTrip(), log.getIdTrip());
        assertEquals((short) 10, log.getJamBerangkat()); // 10:00 WIB
        assertEquals((short) 4, log.getHariMinggu());   // Kamis = 4
        assertEquals(new BigDecimal("2.00"), log.getJarakKm());
        assertEquals(5, log.getEstimasiMenit());
        assertEquals(40, log.getAktualMenit());
        assertEquals("RUTE_ASLI", log.getSumberRute());
        assertEquals(jam1040, log.getDicatatPada());

        // Peringatan rantai dingin DAN slot_selesai keduanya muncul
        assertTrue(res.peringatan().stream().anyMatch(p -> p.contains("rantai dingin") && p.contains("65 menit")),
                "Seharusnya ada peringatan rantai dingin: " + res.peringatan());
        assertTrue(res.peringatan().stream().anyMatch(p -> p.contains("slot pengiriman") && p.contains("10:55")),
                "Seharusnya ada peringatan slot_selesai: " + res.peringatan());
    }

    @Test
    void selesaikanDelivery_stopTerakhir_tripMenjadiSelesaiDanEtaLogDariStopSebelumnya() {
        DeliveryTrip trip = buatTrip(TripStatus.BERJALAN);
        trip.setBerangkatAktual(JAM_10_00);
        trip.setSumberRute("PERKIRAAN");

        Instant jam1010 = ZonedDateTime.of(2026, 11, 26, 10, 10, 0, 0, WIB).toInstant();
        Instant jam1028 = ZonedDateTime.of(2026, 11, 26, 10, 28, 0, 0, WIB).toInstant();

        Delivery s1 = buatStop(trip, 1, new BigDecimal("2.00"), 5, "budi@mail.com", "SELESAI");
        s1.setStatusDelivery(DeliveryStatusMachine.TERKIRIM);
        s1.setAktualTiba(jam1010);

        Delivery s2 = buatStop(trip, 2, new BigDecimal("5.00"), 12, "siti@mail.com", "DIPROSES");
        s2.setStatusDelivery(DeliveryStatusMachine.DALAM_PERJALANAN);

        when(deliveryRepository.findByIdWithOrderCustomerAndTrip(s2.getIdDelivery())).thenReturn(Optional.of(s2));
        when(deliveryRepository.findByTrip_IdTripOrderByUrutanStopAsc(trip.getIdTrip())).thenReturn(List.of(s1, s2));

        TripLifecycleService service = buatService(jam1028);
        DeliverySelesaiResponse res = service.selesaikanDelivery(s2.getIdDelivery());

        assertEquals(DeliveryStatusMachine.TERKIRIM, res.statusDelivery());
        assertEquals("SELESAI", res.statusTrip());
        assertEquals(TripStatus.SELESAI, trip.getStatus());
        assertEquals(jam1028, trip.getSelesaiAktual());
        assertNotNull(res.selesaiAktualTrip());
        assertTrue(res.peringatan().isEmpty());

        ArgumentCaptor<EtaLog> etaCaptor = ArgumentCaptor.forClass(EtaLog.class);
        verify(etaLogRepository).save(etaCaptor.capture());
        EtaLog log = etaCaptor.getValue();
        assertEquals(12, log.getEstimasiMenit());
        // Dari aktualTiba stop 1 (10:10) ke stop 2 (10:28) = 18 menit
        assertEquals(18, log.getAktualMenit());
        assertEquals("PERKIRAAN", log.getSumberRute());
    }

    @Test
    void selesaikanDelivery_bukanDiTripBerjalan_melemparInvalidTripTransition() {
        DeliveryTrip tripDisetujui = buatTrip(TripStatus.DISETUJUI);
        Delivery s1 = buatStop(tripDisetujui, 1, new BigDecimal("2.00"), 5, "budi@mail.com", "DIBAYAR");

        when(deliveryRepository.findByIdWithOrderCustomerAndTrip(s1.getIdDelivery())).thenReturn(Optional.of(s1));

        TripLifecycleService service = buatService(JAM_10_00);
        assertThrows(InvalidTripTransitionException.class, () -> service.selesaikanDelivery(s1.getIdDelivery()));
        verify(etaLogRepository, never()).save(any());
    }

    @Test
    void batalkanTrip_dariRencanaAtauDisetujui_melepasDelivery() {
        DeliveryTrip trip = buatTrip(TripStatus.DISETUJUI);
        Delivery s1 = buatStop(trip, 1, new BigDecimal("2.00"), 5, "budi@mail.com", "DIBAYAR");
        when(tripRepository.findById(trip.getIdTrip())).thenReturn(Optional.of(trip));
        when(deliveryRepository.findByTrip_IdTripOrderByUrutanStopAsc(trip.getIdTrip())).thenReturn(List.of(s1));

        TripLifecycleService service = buatService(JAM_10_00);
        TripResponse res = service.batalkanTrip(trip.getIdTrip());

        assertEquals("DIBATALKAN", res.status());
        assertTrue(res.stops().isEmpty());
        assertNull(s1.getTrip());
        assertNull(s1.getUrutanStop());
        assertNull(s1.getMenitEstimasiRuas());
        assertNull(s1.getJarakRuasKm());
    }

    @Test
    void batalkanTrip_dariBerjalanAtauSelesai_melemparInvalidTripTransition() {
        for (TripStatus invalid : List.of(TripStatus.BERJALAN, TripStatus.SELESAI, TripStatus.DIBATALKAN)) {
            DeliveryTrip trip = buatTrip(invalid);
            when(tripRepository.findById(trip.getIdTrip())).thenReturn(Optional.of(trip));

            TripLifecycleService service = buatService(JAM_10_00);
            assertThrows(InvalidTripTransitionException.class, () -> service.batalkanTrip(trip.getIdTrip()));
        }
    }

    @Test
    void daftarTrips_filterStatusDanTanggalWib() {
        DeliveryTrip tHariIni = buatTrip(TripStatus.BERJALAN);
        tHariIni.setBerangkatPerkiraan(JAM_10_00);
        DeliveryTrip tBesok = buatTrip(TripStatus.BERJALAN);
        tBesok.setBerangkatPerkiraan(ZonedDateTime.of(2026, 11, 27, 9, 0, 0, 0, WIB).toInstant());

        Delivery s1 = buatStop(tHariIni, 1, new BigDecimal("2.00"), 5, "budi@mail.com", "DIPROSES");
        when(tripRepository.findByStatusOrderByDibuatPadaDesc(TripStatus.BERJALAN))
                .thenReturn(List.of(tHariIni, tBesok));
        when(deliveryRepository.findByTrip_IdTripInOrderByUrutanStopAsc(List.of(tHariIni.getIdTrip())))
                .thenReturn(List.of(s1));

        TripLifecycleService service = buatService(JAM_10_00);
        List<TripResponse> hasil = service.daftarTrips("berjalan", LocalDate.of(2026, 11, 26));

        assertEquals(1, hasil.size());
        assertEquals(tHariIni.getIdTrip(), hasil.get(0).idTrip());
        assertEquals(1, hasil.get(0).stops().size());

        assertThrows(InvalidDeliveryStatusException.class,
                () -> service.daftarTrips("STATUS_NGACO", null));
    }

    @Test
    void getTracking_pemilikDanAdminDiizinkan_nonPemilikDitolak() {
        DeliveryTrip trip = buatTrip(TripStatus.BERJALAN);
        trip.setSumberRute("RUTE_ASLI");

        Delivery s1 = buatStop(trip, 1, new BigDecimal("2.00"), 5, "budi@mail.com", "SELESAI");
        s1.setStatusDelivery(DeliveryStatusMachine.TERKIRIM);
        s1.setAktualTiba(JAM_10_00);

        Delivery s2 = buatStop(trip, 2, new BigDecimal("4.00"), 10, "siti@mail.com", "DIPROSES");
        s2.setStatusDelivery(DeliveryStatusMachine.DALAM_PERJALANAN);
        s2.setEstimasiTiba(LocalDateTime.of(2026, 11, 26, 10, 20, 0));

        Delivery s3 = buatStop(trip, 3, new BigDecimal("3.00"), 8, "andi@mail.com", "DIPROSES");
        s3.setStatusDelivery(DeliveryStatusMachine.DALAM_PERJALANAN);
        s3.setEstimasiTiba(LocalDateTime.of(2026, 11, 26, 10, 33, 0));

        when(deliveryRepository.findByIdWithOrderCustomerAndTrip(s3.getIdDelivery())).thenReturn(Optional.of(s3));
        when(deliveryRepository.findByTrip_IdTripOrderByUrutanStopAsc(trip.getIdTrip()))
                .thenReturn(List.of(s1, s2, s3));

        TripLifecycleService service = buatService(JAM_10_00);

        // Pemilik s3 (andi@mail.com): s1 sudah TERKIRIM, s2 belum -> jumlahStopSebelumnya = 1
        Authentication pemilik = auth("andi@mail.com", "ROLE_B2C");
        DeliveryTrackingResponse trackPemilik = service.getTracking(s3.getIdDelivery(), pemilik);
        assertEquals(DeliveryStatusMachine.DALAM_PERJALANAN, trackPemilik.statusDelivery());
        assertEquals("MOTOR_TOKO", trackPemilik.jenisKurir());
        assertEquals(3, trackPemilik.urutanStop());
        assertEquals(1, trackPemilik.jumlahStopSebelumnya());
        assertEquals("RUTE_ASLI", trackPemilik.sumberRute());
        assertNotNull(trackPemilik.estimasiTiba());

        // ADMIN boleh akses siapa saja
        Authentication admin = auth("admin@lezzat.com", "ROLE_ADMIN");
        DeliveryTrackingResponse trackAdmin = service.getTracking(s3.getIdDelivery(), admin);
        assertEquals(3, trackAdmin.urutanStop());

        // Pelanggan lain (budi@mail.com) ditolak
        Authentication nonPemilik = auth("budi@mail.com", "ROLE_B2C");
        assertThrows(AccessDeniedException.class, () -> service.getTracking(s3.getIdDelivery(), nonPemilik));
    }

    @Test
    void daftarTripsDanMulaiTrip_memuatGarisRuteDariPenyimpanan() {
        String storedGeoJson = "{\"type\":\"LineString\",\"coordinates\":[[110.371033,-7.756318],[110.365,-7.7925],[110.371033,-7.756318]]}";

        DeliveryTrip tripDenganGaris = buatTrip(TripStatus.DISETUJUI);
        tripDenganGaris.setGarisRuteJson(storedGeoJson);
        DeliveryTrip tripTanpaGaris = buatTrip(TripStatus.DISETUJUI);
        tripTanpaGaris.setGarisRuteJson(null);

        Delivery s1 = buatStop(tripDenganGaris, 1, new BigDecimal("3.00"), 8, "budi@mail.com", "DIBAYAR");
        when(tripRepository.findAllByOrderByDibuatPadaDesc()).thenReturn(List.of(tripDenganGaris, tripTanpaGaris));
        when(deliveryRepository.findByTrip_IdTripInOrderByUrutanStopAsc(
                List.of(tripDenganGaris.getIdTrip(), tripTanpaGaris.getIdTrip())))
                .thenReturn(List.of(s1));

        TripLifecycleService service = buatService(JAM_10_00);
        List<TripResponse> daftar = service.daftarTrips(null, null);

        assertEquals(2, daftar.size());
        assertNotNull(daftar.get(0).garisRute());
        assertEquals("LineString", daftar.get(0).garisRute().type());
        assertEquals(3, daftar.get(0).garisRute().coordinates().size());
        assertEquals(List.of(110.371033, -7.756318), daftar.get(0).garisRute().coordinates().get(0));
        assertNull(daftar.get(1).garisRute());

        // mulaiTrip juga memuat garisRute dari nilai tersimpan
        when(tripRepository.findById(tripDenganGaris.getIdTrip())).thenReturn(Optional.of(tripDenganGaris));
        when(deliveryRepository.findByTrip_IdTripOrderByUrutanStopAsc(tripDenganGaris.getIdTrip()))
                .thenReturn(List.of(s1));
        TripResponse mulai = service.mulaiTrip(tripDenganGaris.getIdTrip());
        assertNotNull(mulai.garisRute());
        assertEquals("LineString", mulai.garisRute().type());
        assertEquals(3, mulai.garisRute().coordinates().size());
    }

    @Test
    void mulaiTripDanSelesaikanDelivery_tigaStop_estimasiTibaKumulatifMonoton() {
        DeliveryTrip trip = buatTrip(TripStatus.DISETUJUI);
        Delivery s1 = buatStop(trip, 1, new BigDecimal("6.00"), 15, "s1@mail.com", "DIBAYAR");
        Delivery s2 = buatStop(trip, 2, new BigDecimal("4.00"), 10, "s2@mail.com", "DIBAYAR");
        Delivery s3 = buatStop(trip, 3, new BigDecimal("5.00"), 12, "s3@mail.com", "DIBAYAR");

        when(tripRepository.findById(trip.getIdTrip())).thenReturn(Optional.of(trip));
        when(deliveryRepository.findByTrip_IdTripOrderByUrutanStopAsc(trip.getIdTrip())).thenReturn(List.of(s1, s2, s3));

        TripLifecycleService serviceMulai = buatService(JAM_10_00);
        TripResponse resMulai = serviceMulai.mulaiTrip(trip.getIdTrip());

        // Mulai pukul 10:00 -> Stop 1: 10:15, Stop 2: 10:15 + 5 + 10 = 10:30, Stop 3: 10:30 + 5 + 12 = 10:47
        assertEquals(3, resMulai.stops().size());
        assertEquals(LocalDateTime.of(2026, 11, 26, 10, 15, 0), s1.getEstimasiTiba());
        assertEquals(LocalDateTime.of(2026, 11, 26, 10, 30, 0), s2.getEstimasiTiba());
        assertEquals(LocalDateTime.of(2026, 11, 26, 10, 47, 0), s3.getEstimasiTiba());
        for (int i = 1; i < resMulai.stops().size(); i++) {
            assertFalse(resMulai.stops().get(i).estimasiTiba().isBefore(resMulai.stops().get(i - 1).estimasiTiba()));
        }

        // Stop 1 diselesaikan lebih awal pada 10:02 -> stop tersisa (2 & 3) dihitung ulang kumulatif dari 10:02:
        // Stop 2 = 10:02 + 5 + 10 = 10:17, Stop 3 = 10:17 + 5 + 12 = 10:34 (monoton naik setelah aktualTiba stop 1)
        Instant jam1002 = ZonedDateTime.of(2026, 11, 26, 10, 2, 0, 0, WIB).toInstant();
        when(deliveryRepository.findByIdWithOrderCustomerAndTrip(s1.getIdDelivery())).thenReturn(Optional.of(s1));
        TripLifecycleService serviceSelesai = buatService(jam1002);
        DeliverySelesaiResponse resSelesai = serviceSelesai.selesaikanDelivery(s1.getIdDelivery());

        assertEquals(jam1002, s1.getAktualTiba());
        assertEquals(LocalDateTime.of(2026, 11, 26, 10, 15, 0), s1.getEstimasiTiba()); // estimasi awal tetap utuh untuk metrik tepat waktu
        assertEquals(LocalDateTime.of(2026, 11, 26, 10, 17, 0), s2.getEstimasiTiba());
        assertEquals(LocalDateTime.of(2026, 11, 26, 10, 34, 0), s3.getEstimasiTiba());
        assertTrue(resSelesai.stops().get(1).estimasiTiba().isAfter(resSelesai.stops().get(0).aktualTiba()));
        assertTrue(resSelesai.stops().get(2).estimasiTiba().isAfter(resSelesai.stops().get(1).estimasiTiba()));
    }

    @Test
    void daftarTrips_mengisiAlasanTidakDigabungHanyaUntukTripRencana() {
        Instant jam1426 = ZonedDateTime.of(2026, 11, 27, 14, 26, 0, 0, WIB).toInstant();
        Instant jam1615 = ZonedDateTime.of(2026, 11, 27, 16, 15, 0, 0, WIB).toInstant();
        Instant slot1700 = ZonedDateTime.of(2026, 11, 27, 17, 0, 0, 0, WIB).toInstant();
        Instant slot1900 = ZonedDateTime.of(2026, 11, 27, 19, 0, 0, 0, WIB).toInstant();

        DeliveryTrip rencana1 = buatTrip(TripStatus.RENCANA);
        rencana1.setNomorKurir(1);
        rencana1.setBerangkatPerkiraan(jam1426);
        rencana1.setBebanKg(new BigDecimal("2.000"));
        rencana1.setBebanLiter(new BigDecimal("3.000"));

        DeliveryTrip rencana2 = buatTrip(TripStatus.RENCANA);
        rencana2.setNomorKurir(2);
        rencana2.setBerangkatPerkiraan(jam1615);
        rencana2.setBebanKg(new BigDecimal("1.000"));
        rencana2.setBebanLiter(new BigDecimal("1.500"));

        DeliveryTrip selesai = buatTrip(TripStatus.SELESAI);
        selesai.setNomorKurir(1);
        selesai.setBerangkatPerkiraan(jam1426);
        selesai.setBebanKg(new BigDecimal("1.000"));
        selesai.setBebanLiter(new BigDecimal("1.500"));

        Delivery sR1 = buatStop(rencana1, 1, new BigDecimal("4.00"), 10, "a@mail.com", "DIBAYAR");
        sR1.setLatitudeTujuan(-7.730);
        sR1.setLongitudeTujuan(110.390);

        Delivery sR2 = buatStop(rencana2, 1, new BigDecimal("6.00"), 15, "b@mail.com", "DIBAYAR");
        sR2.setLatitudeTujuan(-7.720);
        sR2.setLongitudeTujuan(110.398);
        sR2.setSlotMulai(slot1700);
        sR2.setSlotSelesai(slot1900);

        Delivery sSelesai = buatStop(selesai, 1, new BigDecimal("4.00"), 10, "c@mail.com", "SELESAI");
        sSelesai.setLatitudeTujuan(-7.728);
        sSelesai.setLongitudeTujuan(110.392);

        when(tripRepository.findAllByOrderByDibuatPadaDesc()).thenReturn(List.of(rencana1, rencana2, selesai));
        when(deliveryRepository.findByTrip_IdTripInOrderByUrutanStopAsc(anyCollection()))
                .thenReturn(List.of(sR1, sR2, sSelesai));

        TripLifecycleService service = buatService(jam1426);
        List<TripResponse> res = service.daftarTrips(null, null);

        assertEquals(3, res.size());
        TripResponse respR1 = res.stream().filter(t -> t.idTrip().equals(rencana1.getIdTrip())).findFirst().orElseThrow();
        TripResponse respR2 = res.stream().filter(t -> t.idTrip().equals(rencana2.getIdTrip())).findFirst().orElseThrow();
        TripResponse respSelesai = res.stream().filter(t -> t.idTrip().equals(selesai.getIdTrip())).findFirst().orElseThrow();

        assertEquals(1, respR1.alasanTidakDigabung().size());
        assertEquals("SLOT_BEDA_WAKTU", respR1.alasanTidakDigabung().get(0).kode());
        assertEquals(1, respR2.alasanTidakDigabung().size());
        assertEquals("SLOT_BEDA_WAKTU", respR2.alasanTidakDigabung().get(0).kode());
        assertTrue(respR1.alasanTidakDigabung().get(0).pesan().contains("17.00"));
        assertTrue(respR1.alasanTidakDigabung().get(0).pesan().contains("14.26"));
        // Trip non-RENCANA (SELESAI) tidak boleh memiliki alasanTidakDigabung
        assertTrue(respSelesai.alasanTidakDigabung().isEmpty());
    }

    private DeliveryTrip buatTrip(TripStatus status) {
        return DeliveryTrip.builder()
                .idTrip(UUID.randomUUID())
                .nomorKurir(1)
                .status(status)
                .berangkatPerkiraan(JAM_10_00)
                .dibuatPada(JAM_10_00)
                .sumberRute("RUTE_ASLI")
                .build();
    }

    private Delivery buatStop(
            DeliveryTrip trip,
            int urutan,
            BigDecimal jarakRuasKm,
            int menitRuas,
            String emailCustomer,
            String statusOrder
    ) {
        Customer customer = Customer.builder()
                .idUser(UUID.randomUUID())
                .nama("Pelanggan " + urutan)
                .email(emailCustomer)
                .tipeAkun("B2C")
                .build();
        Order order = Order.builder()
                .idOrder(UUID.randomUUID())
                .customer(customer)
                .tipeOrder("B2C")
                .status(statusOrder)
                .build();
        return Delivery.builder()
                .idDelivery(UUID.randomUUID())
                .order(order)
                .trip(trip)
                .urutanStop(urutan)
                .alamatTujuan("Jl. Pelanggan No. " + urutan)
                .latitudeTujuan(-7.76 - urutan * 0.01)
                .longitudeTujuan(110.37 + urutan * 0.01)
                .pelaksana("MOTOR_TOKO")
                .metodeDeliv("SAMEDAY")
                .statusDelivery(DeliveryStatusMachine.DISIAPKAN)
                .jarakRuasKm(jarakRuasKm)
                .menitEstimasiRuas(menitRuas)
                .prioritas(0)
                .build();
    }

    private Authentication auth(String email, String role) {
        return new UsernamePasswordAuthenticationToken(
                email, null, List.of(new SimpleGrantedAuthority(role)));
    }
}
