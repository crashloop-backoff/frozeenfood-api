package com.lezzat.b2b2c.frozenfood.service.core;

import com.lezzat.b2b2c.frozenfood.dto.request.DeliveryRequest;
import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryEstimateResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryResponse;
import com.lezzat.b2b2c.frozenfood.entity.Customer;
import com.lezzat.b2b2c.frozenfood.entity.Delivery;
import com.lezzat.b2b2c.frozenfood.entity.Order;
import com.lezzat.b2b2c.frozenfood.exception.DeliveryRadiusExceededException;
import com.lezzat.b2b2c.frozenfood.repository.DeliveryRepository;
import com.lezzat.b2b2c.frozenfood.repository.OrderRepository;
import com.lezzat.b2b2c.frozenfood.repository.ProductRepository;
import com.lezzat.b2b2c.frozenfood.security.AccessControlHelper;
import com.lezzat.b2b2c.frozenfood.service.DeliveryService;
import com.lezzat.b2b2c.frozenfood.service.DeliverySlotService;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryPlanner.KeputusanModa;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

class DeliveryModaTest {

    private DeliveryProperties defaultProps() {
        return new DeliveryProperties();
    }

    @Test
    void tentukanModa_14km18kg_pihakKetigaBeralasanKapasitas() {
        KeputusanModa hasil = DeliveryPlanner.tentukanModa(
                new BigDecimal("14.00"), new BigDecimal("18.00"), new BigDecimal("10.00"),
                defaultProps(), 15.0, 50.0, 10, 1.0);

        assertEquals("PIHAK_KETIGA", hasil.pelaksana());
        assertTrue(hasil.alasanMode().toLowerCase().contains("kapasitas"),
                "Alasan harus menyebut kapasitas, aktual: " + hasil.alasanMode());
        assertTrue(hasil.alasanMode().contains("18") && hasil.alasanMode().contains("15"));
    }

    @Test
    void tentukanModa_14km5kg_motorToko() {
        KeputusanModa hasil = DeliveryPlanner.tentukanModa(
                new BigDecimal("14.00"), new BigDecimal("5.00"), new BigDecimal("10.00"),
                defaultProps(), 15.0, 50.0, 10, 1.0);

        assertEquals("MOTOR_TOKO", hasil.pelaksana());
        assertNotNull(hasil.alasanMode());
    }

    @Test
    void tentukanModa_52km_ditolakDeliveryRadiusExceeded() {
        assertThrows(DeliveryRadiusExceededException.class, () -> DeliveryPlanner.tentukanModa(
                new BigDecimal("52.00"), new BigDecimal("5.00"), new BigDecimal("10.00"),
                defaultProps(), 15.0, 50.0, 10, 1.0));
    }

    @Test
    void tentukanModa_dimensiNol_mengikutiAturanJarakLamaDanMenyebutDimensiKosong() {
        // <= 15 km dengan berat=0 & volume=0 -> tetap MOTOR_TOKO, alasanMode menyebut data kosong
        KeputusanModa dekat = DeliveryPlanner.tentukanModa(
                new BigDecimal("14.00"), BigDecimal.ZERO, BigDecimal.ZERO,
                defaultProps(), 15.0, 50.0, 10, 1.0);
        assertEquals("MOTOR_TOKO", dekat.pelaksana());
        assertTrue(dekat.alasanMode().toLowerCase().contains("kosong"),
                "Alasan harus menyebut data dimensi kosong, aktual: " + dekat.alasanMode());

        // > 15 km (20 km) dengan dimensi 0 -> PIHAK_KETIGA berdasarkan aturan jarak lama
        KeputusanModa jauh = DeliveryPlanner.tentukanModa(
                new BigDecimal("20.00"), BigDecimal.ZERO, BigDecimal.ZERO,
                defaultProps(), 15.0, 50.0, 10, 1.0);
        assertEquals("PIHAK_KETIGA", jauh.pelaksana());
        assertTrue(jauh.alasanMode().toLowerCase().contains("jarak"));
        assertTrue(jauh.alasanMode().toLowerCase().contains("kosong"));
    }

