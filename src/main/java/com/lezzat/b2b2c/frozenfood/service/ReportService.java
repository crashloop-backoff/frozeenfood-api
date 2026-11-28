package com.lezzat.b2b2c.frozenfood.service;

import com.lezzat.b2b2c.frozenfood.dto.response.LaporanPenjualanResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.OmzetHarianResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.OmzetHarianResponse.ItemHarian;
import com.lezzat.b2b2c.frozenfood.dto.response.OmzetHarianResponse.Periode;
import com.lezzat.b2b2c.frozenfood.dto.response.ProdukTerlarisResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.ReportResponse;
import com.lezzat.b2b2c.frozenfood.entity.Order;
import com.lezzat.b2b2c.frozenfood.entity.OrderItem;
import com.lezzat.b2b2c.frozenfood.entity.Payment;
import com.lezzat.b2b2c.frozenfood.entity.ProductBatch;
import com.lezzat.b2b2c.frozenfood.exception.InvalidReportRangeException;
import com.lezzat.b2b2c.frozenfood.repository.OrderItemRepository;
import com.lezzat.b2b2c.frozenfood.repository.PaymentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Dua laporan dengan sumber data BEDA, sengaja dipisah sesuai UC-31 vs UC-32:
 * - getLaporanOmzet() = UC-32 Laporan Keuangan: dari Payment berstatus LUNAS
 *   (uang yang benar-benar masuk, termasuk ongkir bila tercatat di totalTagihan),
 *   ditambah perhitungan HPP & laba kotor dari OrderItem pesanan LUNAS (tanpa ongkir).
 * - getLaporanPenjualan() = UC-31 Laporan Penjualan: dari OrderItem (volume
 *   pesanan & unit terjual), TIDAK bergantung pada status pembayaran — kecuali
 *   kolom labaKotor & marginPersen per produk yang HANYA menghitung pesanan LUNAS.
 */
@Service
@RequiredArgsConstructor
public class ReportService {

    private static final String STATUS_LUNAS = "LUNAS";
    private static final String TIPE_B2C = "B2C";
    private static final String TIPE_B2B = "B2B";
    private static final int TOP_PRODUK_LIMIT = 5;
    private static final ZoneId ZONE_JAKARTA = ZoneId.of("Asia/Jakarta");
    private static final long MAX_RENTANG_OMZET_HARIAN = 366L;
    private static final BigDecimal SERATUS = BigDecimal.valueOf(100);

    private final PaymentRepository paymentRepository;
    private final OrderItemRepository orderItemRepository;

    @Transactional(readOnly = true)
    public ReportResponse getLaporanOmzet(LocalDate periodeMulai, LocalDate periodeAkhir) {
        LocalDateTime awal = periodeMulai.atStartOfDay();
        LocalDateTime akhir = periodeAkhir.atTime(java.time.LocalTime.MAX);

        List<Payment> pembayaranLunas =
                paymentRepository.findLunasWithFullItemsBetween(STATUS_LUNAS, awal, akhir);

        return hitungLaporanOmzet(periodeMulai, periodeAkhir, pembayaranLunas);
    }

