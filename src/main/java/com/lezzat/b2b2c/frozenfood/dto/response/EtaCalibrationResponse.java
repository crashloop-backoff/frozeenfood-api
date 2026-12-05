package com.lezzat.b2b2c.frozenfood.dto.response;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

public record EtaCalibrationResponse(
        String bucket,
        BigDecimal faktor,
        int jumlahSampel,
        OffsetDateTime diperbaruiPada
) {
}
