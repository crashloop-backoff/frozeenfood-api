package com.lezzat.b2b2c.frozenfood.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.UUID;

/**
 * Payload checkout retail B2C.
 * Field {@code idUser} dipertahankan opsional demi kompatibilitas payload lama,
 * namun identitas pelanggan selalu diambil dari JWT {@code Authentication}.
 */
public record OrderB2CRequest(

        UUID idUser,

        @NotEmpty(message = "Minimal 1 item di keranjang")
        List<@NotNull(message = "Item pesanan tidak boleh null") @Valid OrderItemRequest> items,

        String catatan
) {
}
