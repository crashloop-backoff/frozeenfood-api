package com.lezzat.b2b2c.frozenfood.service;

import com.lezzat.b2b2c.frozenfood.dto.request.DeliveryEstimateRequest;
import com.lezzat.b2b2c.frozenfood.dto.request.DeliveryRequest;
import com.lezzat.b2b2c.frozenfood.dto.request.OrderB2CRequest;
import com.lezzat.b2b2c.frozenfood.dto.request.OrderItemRequest;
import com.lezzat.b2b2c.frozenfood.dto.request.OrderRequest;
import com.lezzat.b2b2c.frozenfood.dto.request.PaymentCallbackRequest;
import com.lezzat.b2b2c.frozenfood.dto.request.ProductBatchRequest;
import com.lezzat.b2b2c.frozenfood.dto.response.OrderResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.ProductCatalogResponse;
import com.lezzat.b2b2c.frozenfood.entity.Customer;
import com.lezzat.b2b2c.frozenfood.entity.ExpiryAlert;
import com.lezzat.b2b2c.frozenfood.entity.Order;
import com.lezzat.b2b2c.frozenfood.entity.OrderItem;
import com.lezzat.b2b2c.frozenfood.entity.Payment;
import com.lezzat.b2b2c.frozenfood.entity.Product;
import com.lezzat.b2b2c.frozenfood.entity.ProductBatch;
import com.lezzat.b2b2c.frozenfood.entity.TieringPrice;
import com.lezzat.b2b2c.frozenfood.exception.InsufficientStockException;
import com.lezzat.b2b2c.frozenfood.repository.CustomerRepository;
import com.lezzat.b2b2c.frozenfood.repository.DeliveryRepository;
import com.lezzat.b2b2c.frozenfood.repository.ExpiryAlertRepository;
import com.lezzat.b2b2c.frozenfood.repository.OrderItemRepository;
import com.lezzat.b2b2c.frozenfood.repository.OrderRepository;
import com.lezzat.b2b2c.frozenfood.repository.PaymentRepository;
import com.lezzat.b2b2c.frozenfood.repository.ProductBatchRepository;
import com.lezzat.b2b2c.frozenfood.repository.ProductRepository;
import com.lezzat.b2b2c.frozenfood.repository.TieringPriceRepository;
import com.lezzat.b2b2c.frozenfood.security.AccessControlHelper;
import com.lezzat.b2b2c.frozenfood.service.core.ExpiryAlertScheduler;
import com.lezzat.b2b2c.frozenfood.service.core.FefoInventoryService;
import com.lezzat.b2b2c.frozenfood.service.core.MidtransClient;
import com.lezzat.b2b2c.frozenfood.service.core.RouteDistanceClient;
import com.lezzat.b2b2c.frozenfood.service.core.SmartDeliveryService;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Verifikasi unit Gelombang 2:
 * (a) Filter batch kedaluwarsa di katalog/FEFO & tidak pernah mendapat diskon Clearance 50% (C-07)
 * (b) Restock idempoten saat order batal / payment expired + state machine order & payment (C-09)
 * (c) Guard soft-delete batch yang dipakai order_items & koordinat wrap-around ditolak (C-11, T-07)
 * (d) Agregasi item duplikat, pengurutan lock deterministik, catatan B2B, & anti-overlap tiering (C-08, T-08, T-09)
 * (e) ExpiryAlertScheduler: pisahkan EXPIRED, cegah respawn pasca-resolve, truncate pesan, & jaga manual pricing (T-11)
 */
class Gelombang2IntegrityTest {

    private static final ZoneId JAKARTA = ZoneId.of("Asia/Jakarta");
    private static final LocalDate FIXED_TODAY = LocalDate.of(2026, 11, 28);
    private static final Clock FIXED_CLOCK = Clock.fixed(
            Instant.parse("2026-11-28T03:00:00Z"), // 10:00 WIB
            JAKARTA
    );

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    // ==================== (a) BATCH EXPIRED DIKECUALIKAN & TANPA DISKON CLEARANCE 50% ====================

