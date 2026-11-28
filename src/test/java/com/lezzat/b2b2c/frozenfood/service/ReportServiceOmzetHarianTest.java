package com.lezzat.b2b2c.frozenfood.service;

import com.lezzat.b2b2c.frozenfood.dto.response.OmzetHarianResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.OmzetHarianResponse.ItemHarian;
import com.lezzat.b2b2c.frozenfood.entity.Order;
import com.lezzat.b2b2c.frozenfood.entity.OrderItem;
import com.lezzat.b2b2c.frozenfood.entity.Payment;
import com.lezzat.b2b2c.frozenfood.exception.InvalidReportRangeException;
import com.lezzat.b2b2c.frozenfood.repository.OrderItemRepository;
import com.lezzat.b2b2c.frozenfood.repository.PaymentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReportServiceOmzetHarianTest {

    private static final ZoneId JAKARTA = ZoneId.of("Asia/Jakarta");
    private static final ZoneId UTC = ZoneId.of("UTC");

    private PaymentRepository paymentRepository;
    private OrderItemRepository orderItemRepository;
    private ReportService reportService;

    @BeforeEach
    void setUp() {
        paymentRepository = mock(PaymentRepository.class);
        orderItemRepository = mock(OrderItemRepository.class);
        reportService = new ReportService(paymentRepository, orderItemRepository);
    }

    @Test
    void getOmzetHarian_hariKosongTerisiNolDanAgregasiKanalSertaUnitBenar() {
        LocalDate dari = LocalDate.of(2026, 11, 1);
        LocalDate sampai = LocalDate.of(2026, 11, 4);

        Payment p1 = buatPayment("LUNAS", "B2C", new BigDecimal("120000"), LocalDateTime.of(2026, 11, 1, 10, 15), 2, 3);
        Payment p2 = buatPayment("LUNAS", "B2B", new BigDecimal("350000"), LocalDateTime.of(2026, 11, 1, 15, 0), 10);
        Payment p3Pending = buatPayment("PENDING", "B2C", new BigDecimal("999000"), LocalDateTime.of(2026, 11, 2, 12, 0), 5);
        Payment p4 = buatPayment("LUNAS", "B2C", new BigDecimal("85000"), LocalDateTime.of(2026, 11, 4, 9, 30), 1);

        when(paymentRepository.findLunasWithOrderItemsInRange(
                eq("LUNAS"),
                eq(LocalDateTime.of(2026, 11, 1, 0, 0)),
                eq(LocalDateTime.of(2026, 11, 5, 0, 0))))
                .thenReturn(List.of(p1, p2, p3Pending, p4));

        OmzetHarianResponse res = reportService.getOmzetHarian(dari, sampai, JAKARTA);

        assertEquals(dari, res.periode().dari());
        assertEquals(sampai, res.periode().sampai());
        assertEquals(4, res.harian().size());

        // 1 Nov: gabungan B2C + B2B
        ItemHarian h1 = res.harian().get(0);
        assertEquals(LocalDate.of(2026, 11, 1), h1.tanggal());
        assertEquals(new BigDecimal("470000"), h1.omzetBersih());
        assertEquals(2L, h1.jumlahTransaksi());
        assertEquals(new BigDecimal("120000"), h1.omzetB2C());
        assertEquals(new BigDecimal("350000"), h1.omzetB2B());
        assertEquals(15, h1.unitTerjual());

        // 2 Nov: hanya PENDING -> tetap 0
        ItemHarian h2 = res.harian().get(1);
        assertEquals(LocalDate.of(2026, 11, 2), h2.tanggal());
        assertEquals(BigDecimal.ZERO, h2.omzetBersih());
        assertEquals(0L, h2.jumlahTransaksi());
        assertEquals(BigDecimal.ZERO, h2.omzetB2C());
        assertEquals(BigDecimal.ZERO, h2.omzetB2B());
        assertEquals(0, h2.unitTerjual());

        // 3 Nov: hari kosong tanpa transaksi -> 0
        ItemHarian h3 = res.harian().get(2);
        assertEquals(LocalDate.of(2026, 11, 3), h3.tanggal());
        assertEquals(BigDecimal.ZERO, h3.omzetBersih());
        assertEquals(0L, h3.jumlahTransaksi());
        assertEquals(BigDecimal.ZERO, h3.omzetB2C());
        assertEquals(BigDecimal.ZERO, h3.omzetB2B());
        assertEquals(0, h3.unitTerjual());

        // 4 Nov: B2C saja
        ItemHarian h4 = res.harian().get(3);
        assertEquals(LocalDate.of(2026, 11, 4), h4.tanggal());
        assertEquals(new BigDecimal("85000"), h4.omzetBersih());
        assertEquals(1L, h4.jumlahTransaksi());
        assertEquals(new BigDecimal("85000"), h4.omzetB2C());
        assertEquals(BigDecimal.ZERO, h4.omzetB2B());
        assertEquals(1, h4.unitTerjual());
    }

    @Test
    void getOmzetHarian_batasTengahMalamZonaAsiaJakarta_diServerJakartaMaupunUtc() {
        LocalDate dari = LocalDate.of(2026, 11, 10);
        LocalDate sampai = LocalDate.of(2026, 11, 11);

        // 1) Kasus sumber waktu sudah di Asia/Jakarta (23:59:59.999999999 vs 00:00:00.000)
        Payment akhirHari10Wib = buatPayment("LUNAS", "B2C", new BigDecimal("50000"),
                LocalDateTime.of(2026, 11, 10, 23, 59, 59, 999_000_000), 2);
        Payment awalHari11Wib = buatPayment("LUNAS", "B2C", new BigDecimal("75000"),
                LocalDateTime.of(2026, 11, 11, 0, 0, 0, 0), 3);
        Payment lewatHari12Wib = buatPayment("LUNAS", "B2C", new BigDecimal("99000"),
                LocalDateTime.of(2026, 11, 12, 0, 0, 0, 0), 4);

        OmzetHarianResponse resWib = ReportService.hitungOmzetHarian(
                dari, sampai, List.of(akhirHari10Wib, awalHari11Wib, lewatHari12Wib), JAKARTA, JAKARTA);

        assertEquals(2, resWib.harian().size());
        assertEquals(new BigDecimal("50000"), resWib.harian().get(0).omzetBersih());
        assertEquals(1L, resWib.harian().get(0).jumlahTransaksi());
        assertEquals(new BigDecimal("75000"), resWib.harian().get(1).omzetBersih());
        assertEquals(1L, resWib.harian().get(1).jumlahTransaksi());

        // 2) Kasus JVM berada di UTC: 16:59:59 UTC = 23:59:59 WIB (10 Nov),
        //    sedangkan 17:00:00 UTC = 00:00:00 WIB (11 Nov).
        Payment sebelumTengahMalamWibDalamUtc = buatPayment("LUNAS", "B2C", new BigDecimal("60000"),
                LocalDateTime.of(2026, 11, 10, 16, 59, 59), 1);
        Payment tepatTengahMalamWibDalamUtc = buatPayment("LUNAS", "B2B", new BigDecimal("140000"),
                LocalDateTime.of(2026, 11, 10, 17, 0, 0), 4);

        when(paymentRepository.findLunasWithOrderItemsInRange(eq("LUNAS"), any(), any()))
                .thenReturn(List.of(sebelumTengahMalamWibDalamUtc, tepatTengahMalamWibDalamUtc));

        OmzetHarianResponse resUtc = reportService.getOmzetHarian(dari, sampai, UTC);

        // Pastikan batas query dikonversi ke UTC: [2026-11-09 17:00, 2026-11-11 17:00)
        verify(paymentRepository).findLunasWithOrderItemsInRange(
                "LUNAS",
                LocalDateTime.of(2026, 11, 9, 17, 0),
                LocalDateTime.of(2026, 11, 11, 17, 0));

        assertEquals(new BigDecimal("60000"), resUtc.harian().get(0).omzetBersih());
        assertEquals(new BigDecimal("60000"), resUtc.harian().get(0).omzetB2C());
        assertEquals(1, resUtc.harian().get(0).unitTerjual());

        assertEquals(new BigDecimal("140000"), resUtc.harian().get(1).omzetBersih());
        assertEquals(new BigDecimal("140000"), resUtc.harian().get(1).omzetB2B());
        assertEquals(4, resUtc.harian().get(1).unitTerjual());
    }

    @Test
    void getOmzetHarian_validasiRentangMaks366HariDanUrutanTanggal() {
        LocalDate awal366 = LocalDate.of(2026, 1, 1);
        LocalDate akhir366 = LocalDate.of(2027, 1, 1); // inklusif 366 hari -> sah
        when(paymentRepository.findLunasWithOrderItemsInRange(eq("LUNAS"), any(), any()))
                .thenReturn(List.of());

        OmzetHarianResponse res366 = reportService.getOmzetHarian(awal366, akhir366, JAKARTA);
        assertEquals(366, res366.harian().size());

        LocalDate akhir367 = LocalDate.of(2027, 1, 2); // inklusif 367 hari -> 400
        assertThrows(InvalidReportRangeException.class,
                () -> reportService.getOmzetHarian(awal366, akhir367, JAKARTA));

        assertThrows(InvalidReportRangeException.class,
                () -> reportService.getOmzetHarian(LocalDate.of(2026, 11, 28), LocalDate.of(2026, 11, 1), JAKARTA));
    }

    private Payment buatPayment(
            String status,
            String tipeOrder,
            BigDecimal jumlah,
            LocalDateTime paidAt,
            int... quantities
    ) {
        Order order = Order.builder()
                .idOrder(UUID.randomUUID())
                .tipeOrder(tipeOrder)
                .status("DIBAYAR")
                .totalTagihan(jumlah)
                .ongkir(BigDecimal.ZERO)
                .build();

        List<OrderItem> items = java.util.Arrays.stream(quantities)
                .mapToObj(q -> OrderItem.builder()
                        .idOrderItem(UUID.randomUUID())
                        .order(order)
                        .quantity(q)
                        .hargaSatuanSnapshot(BigDecimal.TEN)
                        .subtotalItem(BigDecimal.TEN)
                        .build())
                .toList();
        order.setItems(items);

        return Payment.builder()
                .idPayment(UUID.randomUUID())
                .order(order)
                .status(status)
                .jumlah(jumlah)
                .paidAt(paidAt)
                .build();
    }
}
