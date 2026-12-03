package com.lezzat.b2b2c.frozenfood.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;

public record ReportResponse(
        LocalDate periodeMulai,
        LocalDate periodeAkhir,
        BigDecimal totalOmzet,
        Long jumlahTransaksiLunas,
        BigDecimal rataRataTransaksi,
        BigDecimal totalOmzetB2C,
        BigDecimal totalOmzetB2B,
        BigDecimal hppTotal,
        BigDecimal labaKotor,
        BigDecimal marginPersen,
        long jumlahItemTanpaModal,
        boolean modalEstimasi
) {
    public ReportResponse(
            LocalDate periodeMulai,
            LocalDate periodeAkhir,
            BigDecimal totalOmzet,
            Long jumlahTransaksiLunas,
            BigDecimal rataRataTransaksi,
            BigDecimal totalOmzetB2C,
            BigDecimal totalOmzetB2B
    ) {
        this(
                periodeMulai,
                periodeAkhir,
                totalOmzet,
                jumlahTransaksiLunas,
                rataRataTransaksi,
                totalOmzetB2C,
                totalOmzetB2B,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                null,
                0L,
                false
        );
    }
}