    /**
     * Fungsi murni kalkulasi ringkasan omzet (definisi eksisting tetap) + HPP, laba kotor,
     * margin %, jumlahItemTanpaModal, dan modalEstimasi dari Payment berstatus LUNAS.
     */
    public static ReportResponse hitungLaporanOmzet(
            LocalDate periodeMulai,
            LocalDate periodeAkhir,
            List<Payment> pembayaranInput
    ) {
        BigDecimal totalOmzet = BigDecimal.ZERO;
        BigDecimal totalOmzetB2C = BigDecimal.ZERO;
        BigDecimal totalOmzetB2B = BigDecimal.ZERO;
        long jumlahTransaksi = 0L;

        BigDecimal hppTotal = BigDecimal.ZERO;
        BigDecimal labaKotor = BigDecimal.ZERO;
        BigDecimal penjualanBarangBermodal = BigDecimal.ZERO;
        long jumlahItemTanpaModal = 0L;
        boolean modalEstimasi = false;

        if (pembayaranInput != null) {
            for (Payment payment : pembayaranInput) {
                if (payment == null || !STATUS_LUNAS.equalsIgnoreCase(payment.getStatus())) {
                    continue;
                }
                if (payment.getOrder() != null
                        && "DIBATALKAN".equalsIgnoreCase(payment.getOrder().getStatus())) {
                    continue;
                }

                BigDecimal jumlah = payment.getJumlah() == null ? BigDecimal.ZERO : payment.getJumlah();
                totalOmzet = totalOmzet.add(jumlah);
                jumlahTransaksi++;

                Order order = payment.getOrder();
                if (order != null) {
                    String tipeOrder = order.getTipeOrder();
                    if (TIPE_B2C.equalsIgnoreCase(tipeOrder)) {
                        totalOmzetB2C = totalOmzetB2C.add(jumlah);
                    } else if (TIPE_B2B.equalsIgnoreCase(tipeOrder)) {
                        totalOmzetB2B = totalOmzetB2B.add(jumlah);
                    }

                    if (order.getItems() != null) {
                        for (OrderItem item : order.getItems()) {
                            if (item == null) {
                                continue;
                            }
                            int qty = item.getQuantity() == null ? 0 : item.getQuantity();
                            if (qty <= 0) {
                                continue;
                            }

                            ModalResolusi modal = resolveModalUntukLaporan(item);
                            if (modal.modalSatuan() == null) {
                                jumlahItemTanpaModal++;
                                continue;
                            }
                            if (modal.estimasi()) {
                                modalEstimasi = true;
                            }

                            BigDecimal qtyBd = BigDecimal.valueOf(qty);
                            BigDecimal hargaJualUnit = resolveHargaJualUnit(item);
                            BigDecimal penjualanItem = hargaJualUnit.multiply(qtyBd);
                            BigDecimal hppItem = modal.modalSatuan().multiply(qtyBd);
                            BigDecimal labaItem = hargaJualUnit.subtract(modal.modalSatuan()).multiply(qtyBd);

                            penjualanBarangBermodal = penjualanBarangBermodal.add(penjualanItem);
                            hppTotal = hppTotal.add(hppItem);
                            labaKotor = labaKotor.add(labaItem);
                        }
                    }
                }
            }
        }

        BigDecimal rataRata = jumlahTransaksi == 0
                ? BigDecimal.ZERO
                : totalOmzet.divide(BigDecimal.valueOf(jumlahTransaksi), 2, RoundingMode.HALF_UP);

        BigDecimal marginPersen = hitungMarginPersen(labaKotor, penjualanBarangBermodal);

        return new ReportResponse(
                periodeMulai,
                periodeAkhir,
                totalOmzet,
                jumlahTransaksi,
                rataRata,
                totalOmzetB2C,
                totalOmzetB2B,
                hppTotal,
                labaKotor,
                marginPersen,
                jumlahItemTanpaModal,
                modalEstimasi
        );
    }

    @Transactional(readOnly = true)
    public LaporanPenjualanResponse getLaporanPenjualan(LocalDate periodeMulai, LocalDate periodeAkhir) {
        LocalDateTime awal = periodeMulai.atStartOfDay();
        LocalDateTime akhir = periodeAkhir.atTime(java.time.LocalTime.MAX);

        List<OrderItem> items = orderItemRepository.findForLaporanPenjualan(awal, akhir);
        List<Payment> pembayaranLunas =
                paymentRepository.findLunasWithFullItemsBetween(STATUS_LUNAS, awal, akhir);

        return hitungLaporanPenjualan(periodeMulai, periodeAkhir, items, pembayaranLunas);
    }

