package com.lezzat.b2b2c.frozenfood.dto.response;

import java.util.UUID;

public record TidakTerjadwalResponse(
        UUID idDelivery,
        UUID idOrder,
        String alasan,
        String keterangan
) {
}
