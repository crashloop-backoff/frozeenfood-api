package com.lezzat.b2b2c.frozenfood.dto.request;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ChatAttachedProductDto(
        String idProduk,
        String namaProduk,
        String kategori,
        BigDecimal harga,
        String gambar,
        Boolean isClearance,
        BigDecimal diskonPersen
) {
}