    @Test
    void batchExpiredDikecualikanDariKatalogCheckoutDanTidakMendapatDiskonClearance() {
        ProductRepository productRepo = mock(ProductRepository.class);
        ProductBatchRepository batchRepo = mock(ProductBatchRepository.class);
        TieringPriceRepository tieringRepo = mock(TieringPriceRepository.class);
        OrderRepository orderRepo = mock(OrderRepository.class);
        CustomerRepository customerRepo = mock(CustomerRepository.class);

        FefoInventoryService fefoService = new FefoInventoryService(batchRepo, FIXED_CLOCK);
        TieringPriceService tieringService = new TieringPriceService(tieringRepo, fefoService, FIXED_CLOCK);
        ProductService productService = new ProductService(productRepo, tieringRepo, tieringService, FIXED_CLOCK);

        Product product = Product.builder()
                .idProduk("NGT-001")
                .namaProduk("Nugget Ayam Crispy 500g")
                .hargaEceran(new BigDecimal("40000.00"))
                .hargaModal(new BigDecimal("25000.00"))
                .isActive(true)
                .build();

        ProductBatch batchExpired = ProductBatch.builder()
                .idProdBatch("B-NGT001-261127")
                .product(product)
                .stokAwal(20)
                .stokOnline(20)
                .tanggalExp(FIXED_TODAY.minusDays(1)) // kemarin (kedaluwarsa!)
                .build();

        ProductBatch batchSoftDeleted = ProductBatch.builder()
                .idProdBatch("B-NGT001-261215")
                .product(product)
                .stokAwal(50)
                .stokOnline(50)
                .tanggalExp(FIXED_TODAY.plusDays(17))
                .deletedAt(LocalDateTime.of(2026, 11, 20, 9, 0))
                .build();

        ProductBatch batchValid = ProductBatch.builder()
                .idProdBatch("B-NGT001-261220")
                .product(product)
                .stokAwal(10)
                .stokOnline(5)
                .tanggalExp(FIXED_TODAY.plusDays(22))
                .build();

        product.setProductBatches(List.of(batchExpired, batchSoftDeleted, batchValid));

        // 1. Evaluasi harga batch kedaluwarsa TIDAK boleh diberi diskon Clearance 50%
        TieringPriceService.BatchPriceEvaluation evalExpired = tieringService.evaluateBatchPrice(product, batchExpired);
        assertFalse(evalExpired.isDealBatch());
        assertEquals("EXPIRED", evalExpired.tipeDeal());
        assertEquals(0, BigDecimal.ZERO.compareTo(evalExpired.diskonPersen()));
        assertEquals(0, new BigDecimal("40000.00").compareTo(evalExpired.hargaEfektif()));

        // 2. Katalog publik mengecualikan batch expired & soft-deleted -> totalStock hanya 5 (dari batchValid)
        when(productRepo.findById("NGT-001")).thenReturn(Optional.of(product));
        when(tieringRepo.findByProduct_IdProdukOrderByMinQtyAsc("NGT-001")).thenReturn(List.of());

        ProductCatalogResponse catalog = productService.getProductById("NGT-001");
        assertEquals(5, catalog.getTotalStock());
        assertEquals(1, catalog.getActiveBatches().size());
        assertEquals("B-NGT001-261220", catalog.getActiveBatches().get(0).idProdBatch());

        // 3. Checkout (B2B & B2C) memfilter tanggalExp >= FIXED_TODAY via query locked FEFO -> qty=6 gagal
        Customer buyer = Customer.builder()
                .idUser(UUID.randomUUID())
                .email("budi@gmail.com")
                .tipeAkun("B2C")
                .isActive(true)
                .build();
        when(customerRepo.findByEmail("budi@gmail.com")).thenReturn(Optional.of(buyer));
        when(batchRepo.findAvailableFefoForUpdate("NGT-001", FIXED_TODAY)).thenReturn(List.of(batchValid));

        OrderB2CService b2cService = new OrderB2CService(
                orderRepo, customerRepo, productRepo, tieringService, new AccessControlHelper());
        Authentication auth = new UsernamePasswordAuthenticationToken(
                "budi@gmail.com", null, List.of(new SimpleGrantedAuthority("ROLE_B2C")));

        assertThrows(InsufficientStockException.class, () -> b2cService.createRetailOrder(
                new OrderB2CRequest(null, List.of(new OrderItemRequest("NGT-001", 6)), null), auth));
        verify(batchRepo).findAvailableFefoForUpdate("NGT-001", FIXED_TODAY);
    }

    // ==================== (b) RESTOCK SAAT BATAL/EXPIRED + STATE MACHINE IDEMPOTEN ====================

