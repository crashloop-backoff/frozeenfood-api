package com.lezzat.b2b2c.frozenfood.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * metodeDeliv sekarang OPSIONAL: sistem yang memutuskan
 * (SAMEDAY / TERJADWAL untuk motor toko, PIHAK_KETIGA untuk di luar jangkauan).
 * Nilai yang dikirim klien diabaikan.
 * slotMulai & slotSelesai bersifat OPSIONAL (bila kosong, pengiriman diproses secepatnya).
 */
public record DeliveryRequest(
        @NotNull UUID idOrder,
        @NotBlank String alamatTujuan,
        @NotNull Double latitudeTujuan,
        @NotNull Double longitudeTujuan,
        String metodeDeliv,
        OffsetDateTime slotMulai,
        OffsetDateTime slotSelesai
) {
    public DeliveryRequest(
            UUID idOrder,
            String alamatTujuan,
            Double latitudeTujuan,
            Double longitudeTujuan,
            String metodeDeliv
    ) {
        this(idOrder, alamatTujuan, latitudeTujuan, longitudeTujuan, metodeDeliv, null, null);
    }
}
