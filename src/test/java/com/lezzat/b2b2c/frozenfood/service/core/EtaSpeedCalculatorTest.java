package com.lezzat.b2b2c.frozenfood.service.core;

import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryRouteResponse;
import com.lezzat.b2b2c.frozenfood.entity.Delivery;
import com.lezzat.b2b2c.frozenfood.entity.Order;
import com.lezzat.b2b2c.frozenfood.entity.OrderItem;
import com.lezzat.b2b2c.frozenfood.entity.Product;
import com.lezzat.b2b2c.frozenfood.entity.ProductBatch;
import com.lezzat.b2b2c.frozenfood.repository.DeliveryRepository;
import com.lezzat.b2b2c.frozenfood.service.EtaCalibrationService;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryProperties.SpeedSlot;
import com.lezzat.b2b2c.frozenfood.service.core.RouteDistanceClient.GeoJsonLineString;
import com.lezzat.b2b2c.frozenfood.service.core.RouteDistanceClient.TripHasil;
import com.lezzat.b2b2c.frozenfood.service.core.RouteDistanceClient.TripLeg;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EtaSpeedCalculatorTest {

    private static final ZoneId WIB = ZoneId.of("Asia/Jakarta");

    @Test
    void profilKecepatan_memilihKecepatanSesuaiJamDanBatasTengahMalam() {
        List<SpeedSlot> profil = List.of(
                new SpeedSlot(7, 9, 18.0),
                new SpeedSlot(16, 19, 18.0),
                new SpeedSlot(22, 4, 30.0)
        );

        // Batas pagi 07-09 inklusif
        assertEquals(25.0, EtaSpeedCalculator.kecepatanEfektif(6, 1.0, 25.0, profil), 0.001);
        assertEquals(18.0, EtaSpeedCalculator.kecepatanEfektif(7, 1.0, 25.0, profil), 0.001);
        assertEquals(18.0, EtaSpeedCalculator.kecepatanEfektif(9, 1.0, 25.0, profil), 0.001);
        assertEquals(25.0, EtaSpeedCalculator.kecepatanEfektif(10, 1.0, 25.0, profil), 0.001);

        // Batas sore 16-19 inklusif
        assertEquals(25.0, EtaSpeedCalculator.kecepatanEfektif(15, 1.0, 25.0, profil), 0.001);
        assertEquals(18.0, EtaSpeedCalculator.kecepatanEfektif(16, 1.0, 25.0, profil), 0.001);
        assertEquals(18.0, EtaSpeedCalculator.kecepatanEfektif(19, 1.0, 25.0, profil), 0.001);
        assertEquals(25.0, EtaSpeedCalculator.kecepatanEfektif(20, 1.0, 25.0, profil), 0.001);

        // Rentang melintasi tengah malam 22-4
        assertEquals(25.0, EtaSpeedCalculator.kecepatanEfektif(21, 1.0, 25.0, profil), 0.001);
        assertEquals(30.0, EtaSpeedCalculator.kecepatanEfektif(22, 1.0, 25.0, profil), 0.001);
        assertEquals(30.0, EtaSpeedCalculator.kecepatanEfektif(0, 1.0, 25.0, profil), 0.001);
        assertEquals(30.0, EtaSpeedCalculator.kecepatanEfektif(4, 1.0, 25.0, profil), 0.001);
        assertEquals(25.0, EtaSpeedCalculator.kecepatanEfektif(5, 1.0, 25.0, profil), 0.001);

        // Faktor kalibrasi 1.5 memperlambat kecepatan efektif & memperbesar menit stop
        assertEquals(18.0 / 1.5, EtaSpeedCalculator.kecepatanEfektif(8, 1.5, 25.0, profil), 0.001);
        assertEquals(5, EtaSpeedCalculator.hitungMenitStop(5, 1.0));
        assertEquals(8, EtaSpeedCalculator.hitungMenitStop(5, 1.5)); // ceil(7.5) = 8
    }

    @Test
    void daftarKosongDanKalibrasiNonaktif_keluaranRuteIdentikPerilakuLama() {
        DeliveryRepository deliveryRepository = mock(DeliveryRepository.class);
        RouteDistanceClient routeDistanceClient = mock(RouteDistanceClient.class);
        EtaCalibrationService kalibrasiNonaktif = mock(EtaCalibrationService.class);
        when(kalibrasiNonaktif.getFaktorUntukJam(10)).thenReturn(1.0);

        DeliveryProperties propsKosong = new DeliveryProperties();
        propsKosong.getUnit().setWeightToKg(1.0);
        propsKosong.getUnit().setVolumeToLiter(1.0);
        propsKosong.setSpeedProfile(List.of());
        propsKosong.getCalibration().setEnabled(false);

        ZonedDateTime jam10 = ZonedDateTime.of(2026, 11, 22, 10, 0, 0, 0, WIB);

        Product product = Product.builder().idProduk("P1").namaProduk("Nugget")
                .berat(new BigDecimal("3.0")).volume(new BigDecimal("8.0")).build();
        ProductBatch batch = ProductBatch.builder().idProdBatch("B1").product(product).build();
        OrderItem item = OrderItem.builder().idOrderItem(UUID.randomUUID()).productBatch(batch).quantity(1).build();
        Order order = Order.builder().idOrder(UUID.randomUUID()).items(List.of(item)).build();
        Delivery d1 = Delivery.builder()
                .idDelivery(UUID.randomUUID()).order(order).alamatTujuan("Jl. Malioboro")
                .latitudeTujuan(-7.76).longitudeTujuan(110.375)
                .pelaksana("MOTOR_TOKO").statusDelivery(DeliveryStatusMachine.MENUNGGU_PICKUP).build();

        List<UUID> ids = List.of(d1.getIdDelivery());
        when(deliveryRepository.findAllById(ids)).thenReturn(List.of(d1));
        when(routeDistanceClient.trip(anyList())).thenReturn(Optional.of(new TripHasil(
                List.of(0, 1),
                List.of(new TripLeg(5000.0, 0), new TripLeg(5000.0, 0)),
                new GeoJsonLineString("LineString", List.of(List.of(110.37, -7.75), List.of(110.375, -7.76)))
        )));

        // Bandingkan constructor lama (tanpa kalibrasi) vs constructor baru dengan speedProfile kosong & kalibrasi 1.0
        DeliveryRoutePlanner plannerLama = new DeliveryRoutePlanner(deliveryRepository, routeDistanceClient, propsKosong);
        DeliveryRoutePlanner plannerBaru = new DeliveryRoutePlanner(
                deliveryRepository, routeDistanceClient, propsKosong, Clock.fixed(jam10.toInstant(), WIB), kalibrasiNonaktif);

        DeliveryRouteResponse resLama = plannerLama.rencanakanRute(ids, jam10);
        DeliveryRouteResponse resBaru = plannerBaru.rencanakanRute(ids, jam10);

        assertEquals(resLama, resBaru);
        // 5 km pada 25 km/jam = 12 menit, berangkat 10:20 -> tiba 10:32, pulang +5+12 = 29 menit -> 10:49
        assertEquals(12, resBaru.perjalanan().get(0).stops().get(0).menitDariBerangkat());
        assertEquals(LocalDateTime.of(2026, 11, 22, 10, 32, 0), resBaru.perjalanan().get(0).stops().get(0).estimasiTiba());
        assertEquals(29, resBaru.perjalanan().get(0).totalMenit());

        // Sekarang aktifkan profil jam sibuk 07-09 -> 18 km/jam: 5 km pada jam 08:20 = ceil(5*60/18) = 17 menit!
        propsKosong.setSpeedProfile(List.of(new SpeedSlot(7, 9, 18.0)));
        ZonedDateTime jam08 = ZonedDateTime.of(2026, 11, 22, 8, 0, 0, 0, WIB);
        when(kalibrasiNonaktif.getFaktorUntukJam(8)).thenReturn(1.0);
        DeliveryRouteResponse resJamSibuk = plannerBaru.rencanakanRute(ids, jam08);
        assertEquals(17, resJamSibuk.perjalanan().get(0).stops().get(0).menitDariBerangkat());
    }

    @Test
    void hitungEstimasiKumulatif_tigaStopSelaluNaikMonotonDanSelisihTepatMenitRuasTambahStopMinutes() {
        Instant berangkat = ZonedDateTime.of(2026, 11, 27, 8, 20, 0, 0, WIB).toInstant();
        List<SpeedSlot> profil = List.of(new SpeedSlot(7, 9, 18.0));
        double faktor = 1.4;
        double kecepatanEfektif = EtaSpeedCalculator.kecepatanEfektif(8, faktor, 25.0, profil);
        int stopMenitEfektif = EtaSpeedCalculator.hitungMenitStop(5, faktor); // ceil(7.0) = 7

        int m1 = EtaSpeedCalculator.hitungMenitPerjalanan(new BigDecimal("3.00"), kecepatanEfektif);
        int m2 = EtaSpeedCalculator.hitungMenitPerjalanan(new BigDecimal("2.00"), kecepatanEfektif);
        int m3 = EtaSpeedCalculator.hitungMenitPerjalanan(new BigDecimal("4.50"), kecepatanEfektif);

        EtaSpeedCalculator.JadwalStopKumulatif jadwal = EtaSpeedCalculator
                .hitungEstimasiKumulatifDariBerangkat(berangkat, List.of(m1, m2, m3), stopMenitEfektif);

        List<Instant> tiba = jadwal.estimasiTiba();
        assertEquals(3, tiba.size());
        assertEquals(berangkat.plus(Duration.ofMinutes(m1)), tiba.get(0));
        assertEquals(m2 + stopMenitEfektif, Duration.between(tiba.get(0), tiba.get(1)).toMinutes());
        assertEquals(m3 + stopMenitEfektif, Duration.between(tiba.get(1), tiba.get(2)).toMinutes());
        assertTrue(tiba.get(1).isAfter(tiba.get(0)));
        assertTrue(tiba.get(2).isAfter(tiba.get(1)));
        assertEquals(m1 + stopMenitEfektif + m2 + stopMenitEfektif + m3 + stopMenitEfektif,
                jadwal.totalMenitHinggaStopTerakhirSetelahJeda());
    }

    @Test
    void hitungEstimasiKumulatif_propertiUrutanEstimasiTidakPernahMenurun() {
        Instant acuan = ZonedDateTime.of(2026, 11, 27, 10, 0, 0, 0, WIB).toInstant();
        Random rng = new Random(20261127L);

        for (int trial = 0; trial < 50; trial++) {
            int jumlahStop = 1 + rng.nextInt(8);
            int stopMenit = rng.nextInt(15);
            int jedaAwal = rng.nextBoolean() ? 0 : stopMenit;
            List<Integer> ruas = new ArrayList<>(jumlahStop);
            for (int i = 0; i < jumlahStop; i++) {
                ruas.add(rng.nextInt(30));
            }

            EtaSpeedCalculator.JadwalStopKumulatif jadwal = EtaSpeedCalculator
                    .hitungEstimasiKumulatif(acuan, ruas, stopMenit, jedaAwal);
            List<Instant> estimasi = jadwal.estimasiTiba();
            assertEquals(jumlahStop, estimasi.size());
            assertFalse(estimasi.get(0).isBefore(acuan), "Stop pertama tidak boleh sebelum waktu acuan");

            for (int i = 1; i < estimasi.size(); i++) {
                assertFalse(estimasi.get(i).isBefore(estimasi.get(i - 1)),
                        "Urutan estimasi tidak boleh menurun pada stop #" + (i + 1));
                long selisihMenit = Duration.between(estimasi.get(i - 1), estimasi.get(i)).toMinutes();
                assertEquals((long) stopMenit + ruas.get(i), selisihMenit);
            }
        }
    }
}