    @Test
    void restockIdempotenSaatBatalOrderDanStateMachineMenolakTransisiMundurAtauStringSembarang() {
        OrderRepository orderRepo = mock(OrderRepository.class);
        ProductBatchRepository batchRepo = mock(ProductBatchRepository.class);
        FefoInventoryService fefoService = new FefoInventoryService(batchRepo, FIXED_CLOCK);

        OrderService orderService = new OrderService(
                orderRepo,
                mock(CustomerRepository.class),
                mock(ProductRepository.class),
                mock(TieringPriceService.class),
                fefoService,
                new AccessControlHelper()
        );

        Customer customer = Customer.builder().idUser(UUID.randomUUID()).email("budi@gmail.com").tipeAkun("B2C").build();
        Product produk = Product.builder().idProduk("NGT-001").namaProduk("Nugget").hargaEceran(new BigDecimal("40000")).build();

        ProductBatch batch1 = ProductBatch.builder()
                .idProdBatch("B-NGT001-261201").product(produk).stokAwal(10).stokOnline(6).build();
        ProductBatch batch2 = ProductBatch.builder()
                .idProdBatch("B-NGT001-261210").product(produk).stokAwal(5).stokOnline(4).build();

        UUID idOrder = UUID.randomUUID();
        Order order = Order.builder()
                .idOrder(idOrder)
                .customer(customer)
                .tipeOrder("B2C")
                .status("MENUNGGU_PEMBAYARAN")
                .ongkir(BigDecimal.ZERO)
                .totalTagihan(new BigDecimal("280000.00"))
                .build();
        OrderItem item2 = OrderItem.builder()
                .idOrderItem(UUID.randomUUID()).order(order).productBatch(batch2).quantity(3)
                .hargaSatuanSnapshot(new BigDecimal("40000")).subtotalItem(new BigDecimal("120000")).build();
        OrderItem item1 = OrderItem.builder()
                .idOrderItem(UUID.randomUUID()).order(order).productBatch(batch1).quantity(4)
                .hargaSatuanSnapshot(new BigDecimal("40000")).subtotalItem(new BigDecimal("160000")).build();
        order.setItems(List.of(item2, item1));

        when(orderRepo.findByIdForUpdate(idOrder)).thenReturn(Optional.of(order));
        when(orderRepo.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));
        when(batchRepo.findByIdInForUpdate(List.of("B-NGT001-261201", "B-NGT001-261210")))
                .thenReturn(List.of(batch1, batch2));

        // 1. String status sembarang -> IllegalArgumentException (400)
        assertThrows(IllegalArgumentException.class, () -> orderService.updateOrderStatus(idOrder, "STATUS_PALSU"));

        // 2. Batal pertama kali -> status DIBATALKAN & stok dikembalikan (batch2 diklem pada stokAwal=5!)
        OrderResponse cancelled = orderService.updateOrderStatus(idOrder, "DIBATALKAN");
        assertEquals("DIBATALKAN", cancelled.status());
        assertEquals(10, batch1.getStokOnline());
        assertEquals(5, batch2.getStokOnline()); // Math.min(5, 4 + 3) == 5

        // 3. Panggil DIBATALKAN kedua kali -> idempoten, TIDAK restock ulang
        orderService.updateOrderStatus(idOrder, "DIBATALKAN");
        verify(batchRepo, times(1)).findByIdInForUpdate(List.of("B-NGT001-261201", "B-NGT001-261210"));

        // 4. Status final DIBATALKAN tidak bisa ditimpa kembali ke DIBAYAR / MENUNGGU_PEMBAYARAN
        assertThrows(IllegalStateException.class, () -> orderService.updateOrderStatus(idOrder, "DIBAYAR"));
        assertThrows(IllegalStateException.class, () -> orderService.updateOrderStatus(idOrder, "MENUNGGU_PEMBAYARAN"));

