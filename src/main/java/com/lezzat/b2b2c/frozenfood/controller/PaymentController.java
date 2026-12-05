package com.lezzat.b2b2c.frozenfood.controller;

import com.lezzat.b2b2c.frozenfood.dto.request.PaymentCallbackRequest;
import com.lezzat.b2b2c.frozenfood.dto.request.PaymentRequest;
import com.lezzat.b2b2c.frozenfood.dto.response.PaymentResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.SnapTokenResponse;
import com.lezzat.b2b2c.frozenfood.service.PaymentService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/payments")
@RequiredArgsConstructor
public class PaymentController {

    private final PaymentService paymentService;

    @PostMapping
    public ResponseEntity<PaymentResponse> initiate(
            @Valid @RequestBody PaymentRequest request,
            Authentication authentication) {
        PaymentResponse response = paymentService.initiatePayment(request, authentication);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    /**
     * Membuat Midtrans Snap token langsung dari backend menggunakan nominal database (C-03).
     */
    @PostMapping("/{id}/snap-token")
    public ResponseEntity<SnapTokenResponse> createSnapToken(
            @PathVariable UUID id,
            Authentication authentication) {
        return ResponseEntity.ok(paymentService.createSnapToken(id, authentication));
    }

    /**
     * Memverifikasi status transaksi langsung ke Midtrans Status API dari backend (aman di localhost tanpa ngrok).
     */
    @PostMapping("/{id}/sync-status")
    public ResponseEntity<PaymentResponse> syncStatus(
            @PathVariable UUID id,
            Authentication authentication) {
        return ResponseEntity.ok(paymentService.syncStatusWithMidtrans(id, authentication));
    }

    /**
     * Endpoint terpisah khusus simulasi demo lokal — nonaktif secara default (app.payment.demo-simulator-enabled=false).
     */
    @PostMapping("/{id}/demo-simulate-lunas")
    public ResponseEntity<PaymentResponse> demoSimulateLunas(
            @PathVariable UUID id,
            Authentication authentication) {
        return ResponseEntity.ok(paymentService.demoSimulateLunas(id, authentication));
    }

    // Webhook publik khusus server-to-server Midtrans (wajib signature_key SHA-512 & kecocokan gross_amount).
    @PostMapping("/callback")
    public ResponseEntity<PaymentResponse> callback(@Valid @RequestBody PaymentCallbackRequest request) {
        return ResponseEntity.ok(paymentService.handleCallback(request));
    }

    @GetMapping("/{id}")
    public ResponseEntity<PaymentResponse> getById(
            @PathVariable UUID id,
            Authentication authentication) {
        return ResponseEntity.ok(paymentService.getById(id, authentication));
    }

    @GetMapping("/order/{idOrder}")
    public ResponseEntity<List<PaymentResponse>> getByOrder(
            @PathVariable UUID idOrder,
            Authentication authentication) {
        return ResponseEntity.ok(paymentService.getByOrderId(idOrder, authentication));
    }
}
