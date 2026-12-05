package com.lezzat.b2b2c.frozenfood.dto.response;

import com.lezzat.b2b2c.frozenfood.dto.request.ChatAttachedProductDto;

import java.time.Instant;
import java.util.UUID;

public record ChatMessageResponse(
        UUID idMessage,
        UUID idCustomer,
        String namaCustomer,
        String emailCustomer,
        String tipeAkun,
        String senderRole,
        String pesan,
        ChatAttachedProductDto attachedProduct,
        boolean isRead,
        Instant createdAt
) {
}