        // 5. Status final SELESAI tidak bisa ditimpa mundur
        UUID idSelesai = UUID.randomUUID();
        Order orderSelesai = Order.builder()
                .idOrder(idSelesai).customer(customer).tipeOrder("B2C").status("SELESAI")
                .ongkir(BigDecimal.ZERO).totalTagihan(BigDecimal.TEN).items(List.of()).build();
        when(orderRepo.findByIdForUpdate(idSelesai)).thenReturn(Optional.of(orderSelesai));
        assertThrows(IllegalStateException.class, () -> orderService.updateOrderStatus(idSelesai, "DIBATALKAN"));
        assertThrows(IllegalStateException.class, () -> orderService.updateOrderStatus(idSelesai, "DIKIRIM"));
    }

    @Test
    void paymentStateMachineDanSchedulerExpiredMengembalikanStokSatuKali() {
        PaymentRepository paymentRepo = mock(PaymentRepository.class);
        OrderRepository orderRepo = mock(OrderRepository.class);
        DeliveryRepository deliveryRepo = mock(DeliveryRepository.class);
        ProductBatchRepository batchRepo = mock(ProductBatchRepository.class);
        FefoInventoryService fefoService = new FefoInventoryService(batchRepo, FIXED_CLOCK);
        String testServerKey = "SB-Mid-server-test-key-gelombang2";
        MidtransClient midtransClient = new MidtransClient(testServerKey, false, "", "", 5000);

        PaymentService paymentService = new PaymentService(
                paymentRepo, orderRepo, deliveryRepo, fefoService, new AccessControlHelper(), midtransClient, FIXED_CLOCK);

        Product produk = Product.builder().idProduk("SOS-001").namaProduk("Sosis").hargaEceran(new BigDecimal("30000")).build();
        ProductBatch batch = ProductBatch.builder().idProdBatch("B-SOS001-261230").product(produk).stokAwal(10).stokOnline(7).build();

        UUID idOrder = UUID.randomUUID();
        Order order = Order.builder().idOrder(idOrder).status("MENUNGGU_PEMBAYARAN").build();
        OrderItem item = OrderItem.builder().idOrderItem(UUID.randomUUID()).order(order).productBatch(batch).quantity(3).build();
        order.setItems(List.of(item));

        UUID idPayment = UUID.randomUUID();
        Payment overduePayment = Payment.builder()
                .idPayment(idPayment)
                .order(order)
                .gatewayRef("MOCK-OVERDUE")
                .midtransOrderId("LZZ-OVERDUE-001")
                .metodePay("QRIS")
                .jumlah(new BigDecimal("90000.00"))
                .status("PENDING")
                .expiredAt(LocalDateTime.now(FIXED_CLOCK).minusMinutes(10))
                .build();

        when(paymentRepo.findExpiredPendingPayments(LocalDateTime.now(FIXED_CLOCK)))
                .thenReturn(List.of(overduePayment));
        when(paymentRepo.findByIdForUpdate(idPayment)).thenReturn(Optional.of(overduePayment));
        when(paymentRepo.findByMidtransOrderIdForUpdate("LZZ-OVERDUE-001")).thenReturn(Optional.of(overduePayment));
        when(orderRepo.findByIdForUpdate(idOrder)).thenReturn(Optional.of(order));
        when(batchRepo.findByIdInForUpdate(List.of("B-SOS001-261230"))).thenReturn(List.of(batch));

        // 1. Scheduler menandai payment EXPIRED, membatalkan order, dan mengembalikan stok 1x (7 + 3 = 10)
        int count = paymentService.expireOverduePayments();
        assertEquals(1, count);
        assertEquals("EXPIRED", overduePayment.getStatus());
        assertEquals("DIBATALKAN", order.getStatus());
        assertEquals(10, batch.getStokOnline());

        // 2. Callback EXPIRED susulan dengan signature & nominal sah bersifat idempoten & TIDAK restock dua kali
        String sigOverdueExpire = MidtransClient.computeSignatureHex("LZZ-OVERDUE-001", "202", "90000.00", testServerKey);
        paymentService.handleCallback(new PaymentCallbackRequest(
                "LZZ-OVERDUE-001", "202", "90000.00", sigOverdueExpire, "expire", null, "qris"));
        verify(batchRepo, times(1)).findByIdInForUpdate(List.of("B-SOS001-261230"));

        // 3. Payment EXPIRED tidak dapat ditimpa menjadi LUNAS, dan string status sembarang ditolak
        String sigOverdueSettle = MidtransClient.computeSignatureHex("LZZ-OVERDUE-001", "200", "90000.00", testServerKey);
        assertThrows(IllegalStateException.class, () ->
                paymentService.handleCallback(new PaymentCallbackRequest(
                        "LZZ-OVERDUE-001", "200", "90000.00", sigOverdueSettle, "settlement", "accept", "qris")));
        assertThrows(IllegalArgumentException.class, () ->
                paymentService.handleCallback(new PaymentCallbackRequest(
                        "LZZ-OVERDUE-001", "200", "90000.00", sigOverdueSettle, "ACAK", null, "qris")));

        // 4. Payment LUNAS tidak dapat ditimpa mundur menjadi EXPIRED atau GAGAL
        Payment paidPayment = Payment.builder()
                .idPayment(UUID.randomUUID())
                .order(order)
                .gatewayRef("MOCK-PAID")
                .midtransOrderId("LZZ-PAID-001")
                .jumlah(new BigDecimal("90000.00"))
                .status("LUNAS")
                .build();
        when(paymentRepo.findByMidtransOrderIdForUpdate("LZZ-PAID-001")).thenReturn(Optional.of(paidPayment));
        String sigPaidExpire = MidtransClient.computeSignatureHex("LZZ-PAID-001", "202", "90000.00", testServerKey);
        assertThrows(IllegalStateException.class, () ->
                paymentService.handleCallback(new PaymentCallbackRequest(
                        "LZZ-PAID-001", "202", "90000.00", sigPaidExpire, "expire", null, "qris")));
        assertThrows(IllegalStateException.class, () ->
                paymentService.handleCallback(new PaymentCallbackRequest(
                        "LZZ-PAID-001", "202", "90000.00", sigPaidExpire, "cancel", null, "qris")));
    }

    @Test
    void deleteBatchDitolakBilaSudahDipakaiOrderItemDanCreateBatchMengunciBaris() {
        ProductBatchRepository batchRepo = mock(ProductBatchRepository.class);
        ProductRepository productRepo = mock(ProductRepository.class);
        OrderItemRepository orderItemRepo = mock(OrderItemRepository.class);
        ExpiryAlertScheduler scheduler = mock(ExpiryAlertScheduler.class);

        ProductBatchService batchService = new ProductBatchService(
                batchRepo, productRepo, orderItemRepo, scheduler, FIXED_CLOCK);

        Product produk = Product.builder().idProduk("NGT-001").namaProduk("Nugget").build();
        ProductBatch batchDipakai = ProductBatch.builder()
                .idProdBatch("B-NGT001-270101").product(produk).stokAwal(20).stokOnline(10).tanggalExp(LocalDate.of(2027, 1, 1)).build();

        when(batchRepo.findActiveByIdForUpdate("B-NGT001-270101")).thenReturn(Optional.of(batchDipakai));
        when(orderItemRepo.existsByProductBatch_IdProdBatch("B-NGT001-270101")).thenReturn(true);

        // Tidak boleh hapus batch yang direferensikan order_items (C-11)
        assertThrows(IllegalStateException.class, () -> batchService.deleteBatch("B-NGT001-270101"));
        verify(batchRepo, never()).delete(any());

        // Akumulasi stok createBatch mengunci baris dengan findByIdForUpdate & menandai manualPricing
        when(productRepo.findById("NGT-001")).thenReturn(Optional.of(produk));
        when(batchRepo.findByIdForUpdate("B-NGT001-270101")).thenReturn(Optional.of(batchDipakai));
        when(batchRepo.save(any(ProductBatch.class))).thenAnswer(inv -> inv.getArgument(0));

        var res = batchService.createBatch(new ProductBatchRequest(
                "NGT-001", 15, LocalDate.of(2027, 1, 1), null, new BigDecimal("10.00"), null));
        assertEquals(35, res.stokAwal());
        assertEquals(25, res.stokOnline());
        assertTrue(Boolean.TRUE.equals(batchDipakai.getManualPricing()));
        verify(batchRepo).findByIdForUpdate("B-NGT001-270101");
    }

    // ==================== (c) VALIDASI KOORDINAT WRAP-AROUND / OUT-OF-RANGE ====================

    @Test
    void koordinatWrapAroundDanOutOfRangeDitolak() {
        RouteDistanceClient routeClient = mock(RouteDistanceClient.class);
        SmartDeliveryService smartDeliveryService = new SmartDeliveryService(routeClient);
        ReflectionTestUtils.setField(smartDeliveryService, "warehouseLatitude", -7.756318);
        ReflectionTestUtils.setField(smartDeliveryService, "warehouseLongitude", 110.371033);
        ReflectionTestUtils.setField(smartDeliveryService, "roadDistanceFactor", 1.3);

        // Helper isValidCoordinate
        assertTrue(SmartDeliveryService.isValidCoordinate(-7.756318, 110.371033));
        assertFalse(SmartDeliveryService.isValidCoordinate(95.0, 110.371033));
        assertFalse(SmartDeliveryService.isValidCoordinate(-91.0, 110.371033));
        assertFalse(SmartDeliveryService.isValidCoordinate(-7.756318, 181.0));
        assertFalse(SmartDeliveryService.isValidCoordinate(-7.756318, 360.0));
        assertFalse(SmartDeliveryService.isValidCoordinate(Double.NaN, 110.0));
        assertFalse(SmartDeliveryService.isValidCoordinate(-7.75, Double.POSITIVE_INFINITY));

        // Service menolak wrap-around coordinate sebelum memanggil OSRM / Haversine
        assertThrows(IllegalArgumentException.class, () -> smartDeliveryService.hitungJarak(95.0, 110.37));
        assertThrows(IllegalArgumentException.class, () -> smartDeliveryService.hitungJarak(-7.75, 470.371033));
        assertThrows(IllegalArgumentException.class, () -> smartDeliveryService.hitungJarakKm(-90.01, 110.37));
        verifyNoInteractions(routeClient);

        // Bean validation pada DeliveryRequest & DeliveryEstimateRequest menolak koordinat di luar batas
        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
        var badDeliveryReq = new DeliveryRequest(UUID.randomUUID(), "Jl. Tes", 95.0, 190.0, null);
        assertFalse(validator.validate(badDeliveryReq).isEmpty());

        var badEstimateReq = new DeliveryEstimateRequest(-95.0, -185.0, null, List.of());
        assertFalse(validator.validate(badEstimateReq).isEmpty());

        var validEstimateReq = new DeliveryEstimateRequest(-7.78, 110.37, null, List.of());
        assertTrue(validator.validate(validEstimateReq).isEmpty());
    }

    // ==================== (d) AGREGASI ITEM DUPLIKAT, LOCK ORDER, CATATAN B2B & ANTI-OVERLAP TIERING ====================

    @Test
    void duplikasiItemDiagregasiLockUrutDeterministikCatatanB2BTersimpanDanAntiOverlapTiering() {
        OrderRepository orderRepo = mock(OrderRepository.class);
        CustomerRepository customerRepo = mock(CustomerRepository.class);
        ProductRepository productRepo = mock(ProductRepository.class);
        ProductBatchRepository batchRepo = mock(ProductBatchRepository.class);
        TieringPriceRepository tieringRepo = mock(TieringPriceRepository.class);

        FefoInventoryService fefoService = new FefoInventoryService(batchRepo, FIXED_CLOCK);
        TieringPriceService tieringService = new TieringPriceService(tieringRepo, fefoService, FIXED_CLOCK);
        ProductService productService = new ProductService(productRepo, tieringRepo, tieringService, FIXED_CLOCK);
        OrderService orderService = new OrderService(
                orderRepo, customerRepo, productRepo, tieringService, fefoService, new AccessControlHelper());

        Customer mitraB2B = Customer.builder()
                .idUser(UUID.randomUUID()).email("mitra@resto.id").tipeAkun("B2B").isActive(true).build();
        Product prodA = Product.builder()
                .idProduk("AAA-001").namaProduk("Ayam Fillet").hargaEceran(new BigDecimal("50000.00")).isActive(true).build();
        Product prodZ = Product.builder()
                .idProduk("ZZZ-001").namaProduk("Zupa Soup").hargaEceran(new BigDecimal("30000.00")).isActive(true).build();

        ProductBatch batchA = ProductBatch.builder()
                .idProdBatch("B-AAA001-270301").product(prodA).stokAwal(50).stokOnline(50).tanggalExp(FIXED_TODAY.plusDays(90)).build();
        ProductBatch batchZ = ProductBatch.builder()
                .idProdBatch("B-ZZZ001-270301").product(prodZ).stokAwal(50).stokOnline(50).tanggalExp(FIXED_TODAY.plusDays(90)).build();

        TieringPrice tier10 = TieringPrice.builder()
                .idTiering(UUID.randomUUID()).product(prodA).minQty(10).maxQty(50).hargaPerUnit(new BigDecimal("42000.00")).build();

        when(customerRepo.findByEmail("mitra@resto.id")).thenReturn(Optional.of(mitraB2B));
        when(productRepo.findById("AAA-001")).thenReturn(Optional.of(prodA));
        when(productRepo.findById("ZZZ-001")).thenReturn(Optional.of(prodZ));
        when(batchRepo.findAvailableFefoForUpdate("AAA-001", FIXED_TODAY)).thenReturn(List.of(batchA));
        when(batchRepo.findAvailableFefoForUpdate("ZZZ-001", FIXED_TODAY)).thenReturn(List.of(batchZ));
        when(tieringRepo.findDynamicB2BPrice("AAA-001", 10)).thenReturn(List.of(tier10));
        when(tieringRepo.findDynamicB2BPrice("ZZZ-001", 2)).thenReturn(List.of());
        when(tieringRepo.findByProduct_IdProdukOrderByMinQtyAsc("ZZZ-001")).thenReturn(List.of());
        when(orderRepo.save(any(Order.class))).thenAnswer(inv -> {
            Order o = inv.getArgument(0);
            o.setIdOrder(UUID.randomUUID());
            return o;
        });

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("mitra@resto.id", null,
                        List.of(new SimpleGrantedAuthority("ROLE_B2B"))));

        // Payload sengaja tidak urut & menduplikasi AAA-001 (4 + 6 = 10 -> masuk tier 42.000)
        OrderRequest.ItemRequest i1 = new OrderRequest.ItemRequest();
        i1.setIdProduk("ZZZ-001");
        i1.setQuantity(2);
        OrderRequest.ItemRequest i2 = new OrderRequest.ItemRequest();
        i2.setIdProduk("AAA-001");
        i2.setQuantity(4);
        OrderRequest.ItemRequest i3 = new OrderRequest.ItemRequest();
        i3.setIdProduk("AAA-001");
        i3.setQuantity(6);

        OrderRequest req = new OrderRequest();
        req.setItems(List.of(i1, i2, i3));
        req.setCatatan("Kirim sebelum jam 09.00 WIB");

        OrderResponse resp = orderService.createOrder(req);

        // 1. Urutan lock deterministik: AAA-001 dikunci LEBIH DULU daripada ZZZ-001
        InOrder inOrder = inOrder(batchRepo);
        inOrder.verify(batchRepo).findAvailableFefoForUpdate("AAA-001", FIXED_TODAY);
        inOrder.verify(batchRepo).findAvailableFefoForUpdate("ZZZ-001", FIXED_TODAY);

        // 2. Total AAA-001 = 10 pcs @ 42.000 = 420.000; ZZZ-001 = 2 pcs @ (30.000 * 0.92 = 27.600) = 55.200
        assertEquals(0, new BigDecimal("475200.00").compareTo(resp.totalTagihan()));
        assertEquals("Kirim sebelum jam 09.00 WIB", resp.catatan());
        assertEquals(40, batchA.getStokOnline());
        assertEquals(48, batchZ.getStokOnline());

        // 3. Anti-overlap tiering & validasi batas di ProductService.addTieringPrice
        when(tieringRepo.findByProduct_IdProdukOrderByMinQtyAsc("AAA-001")).thenReturn(List.of(tier10));

        assertThrows(IllegalArgumentException.class, () ->
                productService.addTieringPrice("AAA-001", 0, 5, new BigDecimal("45000")));
        assertThrows(IllegalArgumentException.class, () ->
                productService.addTieringPrice("AAA-001", 20, 10, new BigDecimal("40000")));
        assertThrows(IllegalArgumentException.class, () ->
                productService.addTieringPrice("AAA-001", 25, 60, new BigDecimal("40000"))); // overlap dengan 10..50
        assertThrows(IllegalArgumentException.class, () ->
                productService.addTieringPrice("AAA-001", 50, 100, new BigDecimal("40000"))); // overlap di titik batas 50

        // Rentang tidak tumpang tindih (51..100) berhasil disimpan
        productService.addTieringPrice("AAA-001", 51, 100, new BigDecimal("39000"));
        verify(tieringRepo).save(any(TieringPrice.class));

        // 4. findApplicableTierPrice tahan terhadap data legacy yang tumpang tindih (pilih harga termurah)
        TieringPrice tierMurah = TieringPrice.builder()
                .idTiering(UUID.randomUUID()).product(prodA).minQty(10).maxQty(50).hargaPerUnit(new BigDecimal("38000.00")).build();
        when(tieringRepo.findDynamicB2BPrice("AAA-001", 15)).thenReturn(List.of(tier10, tierMurah));
        Optional<TieringPrice> chosen = tieringService.findApplicableTierPrice("AAA-001", 15);
        assertTrue(chosen.isPresent());
        assertEquals(0, new BigDecimal("38000.00").compareTo(chosen.get().getHargaPerUnit()));
    }

    // ==================== (e) EXPIRY ALERT SCHEDULER: EXPIRED, NO RESPAWN, TRUNCATE, MANUAL PRICING ====================

    @Test
    void expiryAlertSchedulerPisahkanExpiredCegahRespawnTruncatePesanDanJagaManualPricing() {
        ProductBatchRepository batchRepo = mock(ProductBatchRepository.class);
        ExpiryAlertRepository alertRepo = mock(ExpiryAlertRepository.class);

        ExpiryAlertScheduler scheduler = new ExpiryAlertScheduler(batchRepo, alertRepo, FIXED_CLOCK);

        String namaSuperPanjang = "Sosis Sapi Bratwurst Premium Keju Leleh ".repeat(8); // > 300 karakter
        Product produkPanjang = Product.builder().idProduk("SOS-999").namaProduk(namaSuperPanjang).build();

        // 1. Batch sudah EXPIRED -> alertLevel=EXPIRED, diskon TIDAK diubah jadi 50%
        ProductBatch batchExpired = ProductBatch.builder()
                .idProdBatch("B-SOS999-261120")
                .product(produkPanjang)
                .stokAwal(10)
                .stokOnline(5)
                .tanggalExp(FIXED_TODAY.minusDays(8))
                .diskon(null)
                .build();

        // 2. Batch H-5 dengan manualPricing=true (admin set diskon 15%) -> diskon tetap 15%, TIDAK ditimpa 50%
        ProductBatch batchManual = ProductBatch.builder()
                .idProdBatch("B-SOS999-261203")
                .product(produkPanjang)
                .stokAwal(20)
                .stokOnline(10)
                .tanggalExp(FIXED_TODAY.plusDays(5))
                .diskon(new BigDecimal("15.00"))
                .manualPricing(true)
                .build();

        // 3. Batch H-4 yang alert CLEARANCE-nya sudah pernah dibuat & di-resolve admin -> TIDAK respawn!
        ProductBatch batchResolved = ProductBatch.builder()
                .idProdBatch("B-SOS999-261202")
                .product(produkPanjang)
                .stokAwal(20)
                .stokOnline(8)
                .tanggalExp(FIXED_TODAY.plusDays(4))
                .diskon(new BigDecimal("50.00"))
                .build();

        when(batchRepo.findBatchesExpiringBefore(FIXED_TODAY.plusDays(30)))
                .thenReturn(List.of(batchExpired, batchManual, batchResolved));
        when(alertRepo.existsByProductBatchAndAlertLevel(batchExpired, ExpiryAlertScheduler.LEVEL_EXPIRED))
                .thenReturn(false);
        when(alertRepo.existsByProductBatchAndAlertLevel(batchManual, ExpiryAlertScheduler.LEVEL_CLEARANCE))
                .thenReturn(false);
        // Sudah ada alert (isResolved=true) untuk batchResolved pada level CLEARANCE
        when(alertRepo.existsByProductBatchAndAlertLevel(batchResolved, ExpiryAlertScheduler.LEVEL_CLEARANCE))
                .thenReturn(true);

        scheduler.scanAndGenerateExpiryAlerts();

        // Verifikasi batchExpired tidak diberi diskon clearance 50%
        assertNull(batchExpired.getDiskon());

        // Verifikasi batchManual diskon 15% milik admin tetap terjaga (tidak ditimpa 50%)
        assertEquals(0, new BigDecimal("15.00").compareTo(batchManual.getDiskon()));

        // Verifikasi hanya 2 alert dibuat (batchExpired & batchManual), batchResolved TIDAK respawn
        ArgumentCaptor<ExpiryAlert> alertCaptor = ArgumentCaptor.forClass(ExpiryAlert.class);
        verify(alertRepo, times(2)).save(alertCaptor.capture());

        List<ExpiryAlert> savedAlerts = alertCaptor.getAllValues();
        assertEquals(ExpiryAlertScheduler.LEVEL_EXPIRED, savedAlerts.get(0).getAlertLevel());
        assertTrue(savedAlerts.get(0).getPesan().startsWith("EXPIRED:"));
        assertTrue(savedAlerts.get(0).getPesan().length() <= 255);

        assertEquals(ExpiryAlertScheduler.LEVEL_CLEARANCE, savedAlerts.get(1).getAlertLevel());
        assertTrue(savedAlerts.get(1).getPesan().startsWith("CLEARANCE 15%:"));
        assertTrue(savedAlerts.get(1).getPesan().length() <= 255);
    }
}
