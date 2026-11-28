package com.lezzat.b2b2c.frozenfood.dto.response;

import java.time.OffsetDateTime;

public record DeliverySlotResponse(
        OffsetDateTime slotMulai,
        OffsetDateTime slotSelesai,
        String label,
        int kapasitas,
        int terpakai,
        int sisaKuota,
        boolean tersedia,
        String alasanTidakTersedia
) {
}
