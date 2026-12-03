package com.lezzat.b2b2c.frozenfood.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Respons rincian omzet dan laba kotor harian berbasis pembayaran LUNAS (khusus ADMIN).
 * Hari tanpa transaksi dalam rentang periode tetap dikembalikan bernilai 0.
 */
public record OmzetHarianResponse(
        Periode periode,
        List<ItemHarian> harian
) {
    public record Periode(LocalDate dari, LocalDate sampai) {
    }

    public record ItemHarian(
            LocalDate tanggal,
            BigDecimal omzetBersih,
            long jumlahTransaksi,
            BigDecimal omzetB2C,
            BigDecimal omzetB2B,
            int unitTerjual,
            BigDecimal labaKotor
    ) {
        public ItemHarian(
                LocalDate tanggal,
                BigDecimal omzetBersih,
                long jumlahTransaksi,
                BigDecimal omzetB2C,
                BigDecimal omzetB2B,
                int unitTerjual
        ) {
            this(tanggal, omzetBersih, jumlahTransaksi, omzetB2C, omzetB2B, unitTerjual, BigDecimal.ZERO);
        }
    }
}
