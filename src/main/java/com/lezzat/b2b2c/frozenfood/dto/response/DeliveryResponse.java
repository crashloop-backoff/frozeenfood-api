package com.lezzat.b2b2c.frozenfood.dto.response;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

public record DeliveryResponse(
        UUID idDelivery,
        UUID idOrder,
        String alamatTujuan,
        Float jarak,
        String metodeDeliv,
        String statusDelivery,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        String pelaksana,
        BigDecimal ongkir,
        String sumberJarak,
        LocalDateTime estimasiTiba,
        String namaPengantar,
        String alasanKeputusan,
        Double latitudeTujuan,
        Double longitudeTujuan,
        String alasanMode
) {
    public DeliveryResponse(
            UUID idDelivery,
            UUID idOrder,
            String alamatTujuan,
            Float jarak,
            String metodeDeliv,
            String statusDelivery,
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
            String pelaksana,
            BigDecimal ongkir,
            String sumberJarak,
            LocalDateTime estimasiTiba,
            String namaPengantar,
            String alasanKeputusan,
            Double latitudeTujuan,
            Double longitudeTujuan
    ) {
        this(idDelivery, idOrder, alamatTujuan, jarak, metodeDeliv, statusDelivery, createdAt, updatedAt,
                pelaksana, ongkir, sumberJarak, estimasiTiba, namaPengantar, alasanKeputusan,
                latitudeTujuan, longitudeTujuan, null);
    }
}
