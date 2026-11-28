package com.lezzat.b2b2c.frozenfood.dto.response;

import java.math.BigDecimal;

public record ProdukTanpaDimensiResponse(
        String idProduk,
        String namaProduk,
        BigDecimal berat,
        BigDecimal volume
) {
}
