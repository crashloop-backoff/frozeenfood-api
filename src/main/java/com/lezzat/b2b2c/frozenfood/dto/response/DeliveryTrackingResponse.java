package com.lezzat.b2b2c.frozenfood.dto.response;

import java.time.OffsetDateTime;

/**
 * Informasi pelacakan pengiriman untuk pelanggan/admin.
 * Sengaja tidak memuat koordinat kurir, alamat, maupun identitas pesanan pelanggan lain.
 */
public record DeliveryTrackingResponse(
        String statusDelivery,
        String jenisKurir,
        OffsetDateTime slotMulai,
        OffsetDateTime slotSelesai,
        OffsetDateTime estimasiTiba,
        Integer urutanStop,
        Integer jumlahStopSebelumnya,
        OffsetDateTime aktualTiba,
        String sumberRute
) {
}
