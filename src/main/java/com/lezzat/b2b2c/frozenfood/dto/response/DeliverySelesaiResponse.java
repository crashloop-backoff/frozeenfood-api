package com.lezzat.b2b2c.frozenfood.dto.response;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record DeliverySelesaiResponse(
        UUID idDelivery,
        String statusDelivery,
        OffsetDateTime aktualTiba,
        UUID idTrip,
        String statusTrip,
        OffsetDateTime selesaiAktualTrip,
        List<TripStopResponse> stops,
        List<String> peringatan
) {
}
