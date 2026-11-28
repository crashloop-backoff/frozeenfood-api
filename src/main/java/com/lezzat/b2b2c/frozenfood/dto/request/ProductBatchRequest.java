package com.lezzat.b2b2c.frozenfood.dto.request;

import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;
import java.time.LocalDate;

public record ProductBatchRequest(
        @NotBlank(message = "ID Produk wajib diisi")
        String productId,

        @NotNull(message = "Stok awal wajib diisi")
        @Min(value = 1, message = "Stok awal minimal 1")
        Integer stokAwal,

        @NotNull(message = "Tanggal kedaluwarsa wajib diisi")
        @Future(message = "Tanggal kedaluwarsa harus di masa depan")
        LocalDate tanggalExp,

        BigDecimal hargaOverride,

        BigDecimal diskon,

        @PositiveOrZero(message = "Harga modal batch harus bernilai 0 atau positif")
        BigDecimal hargaModal
) {
    public ProductBatchRequest(
            String productId,
            Integer stokAwal,
            LocalDate tanggalExp,
            BigDecimal hargaOverride,
            BigDecimal diskon
    ) {
        this(productId, stokAwal, tanggalExp, hargaOverride, diskon, null);
    }
}