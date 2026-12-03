package com.lezzat.b2b2c.frozenfood.dto.request;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

/**
 * Payload resmi HTTP Notification Webhook server-to-server dari Midtrans.
 * Signature diverifikasi menggunakan SHA-512(order_id + status_code + gross_amount + server_key).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PaymentCallbackRequest(

        @JsonProperty("order_id")
        @NotBlank(message = "order_id wajib diisi")
        String orderId,

        @JsonProperty("status_code")
        @NotBlank(message = "status_code wajib diisi")
        String statusCode,

        @JsonProperty("gross_amount")
        @NotBlank(message = "gross_amount wajib diisi")
        String grossAmount,

        @JsonProperty("signature_key")
        @NotBlank(message = "signature_key wajib diisi")
        String signatureKey,

        @JsonProperty("transaction_status")
        @NotBlank(message = "transaction_status wajib diisi")
        String transactionStatus,

        @JsonProperty("fraud_status")
        String fraudStatus,

        @JsonProperty("payment_type")
        String paymentType
) {
}
