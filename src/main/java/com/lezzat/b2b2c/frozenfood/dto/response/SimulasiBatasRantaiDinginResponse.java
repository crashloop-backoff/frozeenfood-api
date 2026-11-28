package com.lezzat.b2b2c.frozenfood.dto.response;

import java.math.BigDecimal;

/**
 * Hasil simulasi sensitivitas satu nilai batas rantai dingin (read-only, tidak disimpan ke DB).
 */
public record SimulasiBatasRantaiDinginResponse(
        int batasMenit,
        int jumlahTrip,
        BigDecimal totalKm,
        int paparanMaksMenit,
        int jumlahTidakTerjadwal
) {
}
