package com.lezzat.b2b2c.frozenfood.service.core;

import com.lezzat.b2b2c.frozenfood.service.PaymentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentExpiryScheduler {

    private final PaymentService paymentService;

    /**
     * Berjalan setiap 5 menit (WIB) untuk menandai pembayaran PENDING yang melewati expiredAt
     * menjadi EXPIRED, membatalkan order-nya, dan mengembalikan stok batch terkait.
     */
    @Scheduled(cron = "0 */5 * * * *", zone = "Asia/Jakarta")
    public void processExpiredPayments() {
        int expiredCount = paymentService.expireOverduePayments();
        if (expiredCount > 0) {
            log.info("[PAYMENT-EXPIRY] {} pembayaran kedaluwarsa ditandai EXPIRED dan stok dikembalikan.", expiredCount);
        }
    }
}
