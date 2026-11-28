package com.lezzat.b2b2c.frozenfood.dto.response;

import java.math.BigDecimal;

public record RingkasanAutoBatchResponse(
        int jumlahTrip,
        int jumlahPengiriman,
        BigDecimal kmOptimasi,
        BigDecimal kmBaselineIndividual,
        BigDecimal kmBaselineUrutanMasuk,
        BigDecimal persenHemat
) {
}
