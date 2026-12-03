package com.lezzat.b2b2c.frozenfood.service;

import com.lezzat.b2b2c.frozenfood.dto.request.DeliveryRequest;
import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryEstimateResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.DeliverySlotResponse;
import com.lezzat.b2b2c.frozenfood.entity.Delivery;
import com.lezzat.b2b2c.frozenfood.entity.Order;
import com.lezzat.b2b2c.frozenfood.exception.InvalidDeliveryRouteException;
import com.lezzat.b2b2c.frozenfood.repository.DeliveryRepository;
import com.lezzat.b2b2c.frozenfood.repository.OrderRepository;
import com.lezzat.b2b2c.frozenfood.repository.ProductRepository;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryPlanner;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryProperties;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryStatusMachine;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class DeliverySlotServiceTest {

    private static final ZoneId WIB = ZoneId.of("Asia/Jakarta");
    private static final ZoneOffset WIB_OFFSET = ZoneOffset.ofHours(7);
    // Pukul 10:15 WIB -> prep (20) + 30 = 50 menit -> batas minimal slot = 11:05 WIB
    private static final Instant JAM_10_15 = ZonedDateTime.of(2026, 11, 26, 10, 15, 0, 0, WIB).toInstant();

    private DeliveryRepository deliveryRepository;
    private DeliveryProperties props;
    private DeliverySlotService slotService;

    @BeforeEach
    void setUp() {
        deliveryRepository = mock(DeliveryRepository.class);
        props = new DeliveryProperties();
        slotService = new DeliverySlotService(deliveryRepository, props, Clock.fixed(JAM_10_15, WIB));
    }

    @Test
    void daftarSlot_menggunakanScheduleOperasionalDanHitungSisaKuotaSertaBatasWaktu() {
        LocalDate tanggal = LocalDate.of(2026, 11, 26);
        Instant slot13Mulai = ZonedDateTime.of(2026, 11, 26, 13, 0, 0, 0, WIB).toInstant();
        Instant slot13Selesai = ZonedDateTime.of(2026, 11, 26, 15, 0, 0, 0, WIB).toInstant();

        // 2 pengiriman sudah memakai slot 13:00-15:00
        Delivery d1 = Delivery.builder().slotMulai(slot13Mulai).slotSelesai(slot13Selesai).build();
        Delivery d2 = Delivery.builder().slotMulai(slot13Mulai).slotSelesai(slot13Selesai).build();
        when(deliveryRepository.findActiveWithSlotInRange(any(), any(), eq(DeliveryStatusMachine.DIBATALKAN)))
                .thenReturn(List.of(d1, d2));

        List<DeliverySlotResponse> slots = slotService.daftarSlot(tanggal);

        // 09:00-21:00 step 2 jam -> 6 slot
        assertEquals(6, slots.size());
        // 09:00-11:00 sudah lewat -> tidak tersedia
        assertFalse(slots.get(0).tersedia());
        // 11:00-13:00 kurang dari 50 menit dari 10:15 -> tidak tersedia
        assertFalse(slots.get(1).tersedia());
        // 13:00-15:00 tersedia dengan sisa kuota 8 - 2 = 6
        assertTrue(slots.get(2).tersedia());
        assertEquals(6, slots.get(2).sisaKuota());
        assertEquals(2, slots.get(2).terpakai());
        assertEquals("13:00 - 15:00 WIB", slots.get(2).label());
    }

    @Test
    void validasiSlotCheckout_menerimaSlotSahDanMenolakSlotTidakValidAtauPenuh() {
        OffsetDateTime mulai13 = OffsetDateTime.of(2026, 11, 26, 13, 0, 0, 0, WIB_OFFSET);
        OffsetDateTime selesai15 = OffsetDateTime.of(2026, 11, 26, 15, 0, 0, 0, WIB_OFFSET);

        // Kosong -> null (perilaku lama)
        assertNull(slotService.validasiSlotCheckout(null, null));

        // Salah satu kosong -> error
        assertThrows(InvalidDeliveryRouteException.class,
                () -> slotService.validasiSlotCheckout(mulai13, null));

        // Di luar jam operasional / durasi tidak sah -> error
        OffsetDateTime mulai22 = OffsetDateTime.of(2026, 11, 26, 22, 0, 0, 0, WIB_OFFSET);
        OffsetDateTime selesai23 = OffsetDateTime.of(2026, 11, 26, 23, 0, 0, 0, WIB_OFFSET);
        assertThrows(InvalidDeliveryRouteException.class,
                () -> slotService.validasiSlotCheckout(mulai22, selesai23));

        // Terlalu dekat (11:00 < 10:15 + 50m) -> error
        OffsetDateTime mulai11 = OffsetDateTime.of(2026, 11, 26, 11, 0, 0, 0, WIB_OFFSET);
        OffsetDateTime selesai13 = OffsetDateTime.of(2026, 11, 26, 13, 0, 0, 0, WIB_OFFSET);
        assertThrows(InvalidDeliveryRouteException.class,
                () -> slotService.validasiSlotCheckout(mulai11, selesai13));

        // Kuota penuh (8 >= 8) -> error
        when(deliveryRepository.countActiveBySlot(mulai13.toInstant(), selesai15.toInstant(), DeliveryStatusMachine.DIBATALKAN))
                .thenReturn(8L);
        assertThrows(InvalidDeliveryRouteException.class,
                () -> slotService.validasiSlotCheckout(mulai13, selesai15));

        // Kuota tersedia -> valid
        when(deliveryRepository.countActiveBySlot(mulai13.toInstant(), selesai15.toInstant(), DeliveryStatusMachine.DIBATALKAN))
                .thenReturn(3L);
        DeliverySlotService.SlotTervalidasi ok = slotService.validasiSlotCheckout(mulai13, selesai15);
        assertNotNull(ok);
        assertEquals(mulai13.toInstant(), ok.slotMulai());
        assertEquals(selesai15.toInstant(), ok.slotSelesai());
    }

    @Test
    void createDelivery_menyimpanSlotOpsionalTanpaMengubahOngkir() {
        OrderRepository orderRepository = mock(OrderRepository.class);
        ProductRepository productRepository = mock(ProductRepository.class);
        DeliveryPlanner planner = mock(DeliveryPlanner.class);

        UUID idOrder = UUID.randomUUID();
        Order order = Order.builder()
                .idOrder(idOrder)
                .items(List.of())
                .ongkir(BigDecimal.ZERO)
                .totalTagihan(new BigDecimal("50000.00"))
                .build();

        OffsetDateTime mulai13 = OffsetDateTime.of(2026, 11, 26, 13, 0, 0, 0, WIB_OFFSET);
        OffsetDateTime selesai15 = OffsetDateTime.of(2026, 11, 26, 15, 0, 0, 0, WIB_OFFSET);

        when(orderRepository.findById(idOrder)).thenReturn(Optional.of(order));
        when(deliveryRepository.findByOrder_IdOrder(idOrder)).thenReturn(Optional.empty());
        when(deliveryRepository.countActiveBySlot(mulai13.toInstant(), selesai15.toInstant(), DeliveryStatusMachine.DIBATALKAN))
                .thenReturn(1L);
        when(planner.rencanakan(anyDouble(), anyDouble(), anyList(), any())).thenReturn(
                new DeliveryEstimateResponse(
                        new BigDecimal("6.00"), "RUTE_ASLI", 6, "MOTOR_TOKO", false,
                        new BigDecimal("10000.00"), false, true,
                        LocalDateTime.of(2026, 11, 26, 10, 50, 0), 15,
                        new BigDecimal("2.00"), new BigDecimal("5.00"),
                        List.of("Dalam jangkauan"), List.of()
                )
        );
        when(deliveryRepository.save(any(Delivery.class))).thenAnswer(inv -> {
            Delivery d = inv.getArgument(0);
            d.setIdDelivery(UUID.randomUUID());
            return d;
        });

        order.setCustomer(com.lezzat.b2b2c.frozenfood.entity.Customer.builder()
                .idUser(UUID.randomUUID()).email("budi@gmail.com").tipeAkun("B2C").isActive(true).build());
        org.springframework.security.core.Authentication auth =
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                        "budi@gmail.com",
                        null,
                        List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_B2C")));

        DeliveryService deliveryService = new DeliveryService(
                deliveryRepository, orderRepository, mock(com.lezzat.b2b2c.frozenfood.repository.PaymentRepository.class),
                productRepository, planner, props, slotService,
                new com.lezzat.b2b2c.frozenfood.security.AccessControlHelper());

        DeliveryRequest req = new DeliveryRequest(
                idOrder, "Jl. Malioboro 10", -7.79, 110.36, null, mulai13, selesai15);
        DeliveryResponse res = deliveryService.createDelivery(req, auth);

        ArgumentCaptor<Delivery> captor = ArgumentCaptor.forClass(Delivery.class);
        verify(deliveryRepository).save(captor.capture());
        Delivery saved = captor.getValue();
        assertEquals(mulai13.toInstant(), saved.getSlotMulai());
        assertEquals(selesai15.toInstant(), saved.getSlotSelesai());
        assertEquals(new BigDecimal("10000.00"), res.ongkir());
    }
}
