package com.lezzat.b2b2c.frozenfood.service;

import com.lezzat.b2b2c.frozenfood.dto.response.EtaCalibrationResponse;
import com.lezzat.b2b2c.frozenfood.entity.Delivery;
import com.lezzat.b2b2c.frozenfood.entity.DeliveryTrip;
import com.lezzat.b2b2c.frozenfood.entity.EtaBucket;
import com.lezzat.b2b2c.frozenfood.entity.EtaLog;
import com.lezzat.b2b2c.frozenfood.entity.TripStatus;
import com.lezzat.b2b2c.frozenfood.repository.DeliveryRepository;
import com.lezzat.b2b2c.frozenfood.repository.DeliveryTripRepository;
import com.lezzat.b2b2c.frozenfood.repository.EtaCalibrationRepository;
import com.lezzat.b2b2c.frozenfood.repository.EtaLogRepository;
import com.lezzat.b2b2c.frozenfood.repository.OrderRepository;
import com.lezzat.b2b2c.frozenfood.service.EtaCalibrationService.HasilKalibrasiBucket;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryProperties;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryStatusMachine;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

class EtaCalibrationServiceTest {

    private static final ZoneId WIB = ZoneId.of("Asia/Jakarta");
    private static final Instant NOW = ZonedDateTime.of(2026, 11, 26, 14, 0, 0, 0, WIB).toInstant();

    @Test
    void bucketMalamMelewatiTengahMalamDanSemuaJamTerpetakanBenar() {
        // PAGI: 5-9
        assertEquals(EtaBucket.PAGI, EtaBucket.dariJam(5));
        assertEquals(EtaBucket.PAGI, EtaBucket.dariJam(9));
        // SIANG: 10-15
        assertEquals(EtaBucket.SIANG, EtaBucket.dariJam(10));
        assertEquals(EtaBucket.SIANG, EtaBucket.dariJam(15));
        // SORE: 16-19
        assertEquals(EtaBucket.SORE, EtaBucket.dariJam(16));
        assertEquals(EtaBucket.SORE, EtaBucket.dariJam(19));
        // MALAM: 20-4 melewati tengah malam
        assertEquals(EtaBucket.MALAM, EtaBucket.dariJam(20));
        assertEquals(EtaBucket.MALAM, EtaBucket.dariJam(23));
        assertEquals(EtaBucket.MALAM, EtaBucket.dariJam(0));
        assertEquals(EtaBucket.MALAM, EtaBucket.dariJam(2));
        assertEquals(EtaBucket.MALAM, EtaBucket.dariJam(4));
    }

    @Test
    void hitungFaktorBucket_sampelKurangDariLimaMengembalikanSatu() {
        List<EtaLog> empatLog = List.of(
                log(10, 15, 8),
                log(10, 16, 8),
                log(10, 18, 8),
                log(10, 20, 8)
        );
        HasilKalibrasiBucket hasil = EtaCalibrationService.hitungFaktorBucket(empatLog, 5, 0.6, 2.5);
        assertEquals(new BigDecimal("1.000"), hasil.faktor());
        assertEquals(4, hasil.jumlahSampel());
    }

    @Test
    void hitungFaktorBucket_medianBenarOutlierDiabaikanDanClampBerfungsi() {
        // Rasio valid: 1.0, 1.2, 1.4, 1.6, 2.0 -> median = 1.400
        // Ditambah 2 outlier: 1/10 = 0.1 (< 0.2) dan 60/10 = 6.0 (> 5.0) yang wajib diabaikan!
        List<EtaLog> logs = List.of(
                log(10, 10, 16), // 1.0
                log(10, 12, 16), // 1.2
                log(10, 14, 16), // 1.4
                log(10, 16, 16), // 1.6
                log(10, 20, 16), // 2.0
                log(10, 1, 16),  // 0.1 -> outlier!
                log(10, 60, 16)  // 6.0 -> outlier!
        );
        HasilKalibrasiBucket hasil = EtaCalibrationService.hitungFaktorBucket(logs, 5, 0.6, 2.5);
        assertEquals(5, hasil.jumlahSampel());
        assertEquals(new BigDecimal("1.400"), hasil.faktor());

        // Genap: 1.0, 1.2, 1.4, 1.6, 1.8, 2.0 -> median = (1.4 + 1.6)/2 = 1.500
        List<EtaLog> logsGenap = List.of(
                log(10, 10, 11), log(10, 12, 11), log(10, 14, 11),
                log(10, 16, 11), log(10, 18, 11), log(10, 20, 11)
        );
        HasilKalibrasiBucket genap = EtaCalibrationService.hitungFaktorBucket(logsGenap, 5, 0.6, 2.5);
        assertEquals(new BigDecimal("1.500"), genap.faktor());

        // Clamp bawah (0.4 -> 0.600)
        List<EtaLog> sangatCepat = List.of(
                log(10, 4, 22), log(10, 4, 23), log(10, 4, 0), log(10, 4, 1), log(10, 4, 3)
        );
        assertEquals(new BigDecimal("0.600"),
                EtaCalibrationService.hitungFaktorBucket(sangatCepat, 5, 0.6, 2.5).faktor());

        // Clamp atas (4.0 -> 2.500)
        List<EtaLog> sangatMacet = List.of(
                log(10, 40, 17), log(10, 40, 17), log(10, 40, 18), log(10, 40, 18), log(10, 40, 19)
        );
        assertEquals(new BigDecimal("2.500"),
                EtaCalibrationService.hitungFaktorBucket(sangatMacet, 5, 0.6, 2.5).faktor());
    }

