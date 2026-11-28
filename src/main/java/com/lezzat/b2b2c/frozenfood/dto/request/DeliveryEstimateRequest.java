package com.lezzat.b2b2c.frozenfood.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.UUID;

/** Pratinjau ongkir/jadwal. Isi idOrder ATAU items. Tidak menyimpan apa pun. */
public record DeliveryEstimateRequest(
        @NotNull
        @DecimalMin(value = "-90.0", message = "Latitude tujuan harus berada pada rentang -90 hingga 90 derajat")
        @DecimalMax(value = "90.0", message = "Latitude tujuan harus berada pada rentang -90 hingga 90 derajat")
        Double latitudeTujuan,
        @NotNull
        @DecimalMin(value = "-180.0", message = "Longitude tujuan harus berada pada rentang -180 hingga 180 derajat")
        @DecimalMax(value = "180.0", message = "Longitude tujuan harus berada pada rentang -180 hingga 180 derajat")
        Double longitudeTujuan,
        UUID idOrder,
        List<@NotNull @Valid Item> items
) {
    public record Item(@NotBlank String idProduk, @Min(1) int quantity) {
    }
}
