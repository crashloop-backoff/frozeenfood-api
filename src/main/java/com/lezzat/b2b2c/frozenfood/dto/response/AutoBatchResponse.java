package com.lezzat.b2b2c.frozenfood.dto.response;

import java.util.List;

public record AutoBatchResponse(
        List<TripResponse> trips,
        List<TidakTerjadwalResponse> tidakTerjadwal,
        List<String> peringatan,
        RingkasanAutoBatchResponse ringkasan,
        List<AlasanTidakDigabungResponse> alasanTidakDigabung
) {
    public AutoBatchResponse(
            List<TripResponse> trips,
            List<TidakTerjadwalResponse> tidakTerjadwal,
            List<String> peringatan,
            RingkasanAutoBatchResponse ringkasan
    ) {
        this(trips, tidakTerjadwal, peringatan, ringkasan, List.of());
    }
}