    @Test
    void hitungUlangSemua_danTriggerOtomatisSaatSelesaiDelivery() {
        EtaCalibrationRepository calRepo = mock(EtaCalibrationRepository.class);
        EtaLogRepository etaLogRepo = mock(EtaLogRepository.class);
        DeliveryProperties props = new DeliveryProperties();
        Clock clock = Clock.fixed(NOW, WIB);

        when(calRepo.findAll()).thenReturn(List.of());
        when(calRepo.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        when(etaLogRepo.findByDicatatPadaGreaterThanEqual(any())).thenReturn(List.of(
                log(10, 15, 22), log(10, 15, 23), log(10, 15, 0), log(10, 15, 1), log(10, 15, 4) // 5 sampel MALAM
        ));

        EtaCalibrationService calService = new EtaCalibrationService(calRepo, etaLogRepo, props, clock);
        List<EtaCalibrationResponse> hasil = calService.hitungUlangSemua();

        assertEquals(4, hasil.size());
        EtaCalibrationResponse malam = hasil.stream()
                .filter(r -> "MALAM".equals(r.bucket())).findFirst().orElseThrow();
        assertEquals(new BigDecimal("1.500"), malam.faktor());
        assertEquals(5, malam.jumlahSampel());

        EtaCalibrationResponse pagi = hasil.stream()
                .filter(r -> "PAGI".equals(r.bucket())).findFirst().orElseThrow();
        assertEquals(new BigDecimal("1.000"), pagi.faktor());
        assertEquals(0, pagi.jumlahSampel());

        // Verifikasi TripLifecycleService.selesaikanDelivery memicu perbaruiBucketUntukJam
        DeliveryTripRepository tripRepo = mock(DeliveryTripRepository.class);
        DeliveryRepository deliveryRepo = mock(DeliveryRepository.class);
        OrderRepository orderRepo = mock(OrderRepository.class);
        EtaCalibrationService mockCal = mock(EtaCalibrationService.class);

        DeliveryTrip trip = DeliveryTrip.builder()
                .idTrip(UUID.randomUUID()).nomorKurir(1).status(TripStatus.BERJALAN)
                .berangkatAktual(NOW.minusSeconds(15 * 60)).sumberRute("RUTE_ASLI").build();
        Delivery stop = Delivery.builder()
                .idDelivery(UUID.randomUUID()).trip(trip).urutanStop(1)
                .statusDelivery(DeliveryStatusMachine.DALAM_PERJALANAN)
                .jarakRuasKm(new BigDecimal("4.00")).menitEstimasiRuas(10).build();

        when(deliveryRepo.findByIdWithOrderCustomerAndTrip(stop.getIdDelivery())).thenReturn(Optional.of(stop));
        when(deliveryRepo.findByTrip_IdTripOrderByUrutanStopAsc(trip.getIdTrip())).thenReturn(List.of(stop));
        when(tripRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(deliveryRepo.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));

        TripLifecycleService lifecycle = new TripLifecycleService(
                tripRepo, deliveryRepo, etaLogRepo, orderRepo, props, clock, mockCal);
        lifecycle.selesaikanDelivery(stop.getIdDelivery());

        // Jam berangkat = 13:45 WIB -> jam 13 (bucket SIANG)
        verify(mockCal, times(1)).perbaruiBucketUntukJam(13);
    }

    private EtaLog log(int estimasi, int aktual, int jamBerangkat) {
        return EtaLog.builder()
                .id(UUID.randomUUID())
                .jamBerangkat((short) jamBerangkat)
                .hariMinggu((short) 4)
                .jarakKm(new BigDecimal("4.00"))
                .estimasiMenit(estimasi)
                .aktualMenit(aktual)
                .dicatatPada(NOW.minusSeconds(3600))
                .build();
    }
}