    /**
     * Fungsi murni kalkulasi laporan penjualan (volume & unit tetap dari order non-batal),
     * sementara labaKotor & marginPersen per produk dihitung HANYA dari transaksi LUNAS tanpa ongkir.
     */
    public static LaporanPenjualanResponse hitungLaporanPenjualan(
            LocalDate periodeMulai,
            LocalDate periodeAkhir,
            List<OrderItem> items,
            List<Payment> pembayaranLunas
    ) {
        java.util.Set<UUID> idPesananUnik = new java.util.HashSet<>();
        java.util.Set<UUID> idPesananB2C = new java.util.HashSet<>();
        java.util.Set<UUID> idPesananB2B = new java.util.HashSet<>();

        int totalUnitTerjual = 0;
        int unitTerjualB2C = 0;
        int unitTerjualB2B = 0;

        // key = idProduk, value = [namaProduk, totalUnit, totalPenjualan]
        Map<String, ProdukAkumulasi> akumulasiPerProduk = new LinkedHashMap<>();

        if (items != null) {
            for (OrderItem item : items) {
                UUID idOrder = item.getOrder().getIdOrder();
                idPesananUnik.add(idOrder);

                int qty = item.getQuantity() == null ? 0 : item.getQuantity();
                totalUnitTerjual += qty;

                String tipeOrder = item.getOrder().getTipeOrder();
                if (TIPE_B2C.equalsIgnoreCase(tipeOrder)) {
                    idPesananB2C.add(idOrder);
                    unitTerjualB2C += qty;
                } else if (TIPE_B2B.equalsIgnoreCase(tipeOrder)) {
                    idPesananB2B.add(idOrder);
                    unitTerjualB2B += qty;
                }

                String idProduk = item.getProductBatch().getProduct().getIdProduk();
                String namaProduk = item.getProductBatch().getProduct().getNamaProduk();
                BigDecimal subtotal = item.getSubtotalItem() == null ? BigDecimal.ZERO : item.getSubtotalItem();

                akumulasiPerProduk.computeIfAbsent(idProduk, k -> new ProdukAkumulasi(idProduk, namaProduk))
                        .tambah(qty, subtotal);
            }
        }

        // Akumulasi laba kotor & penjualan barang bermodal per produk (HANYA dari Payment LUNAS)
        Map<String, ProdukLabaAkumulasi> labaPerProduk = new HashMap<>();
        if (pembayaranLunas != null) {
            for (Payment payment : pembayaranLunas) {
                if (payment == null
                        || !STATUS_LUNAS.equalsIgnoreCase(payment.getStatus())
                        || payment.getOrder() == null
                        || payment.getOrder().getItems() == null) {
                    continue;
                }
                for (OrderItem item : payment.getOrder().getItems()) {
                    if (item == null || item.getProductBatch() == null || item.getProductBatch().getProduct() == null) {
                        continue;
                    }
                    int qty = item.getQuantity() == null ? 0 : item.getQuantity();
                    if (qty <= 0) {
                        continue;
                    }

                    ModalResolusi modal = resolveModalUntukLaporan(item);
                    if (modal.modalSatuan() == null) {
                        continue; // item tanpa modal dikecualikan agar tidak menyesatkan
                    }

                    String idProduk = item.getProductBatch().getProduct().getIdProduk();
                    BigDecimal qtyBd = BigDecimal.valueOf(qty);
                    BigDecimal hargaJualUnit = resolveHargaJualUnit(item);
                    BigDecimal penjualanItem = hargaJualUnit.multiply(qtyBd);
                    BigDecimal labaItem = hargaJualUnit.subtract(modal.modalSatuan()).multiply(qtyBd);

                    labaPerProduk.computeIfAbsent(idProduk, k -> new ProdukLabaAkumulasi())
                            .tambah(penjualanItem, labaItem);
                }
            }
        }

        List<ProdukTerlarisResponse> produkTerlaris = akumulasiPerProduk.values().stream()
                .sorted(Comparator.comparingInt((ProdukAkumulasi p) -> p.totalUnit).reversed())
                .limit(TOP_PRODUK_LIMIT)
                .map(p -> {
                    ProdukLabaAkumulasi labaAcc = labaPerProduk.get(p.idProduk);
                    BigDecimal labaProduk = (labaAcc != null && labaAcc.adaItemBermodal)
                            ? labaAcc.labaKotor
                            : null;
                    BigDecimal marginProduk = (labaAcc != null && labaAcc.adaItemBermodal)
                            ? hitungMarginPersen(labaAcc.labaKotor, labaAcc.penjualanBermodal)
                            : null;
                    return new ProdukTerlarisResponse(
                            p.idProduk,
                            p.namaProduk,
                            p.totalUnit,
                            p.totalPenjualan,
                            labaProduk,
                            marginProduk
                    );
                })
                .toList();

        return new LaporanPenjualanResponse(
                periodeMulai,
                periodeAkhir,
                (long) idPesananUnik.size(),
                totalUnitTerjual,
                (long) idPesananB2C.size(),
                (long) idPesananB2B.size(),
                unitTerjualB2C,
                unitTerjualB2B,
                produkTerlaris
        );
    }

    @Transactional(readOnly = true)
    public OmzetHarianResponse getOmzetHarian(LocalDate dari, LocalDate sampai) {
        return getOmzetHarian(dari, sampai, ZoneId.systemDefault());
    }

