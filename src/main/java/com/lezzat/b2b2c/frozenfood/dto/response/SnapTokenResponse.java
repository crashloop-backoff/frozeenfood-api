package com.lezzat.b2b2c.frozenfood.dto.response;

import java.math.BigDecimal;
import java.util.UUID;

public record SnapTokenResponse(
        UUID idPayment,
        String midtransOrderId,
        BigDecimal jumlah,
        String token,
        String redirectUrl
) {
}
