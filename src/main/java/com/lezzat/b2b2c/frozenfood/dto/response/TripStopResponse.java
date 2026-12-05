package com.lezzat.b2b2c.frozenfood.dto.response;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

public record TripStopResponse(
        UUID idDelivery,
        UUID idOrder,
        Integer urutanStop,
        String statusDelivery,
        String alamatTujuan,
        Double latitudeTujuan,
        Double longitudeTujuan,
        BigDecimal jarakRuasKm,
        Integer menitEstimasiRuas,
        OffsetDateTime estimasiTiba,
        OffsetDateTime aktualTiba,
        OffsetDateTime slotMulai,
        OffsetDateTime slotSelesai,
        Integer prioritas
) {
}
