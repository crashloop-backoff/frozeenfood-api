package com.lezzat.b2b2c.frozenfood.dto.request;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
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
        @NotNull
        @DecimalMin(value = "-90.0", message = "Latitude tujuan harus berada pada rentang -90 hingga 90 derajat")
        @DecimalMax(value = "90.0", message = "Latitude tujuan harus berada pada rentang -90 hingga 90 derajat")
        Double latitudeTujuan,
        @NotNull
        @DecimalMin(value = "-180.0", message = "Longitude tujuan harus berada pada rentang -180 hingga 180 derajat")
        @DecimalMax(value = "180.0", message = "Longitude tujuan harus berada pada rentang -180 hingga 180 derajat")
        Double longitudeTujuan,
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