    @Test
    void tentukanModa_waktuTempuhMelebihiRantaiDinginSaatKalibrasiLambat_pihakKetiga() {
        // 14 km pada 18 km/jam dengan faktor kalibrasi 1.5 -> vEfektif = 12 km/jam -> 70 menit > 60 menit!
        DeliveryProperties props = defaultProps();
        props.setSpeedProfile(List.of(new DeliveryProperties.SpeedSlot(16, 19, 18.0)));
        KeputusanModa hasil = DeliveryPlanner.tentukanModa(
                new BigDecimal("14.00"), new BigDecimal("5.00"), new BigDecimal("10.00"),
                props, 15.0, 50.0, 17, 1.5);

        assertEquals("PIHAK_KETIGA", hasil.pelaksana());
        assertTrue(hasil.alasanMode().toLowerCase().contains("rantai dingin"));
    }

    @Test
    void createDelivery_menyimpanAlasanModePadaPesananBaruTanpaMengubahOngkir() {
        DeliveryRepository deliveryRepository = mock(DeliveryRepository.class);
        OrderRepository orderRepository = mock(OrderRepository.class);
        ProductRepository productRepository = mock(ProductRepository.class);
        DeliveryPlanner planner = mock(DeliveryPlanner.class);
        DeliverySlotService slotService = mock(DeliverySlotService.class);

        UUID idOrder = UUID.randomUUID();
        Customer customer = Customer.builder().idUser(UUID.randomUUID()).email("budi@gmail.com").tipeAkun("B2C").isActive(true).build();
        Order order = Order.builder().idOrder(idOrder).customer(customer).items(List.of())
                .ongkir(BigDecimal.ZERO).totalTagihan(new BigDecimal("100000.00")).build();
        Authentication auth = new UsernamePasswordAuthenticationToken(
                "budi@gmail.com", null, List.of(new SimpleGrantedAuthority("ROLE_B2C")));

        when(orderRepository.findById(idOrder)).thenReturn(Optional.of(order));
        when(deliveryRepository.findByOrder_IdOrder(idOrder)).thenReturn(Optional.empty());
        when(slotService.validasiSlotCheckout(null, null)).thenReturn(null);
        when(planner.rencanakan(anyDouble(), anyDouble(), anyList(), any())).thenReturn(
                new DeliveryEstimateResponse(
                        new BigDecimal("14.00"), "RUTE_ASLI", 14, "PIHAK_KETIGA", true,
                        new BigDecimal("19000.00"), true, true,
                        LocalDateTime.of(2026, 11, 26, 11, 0, 0), 34,
                        new BigDecimal("18.00"), new BigDecimal("10.00"),
                        List.of("Muatan 18 kg melebihi kapasitas motor (15 kg)", "Dikirim hari ini"),
                        List.of()
                )
        );
        when(deliveryRepository.save(any(Delivery.class))).thenAnswer(inv -> {
            Delivery d = inv.getArgument(0);
            d.setIdDelivery(UUID.randomUUID());
            return d;
        });

        DeliveryService service = new DeliveryService(
                deliveryRepository, orderRepository, mock(com.lezzat.b2b2c.frozenfood.repository.PaymentRepository.class),
                productRepository, planner, defaultProps(), slotService, new AccessControlHelper());

        DeliveryResponse response = service.createDelivery(
                new DeliveryRequest(idOrder, "Jl. Solo 14", -7.78, 110.42, null), auth);

        ArgumentCaptor<Delivery> captor = ArgumentCaptor.forClass(Delivery.class);
        verify(deliveryRepository).save(captor.capture());
        assertEquals("Muatan 18 kg melebihi kapasitas motor (15 kg)", captor.getValue().getAlasanMode());
        assertEquals("Muatan 18 kg melebihi kapasitas motor (15 kg)", response.alasanMode());
        assertEquals("PIHAK_KETIGA", response.pelaksana());
        // Ongkir pihak ketiga tetap 0 sampai konfirmasi admin (tidak diubah!)
        assertEquals(new BigDecimal("0.00"), response.ongkir());
    }
}