    OmzetHarianResponse getOmzetHarian(LocalDate dari, LocalDate sampai, ZoneId sourceZone) {
        validasiRentangHarian(dari, sampai);
        ZoneId zonaSumber = sourceZone != null ? sourceZone : ZoneId.systemDefault();

        LocalDateTime awal = dari.atStartOfDay(ZONE_JAKARTA)
                .withZoneSameInstant(zonaSumber)
                .toLocalDateTime();
        LocalDateTime akhirEksklusif = sampai.plusDays(1)
                .atStartOfDay(ZONE_JAKARTA)
                .withZoneSameInstant(zonaSumber)
                .toLocalDateTime();

        List<Payment> pembayaranLunas =
                paymentRepository.findLunasWithOrderItemsInRange(STATUS_LUNAS, awal, akhirEksklusif);

        return hitungOmzetHarian(dari, sampai, pembayaranLunas, zonaSumber, ZONE_JAKARTA);
    }

    /**
     * Fungsi murni agregasi omzet dan laba kotor harian berbasis pembayaran LUNAS dengan
     * batas hari memakai zona target (Asia/Jakarta). Hari tanpa transaksi diisi nol.
     */
    public static OmzetHarianResponse hitungOmzetHarian(
            LocalDate dari,
            LocalDate sampai,
            List<Payment> pembayaranLunas,
            ZoneId sourceZone,
            ZoneId targetZone
    ) {
        validasiRentangHarian(dari, sampai);
        ZoneId zonaSumber = sourceZone != null ? sourceZone : ZONE_JAKARTA;
        ZoneId zonaTarget = targetZone != null ? targetZone : ZONE_JAKARTA;

        Map<LocalDate, HarianAkumulasi> harianMap = new LinkedHashMap<>();
        for (LocalDate tgl = dari; !tgl.isAfter(sampai); tgl = tgl.plusDays(1)) {
            harianMap.put(tgl, new HarianAkumulasi());
        }

        if (pembayaranLunas != null) {
            for (Payment payment : pembayaranLunas) {
                if (payment == null
                        || !STATUS_LUNAS.equalsIgnoreCase(payment.getStatus())
                        || payment.getPaidAt() == null) {
                    continue;
                }

                LocalDate tanggalHari = payment.getPaidAt()
                        .atZone(zonaSumber)
                        .withZoneSameInstant(zonaTarget)
                        .toLocalDate();

                HarianAkumulasi acc = harianMap.get(tanggalHari);
                if (acc == null) {
                    continue;
                }

                BigDecimal jumlah = payment.getJumlah() == null ? BigDecimal.ZERO : payment.getJumlah();
                acc.omzetBersih = acc.omzetBersih.add(jumlah);
                acc.jumlahTransaksi++;

                Order order = payment.getOrder();
                if (order != null) {
                    String tipeOrder = order.getTipeOrder();
                    if (TIPE_B2C.equalsIgnoreCase(tipeOrder)) {
                        acc.omzetB2C = acc.omzetB2C.add(jumlah);
                    } else if (TIPE_B2B.equalsIgnoreCase(tipeOrder)) {
                        acc.omzetB2B = acc.omzetB2B.add(jumlah);
                    }

                    if (order.getItems() != null) {
                        for (OrderItem item : order.getItems()) {
                            if (item == null) {
                                continue;
                            }
                            int qty = item.getQuantity() == null ? 0 : item.getQuantity();
                            acc.unitTerjual += qty;
                            if (qty <= 0) {
                                continue;
                            }

                            ModalResolusi modal = resolveModalUntukLaporan(item);
                            if (modal.modalSatuan() != null) {
                                BigDecimal hargaJualUnit = resolveHargaJualUnit(item);
                                BigDecimal labaItem = hargaJualUnit
                                        .subtract(modal.modalSatuan())
                                        .multiply(BigDecimal.valueOf(qty));
                                acc.labaKotor = acc.labaKotor.add(labaItem);
                            }
                        }
                    }
                }
            }
        }

        List<ItemHarian> harian = new ArrayList<>(harianMap.size());
        for (Map.Entry<LocalDate, HarianAkumulasi> entry : harianMap.entrySet()) {
            HarianAkumulasi acc = entry.getValue();
            harian.add(new ItemHarian(
                    entry.getKey(),
                    acc.omzetBersih,
                    acc.jumlahTransaksi,
                    acc.omzetB2C,
                    acc.omzetB2B,
                    acc.unitTerjual,
                    acc.labaKotor
            ));
        }

        return new OmzetHarianResponse(new Periode(dari, sampai), List.copyOf(harian));
    }

