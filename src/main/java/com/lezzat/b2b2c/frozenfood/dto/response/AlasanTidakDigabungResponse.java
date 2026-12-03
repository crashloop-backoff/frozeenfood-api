package com.lezzat.b2b2c.frozenfood.dto.response;

import java.util.UUID;

/**
 * Penjelasan terstruktur mengapa dua trip berdekatan (berstatus RENCANA) tidak digabung.
 */
public record AlasanTidakDigabungResponse(
        UUID idTripA,
        UUID idTripB,
        String kode,
        String pesan
) {
}
