package com.lezzat.b2b2c.frozenfood.dto.response;

import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryRouteResponse.GarisRute;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record TripResponse(
        UUID idTrip,
        Integer nomorKurir,
        String status,
        OffsetDateTime berangkatPerkiraan,
        OffsetDateTime pulangPerkiraan,
        OffsetDateTime berangkatAktual,
        OffsetDateTime selesaiAktual,
        BigDecimal totalJarakKm,
        Integer totalMenit,
        BigDecimal bebanKg,
        BigDecimal bebanLiter,
        String sumberRute,
        BigDecimal kmBaselineIndividual,
        BigDecimal kmBaselineUrutanMasuk,
        GarisRute garisRute,
        OffsetDateTime dibuatPada,
        String disetujuiOleh,
        OffsetDateTime disetujuiPada,
        List<TripStopResponse> stops,
        List<String> peringatan,
        List<AlasanTidakDigabungResponse> alasanTidakDigabung
) {
    public TripResponse(
            UUID idTrip,
            Integer nomorKurir,
            String status,
            OffsetDateTime berangkatPerkiraan,
            OffsetDateTime pulangPerkiraan,
            OffsetDateTime berangkatAktual,
            OffsetDateTime selesaiAktual,
            BigDecimal totalJarakKm,
            Integer totalMenit,
            BigDecimal bebanKg,
            BigDecimal bebanLiter,
            String sumberRute,
            BigDecimal kmBaselineIndividual,
            BigDecimal kmBaselineUrutanMasuk,
            GarisRute garisRute,
            OffsetDateTime dibuatPada,
            String disetujuiOleh,
            OffsetDateTime disetujuiPada,
            List<TripStopResponse> stops,
            List<String> peringatan
    ) {
        this(idTrip, nomorKurir, status, berangkatPerkiraan, pulangPerkiraan, berangkatAktual,
                selesaiAktual, totalJarakKm, totalMenit, bebanKg, bebanLiter, sumberRute,
                kmBaselineIndividual, kmBaselineUrutanMasuk, garisRute, dibuatPada, disetujuiOleh,
                disetujuiPada, stops, peringatan, List.of());
    }
}
