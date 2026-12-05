package com.lezzat.b2b2c.frozenfood.dto.request;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Payload pengiriman pesan Live Chat.
 * Field pengirim lain (senderRole, namaCustomer, emailCustomer, tipeAkun) diabaikan;
 * identitas & peran pengirim selalu diturunkan dari JWT Authentication.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ChatSendRequest(
        String idCustomer,

        @NotBlank(message = "Pesan tidak boleh kosong")
        @Size(max = 4000, message = "Pesan maksimal 4000 karakter")
        String pesan,

        ChatAttachedProductDto attachedProduct
) {
}
