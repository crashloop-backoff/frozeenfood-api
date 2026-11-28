package com.lezzat.b2b2c.frozenfood.service;

import com.lezzat.b2b2c.frozenfood.dto.request.OrderB2CRequest;
import com.lezzat.b2b2c.frozenfood.dto.request.OrderItemRequest;
import com.lezzat.b2b2c.frozenfood.dto.response.LaporanPenjualanResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.OmzetHarianResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.ProdukTerlarisResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.ReportResponse;
import com.lezzat.b2b2c.frozenfood.entity.Customer;
import com.lezzat.b2b2c.frozenfood.entity.Order;
import com.lezzat.b2b2c.frozenfood.entity.OrderItem;
import com.lezzat.b2b2c.frozenfood.entity.Payment;
import com.lezzat.b2b2c.frozenfood.entity.Product;
import com.lezzat.b2b2c.frozenfood.entity.ProductBatch;
import com.lezzat.b2b2c.frozenfood.repository.CustomerRepository;
import com.lezzat.b2b2c.frozenfood.repository.OrderItemRepository;
import com.lezzat.b2b2c.frozenfood.repository.OrderRepository;
import com.lezzat.b2b2c.frozenfood.repository.PaymentRepository;
import com.lezzat.b2b2c.frozenfood.repository.ProductBatchRepository;
import com.lezzat.b2b2c.frozenfood.repository.ProductRepository;
import com.lezzat.b2b2c.frozenfood.repository.TieringPriceRepository;
import com.lezzat.b2b2c.frozenfood.service.core.FefoInventoryService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ReportLabaKotorTest {

    private static final ZoneId JAKARTA = ZoneId.of("Asia/Jakarta");

    @Test
    void labaDenganDiskonClearanceDanTanpaOngkir() {
        Product nugget = Product.builder()
                .idProduk("NGT-001")
                .namaProduk("Nugget Ayam 500g")
                .hargaEceran(new BigDecimal("40000.00"))
                .hargaModal(new BigDecimal("28000.00"))
                .build();
        ProductBatch batchNormal = ProductBatch.builder()
                .idProdBatch("B-NGT001-NORM")
                .product(nugget)
                .build();
        ProductBatch batchClearance = ProductBatch.builder()
                .idProdBatch("B-NGT001-CLR")
                .product(nugget)
                .hargaModal(new BigDecimal("26000.00")) // override modal batch
                .build();

        // Order 1 (LUNAS): 2 unit harga normal 40.000 (modal 28.000) + 1 unit clearance 50% -> 20.000 (modal batch 26.000)
        // Ongkir 15.000 ikut totalTagihan (115.000) tapi TIDAK boleh ikut perhitungan laba kotor!
        Order order = Order.builder()
                .idOrder(UUID.randomUUID())
                .tipeOrder("B2C")
                .status("DIBAYAR")
                .ongkir(new BigDecimal("15000.00"))
                .totalTagihan(new BigDecimal("115000.00"))
                .build();

        OrderItem itemNormal = OrderItem.builder()
                .idOrderItem(UUID.randomUUID())
                .order(order)
                .productBatch(batchNormal)
                .quantity(2)
                .hargaSatuanSnapshot(new BigDecimal("40000.00"))
                .hargaModalSatuan(new BigDecimal("28000.00"))
                .subtotalItem(new BigDecimal("80000.00"))
                .build();
        OrderItem itemClearance = OrderItem.builder()
                .idOrderItem(UUID.randomUUID())
                .order(order)
                .productBatch(batchClearance)
                .quantity(1)
                .hargaSatuanSnapshot(new BigDecimal("20000.00"))
                .hargaModalSatuan(new BigDecimal("26000.00"))
                .subtotalItem(new BigDecimal("20000.00"))
                .build();
        order.setItems(List.of(itemNormal, itemClearance));

        Payment paymentLunas = Payment.builder()
                .idPayment(UUID.randomUUID())
                .order(order)
                .status("LUNAS")
                .jumlah(new BigDecimal("115000.00"))
                .paidAt(LocalDateTime.of(2026, 11, 10, 14, 0))
                .build();

        LocalDate tgl = LocalDate.of(2026, 11, 10);
        ReportResponse summary = ReportService.hitungLaporanOmzet(tgl, tgl, List.of(paymentLunas));

        // Penjualan barang = 80.000 + 20.000 = 100.000 (tanpa ongkir 15.000)
        // HPP = (2 * 28.000) + (1 * 26.000) = 82.000
        // Laba kotor = 100.000 - 82.000 = 18.000 -> margin = 18.00%
        assertEquals(0, new BigDecimal("115000.00").compareTo(summary.totalOmzet()));
        assertEquals(0, new BigDecimal("82000.00").compareTo(summary.hppTotal()));
        assertEquals(0, new BigDecimal("18000.00").compareTo(summary.labaKotor()));
        assertEquals(new BigDecimal("18.00"), summary.marginPersen());
        assertEquals(0L, summary.jumlahItemTanpaModal());
        assertFalse(summary.modalEstimasi());

        // Cek juga harian & produk terlaris
        OmzetHarianResponse harian = ReportService.hitungOmzetHarian(tgl, tgl, List.of(paymentLunas), JAKARTA, JAKARTA);
        assertEquals(0, new BigDecimal("18000.00").compareTo(harian.harian().get(0).labaKotor()));

        LaporanPenjualanResponse penjualan = ReportService.hitungLaporanPenjualan(
                tgl, tgl, List.of(itemNormal, itemClearance), List.of(paymentLunas));
        ProdukTerlarisResponse top = penjualan.produkTerlaris().get(0);
        assertEquals(0, new BigDecimal("18000.00").compareTo(top.labaKotor()));
        assertEquals(new BigDecimal("18.00"), top.marginPersen());
    }

    @Test
    void snapshotModalTidakBerubahSetelahModalProdukDiubah() {
        OrderRepository orderRepo = mock(OrderRepository.class);
        CustomerRepository customerRepo = mock(CustomerRepository.class);
        ProductRepository productRepo = mock(ProductRepository.class);
        ProductBatchRepository batchRepo = mock(ProductBatchRepository.class);
        FefoInventoryService fefoService = mock(FefoInventoryService.class);
        TieringPriceRepository tieringRepo = mock(TieringPriceRepository.class);
        TieringPriceService tieringService = new TieringPriceService(tieringRepo, batchRepo);

        UUID idUser = UUID.randomUUID();
        Customer customer = Customer.builder()
                .idUser(idUser)
                .email("budi@gmail.com")
                .tipeAkun("B2C")
                .isActive(true)
                .build();
        Product produk = Product.builder()
                .idProduk("SOS-001")
                .namaProduk("Sosis Sapi 500g")
                .hargaEceran(new BigDecimal("50000.00"))
                .hargaModal(new BigDecimal("30000.00"))
                .isActive(true)
                .build();
        ProductBatch batch = ProductBatch.builder()
                .idProdBatch("B-SOS001-270501")
                .product(produk)
                .stokOnline(20)
                .tanggalExp(LocalDate.now().plusDays(120))
                .hargaModal(null) // ikut modal produk = 30.000
                .build();

        when(customerRepo.findByEmail("budi@gmail.com")).thenReturn(Optional.of(customer));
        when(productRepo.findById("SOS-001")).thenReturn(Optional.of(produk));
        when(batchRepo.findByProduct_IdProdukAndStokOnlineGreaterThanOrderByTanggalExpAsc("SOS-001", 0))
                .thenReturn(List.of(batch));
        when(tieringRepo.findDynamicB2BPrice("SOS-001", 3)).thenReturn(Optional.empty());
        when(tieringRepo.findByProduct_IdProdukOrderByMinQtyAsc("SOS-001")).thenReturn(List.of());

        ArgumentCaptor<Order> orderCaptor = ArgumentCaptor.forClass(Order.class);
        when(orderRepo.save(orderCaptor.capture())).thenAnswer(inv -> {
            Order o = inv.getArgument(0);
            o.setIdOrder(UUID.randomUUID());
            return o;
        });

        OrderB2CService orderB2CService = new OrderB2CService(
                orderRepo, customerRepo, productRepo, batchRepo, fefoService, tieringService,
                new com.lezzat.b2b2c.frozenfood.security.AccessControlHelper());

        org.springframework.security.core.Authentication auth =
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                        "budi@gmail.com",
                        null,
                        List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_B2C")));

        orderB2CService.createRetailOrder(new OrderB2CRequest(
                idUser,
                List.of(new OrderItemRequest("SOS-001", 3)),
                null
        ), auth);

        Order savedOrder = orderCaptor.getValue();
        assertEquals(1, savedOrder.getItems().size());
        OrderItem savedItem = savedOrder.getItems().get(0);
        assertEquals(0, new BigDecimal("30000.00").compareTo(savedItem.getHargaModalSatuan()));

        // Ubah modal produk & batch SETELAH transaksi terjadi -> snapshot & laba transaksi lama TIDAK berubah!
        produk.setHargaModal(new BigDecimal("45000.00"));
        batch.setHargaModal(new BigDecimal("46000.00"));

        Payment paymentLunas = Payment.builder()
                .idPayment(UUID.randomUUID())
                .order(savedOrder)
                .status("LUNAS")
                .jumlah(savedOrder.getTotalTagihan())
                .paidAt(LocalDateTime.of(2026, 11, 15, 11, 0))
                .build();

        LocalDate tgl = LocalDate.of(2026, 11, 15);
        ReportResponse summary = ReportService.hitungLaporanOmzet(tgl, tgl, List.of(paymentLunas));

        // Harus tetap memakai snapshot 30.000, BUKAN 45.000/46.000!
        // Laba = 3 * (50.000 - 30.000) = 60.000, HPP = 90.000, margin = 40.00%, modalEstimasi = false
        assertEquals(0, new BigDecimal("90000.00").compareTo(summary.hppTotal()));
        assertEquals(0, new BigDecimal("60000.00").compareTo(summary.labaKotor()));
        assertEquals(new BigDecimal("40.00"), summary.marginPersen());
        assertFalse(summary.modalEstimasi());
    }

    @Test
    void itemTanpaModalDikecualikanDariLabaDanModalEstimasiTerdeteksi() {
        Product tanpaModal = Product.builder()
                .idProduk("KTG-001")
                .namaProduk("Kentang 1kg")
                .hargaEceran(new BigDecimal("35000.00"))
                .hargaModal(null)
                .build();
        ProductBatch batchTanpaModal = ProductBatch.builder()
                .idProdBatch("B-KTG001-1")
                .product(tanpaModal)
                .hargaModal(null)
                .build();

        Product lamaEstimasi = Product.builder()
                .idProduk("DMS-001")
                .namaProduk("Dimsum 15pcs")
                .hargaEceran(new BigDecimal("40000.00"))
                .hargaModal(new BigDecimal("28000.00"))
                .build();
        ProductBatch batchLama = ProductBatch.builder()
                .idProdBatch("B-DMS001-1")
                .product(lamaEstimasi)
                .hargaModal(null)
                .build();

        Order order = Order.builder()
                .idOrder(UUID.randomUUID())
                .tipeOrder("B2C")
                .status("DIBAYAR")
                .ongkir(BigDecimal.ZERO)
                .totalTagihan(new BigDecimal("115000.00"))
                .build();

        OrderItem itemTanpaModal = OrderItem.builder()
                .idOrderItem(UUID.randomUUID())
                .order(order)
                .productBatch(batchTanpaModal)
                .quantity(1)
                .hargaSatuanSnapshot(new BigDecimal("35000.00"))
                .hargaModalSatuan(null)
                .subtotalItem(new BigDecimal("35000.00"))
                .build();

        // Transaksi lama: snapshot NULL, namun produk punya hargaModal 28.000 -> dipakai sebagai estimasi
        OrderItem itemEstimasi = OrderItem.builder()
                .idOrderItem(UUID.randomUUID())
                .order(order)
                .productBatch(batchLama)
                .quantity(2)
                .hargaSatuanSnapshot(new BigDecimal("40000.00"))
                .hargaModalSatuan(null)
                .subtotalItem(new BigDecimal("80000.00"))
                .build();

        order.setItems(List.of(itemTanpaModal, itemEstimasi));

        Payment paymentLunas = Payment.builder()
                .idPayment(UUID.randomUUID())
                .order(order)
                .status("LUNAS")
                .jumlah(new BigDecimal("115000.00"))
                .paidAt(LocalDateTime.of(2026, 11, 18, 9, 0))
                .build();

        LocalDate tgl = LocalDate.of(2026, 11, 18);
        ReportResponse summary = ReportService.hitungLaporanOmzet(tgl, tgl, List.of(paymentLunas));

        // itemTanpaModal dikecualikan -> hanya itemEstimasi (80.000 - 56.000 = 24.000, margin 30.00%)
        assertEquals(1L, summary.jumlahItemTanpaModal());
        assertTrue(summary.modalEstimasi());
        assertEquals(0, new BigDecimal("56000.00").compareTo(summary.hppTotal()));
        assertEquals(0, new BigDecimal("24000.00").compareTo(summary.labaKotor()));
        assertEquals(new BigDecimal("30.00"), summary.marginPersen());

        // Kasus hanya item tanpa modal -> laba 0, margin null (tidak menyesatkan)
        Order orderHanyaTanpaModal = Order.builder()
                .idOrder(UUID.randomUUID())
                .tipeOrder("B2C")
                .status("DIBAYAR")
                .items(List.of(itemTanpaModal))
                .build();
        Payment payHanyaTanpaModal = Payment.builder()
                .idPayment(UUID.randomUUID())
                .order(orderHanyaTanpaModal)
                .status("LUNAS")
                .jumlah(new BigDecimal("35000.00"))
                .paidAt(LocalDateTime.of(2026, 11, 18, 10, 0))
                .build();
        ReportResponse onlyNoCost = ReportService.hitungLaporanOmzet(tgl, tgl, List.of(payHanyaTanpaModal));
        assertEquals(1L, onlyNoCost.jumlahItemTanpaModal());
        assertEquals(0, BigDecimal.ZERO.compareTo(onlyNoCost.labaKotor()));
        assertNull(onlyNoCost.marginPersen());
        assertFalse(onlyNoCost.modalEstimasi());
    }

    @Test
    void penjualanNolDanPesananNonLunasTidakTerhitung() {
        LocalDate tgl = LocalDate.of(2026, 11, 20);

        // Penjualan 0 -> margin null
        ReportResponse kosong = ReportService.hitungLaporanOmzet(tgl, tgl, List.of());
        assertEquals(0, BigDecimal.ZERO.compareTo(kosong.totalOmzet()));
        assertEquals(0, BigDecimal.ZERO.compareTo(kosong.hppTotal()));
        assertEquals(0, BigDecimal.ZERO.compareTo(kosong.labaKotor()));
        assertNull(kosong.marginPersen());
        assertEquals(0L, kosong.jumlahItemTanpaModal());
        assertFalse(kosong.modalEstimasi());

        // Pesanan berstatus PENDING tidak ikut terhitung di ringkasan, harian, maupun laba produk terlaris
        Product produk = Product.builder()
                .idProduk("BKS-001")
                .namaProduk("Bakso Sapi")
                .hargaEceran(new BigDecimal("50000.00"))
                .hargaModal(new BigDecimal("30000.00"))
                .build();
        ProductBatch batch = ProductBatch.builder().idProdBatch("B-BKS-1").product(produk).build();
        Order orderPending = Order.builder().idOrder(UUID.randomUUID()).tipeOrder("B2C").status("MENUNGGU_PEMBAYARAN").build();
        OrderItem itemPending = OrderItem.builder()
                .idOrderItem(UUID.randomUUID())
                .order(orderPending)
                .productBatch(batch)
                .quantity(2)
                .hargaSatuanSnapshot(new BigDecimal("50000.00"))
                .hargaModalSatuan(new BigDecimal("30000.00"))
                .subtotalItem(new BigDecimal("100000.00"))
                .build();
        orderPending.setItems(List.of(itemPending));

        Payment paymentPending = Payment.builder()
                .idPayment(UUID.randomUUID())
                .order(orderPending)
                .status("PENDING")
                .jumlah(new BigDecimal("100000.00"))
                .paidAt(LocalDateTime.of(2026, 11, 20, 12, 0))
                .build();

        ReportResponse resPending = ReportService.hitungLaporanOmzet(tgl, tgl, List.of(paymentPending));
        assertEquals(0L, resPending.jumlahTransaksiLunas());
        assertEquals(0, BigDecimal.ZERO.compareTo(resPending.totalOmzet()));
        assertEquals(0, BigDecimal.ZERO.compareTo(resPending.labaKotor()));
        assertNull(resPending.marginPersen());

        LaporanPenjualanResponse penjualan = ReportService.hitungLaporanPenjualan(
                tgl, tgl, List.of(itemPending), List.of(paymentPending));
        assertEquals(1, penjualan.produkTerlaris().size());
        assertNull(penjualan.produkTerlaris().get(0).labaKotor());
        assertNull(penjualan.produkTerlaris().get(0).marginPersen());

        // Verifikasi pemanggilan repository di getLaporanOmzet
        PaymentRepository payRepo = mock(PaymentRepository.class);
        OrderItemRepository itemRepo = mock(OrderItemRepository.class);
        when(payRepo.findLunasWithFullItemsBetween(any(), any(), any())).thenReturn(List.of());
        ReportService svc = new ReportService(payRepo, itemRepo);
        ReportResponse viaSvc = svc.getLaporanOmzet(tgl, tgl);
        assertNull(viaSvc.marginPersen());
    }
}