    private static ModalResolusi resolveModalUntukLaporan(OrderItem item) {
        if (item == null) {
            return new ModalResolusi(null, false);
        }
        if (item.getHargaModalSatuan() != null) {
            return new ModalResolusi(item.getHargaModalSatuan(), false);
        }
        ProductBatch batch = item.getProductBatch();
        if (batch != null) {
            if (batch.getHargaModal() != null) {
                return new ModalResolusi(batch.getHargaModal(), true);
            }
            if (batch.getProduct() != null && batch.getProduct().getHargaModal() != null) {
                return new ModalResolusi(batch.getProduct().getHargaModal(), true);
            }
        }
        return new ModalResolusi(null, false);
    }

    private static BigDecimal resolveHargaJualUnit(OrderItem item) {
        if (item == null) {
            return BigDecimal.ZERO;
        }
        if (item.getHargaSatuanSnapshot() != null) {
            return item.getHargaSatuanSnapshot();
        }
        int qty = item.getQuantity() == null ? 0 : item.getQuantity();
        if (qty > 0 && item.getSubtotalItem() != null) {
            return item.getSubtotalItem().divide(BigDecimal.valueOf(qty), 2, RoundingMode.HALF_UP);
        }
        return BigDecimal.ZERO;
    }

    private static BigDecimal hitungMarginPersen(BigDecimal labaKotor, BigDecimal penjualanBarang) {
        if (penjualanBarang == null || penjualanBarang.compareTo(BigDecimal.ZERO) <= 0) {
            return null;
        }
        return labaKotor.multiply(SERATUS)
                .divide(penjualanBarang, 2, RoundingMode.HALF_UP);
    }

    private static void validasiRentangHarian(LocalDate dari, LocalDate sampai) {
        if (dari == null || sampai == null) {
            throw new InvalidReportRangeException("Parameter 'dari' dan 'sampai' wajib diisi");
        }
        if (dari.isAfter(sampai)) {
            throw new InvalidReportRangeException(
                    "Parameter 'dari' (" + dari + ") tidak boleh lebih lambat dari 'sampai' (" + sampai + ")");
        }
        long jumlahHari = ChronoUnit.DAYS.between(dari, sampai) + 1;
        if (jumlahHari > MAX_RENTANG_OMZET_HARIAN) {
            throw new InvalidReportRangeException(
                    "Rentang tanggal maksimal " + MAX_RENTANG_OMZET_HARIAN + " hari (diminta: " + jumlahHari + " hari)");
        }
    }

    private record ModalResolusi(BigDecimal modalSatuan, boolean estimasi) {
    }

    private static final class HarianAkumulasi {
        private BigDecimal omzetBersih = BigDecimal.ZERO;
        private long jumlahTransaksi = 0L;
        private BigDecimal omzetB2C = BigDecimal.ZERO;
        private BigDecimal omzetB2B = BigDecimal.ZERO;
        private int unitTerjual = 0;
        private BigDecimal labaKotor = BigDecimal.ZERO;
    }

    private static final class ProdukLabaAkumulasi {
        private BigDecimal penjualanBermodal = BigDecimal.ZERO;
        private BigDecimal labaKotor = BigDecimal.ZERO;
        private boolean adaItemBermodal = false;

        void tambah(BigDecimal penjualan, BigDecimal laba) {
            this.penjualanBermodal = this.penjualanBermodal.add(penjualan);
            this.labaKotor = this.labaKotor.add(laba);
            this.adaItemBermodal = true;
        }
    }

    /** Helper akumulasi internal — tidak dipakai di luar method hitungLaporanPenjualan(). */
    private static class ProdukAkumulasi {
        private final String idProduk;
        private final String namaProduk;
        private int totalUnit = 0;
        private BigDecimal totalPenjualan = BigDecimal.ZERO;

        ProdukAkumulasi(String idProduk, String namaProduk) {
            this.idProduk = idProduk;
            this.namaProduk = namaProduk;
        }

        void tambah(int qty, BigDecimal subtotal) {
            this.totalUnit += qty;
            this.totalPenjualan = this.totalPenjualan.add(subtotal);
        }
    }
}
