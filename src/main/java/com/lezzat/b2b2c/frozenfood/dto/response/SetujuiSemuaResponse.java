package com.lezzat.b2b2c.frozenfood.dto.response;

import java.util.List;

public record SetujuiSemuaResponse(
        int jumlahDisetujui,
        List<TripResponse> trips,
        List<String> peringatan
) {
}
