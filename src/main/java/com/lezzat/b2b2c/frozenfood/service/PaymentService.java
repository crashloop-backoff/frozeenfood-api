package com.lezzat.b2b2c.frozenfood.service;

import com.lezzat.b2b2c.frozenfood.dto.request.PaymentCallbackRequest;
import com.lezzat.b2b2c.frozenfood.dto.request.PaymentRequest;
import com.lezzat.b2b2c.frozenfood.dto.response.PaymentResponse;
import com.lezzat.b2b2c.frozenfood.entity.Order;
import com.lezzat.b2b2c.frozenfood.entity.Payment;
import com.lezzat.b2b2c.frozenfood.exception.DuplicatePaymentException;
import com.lezzat.b2b2c.frozenfood.repository.OrderRepository;
import com.lezzat.b2b2c.frozenfood.repository.PaymentRepository;
import com.lezzat.b2b2c.frozenfood.security.AccessControlHelper;
import com.lezzat.b2b2c.frozenfood.service.core.FefoInventoryService;
import com.lezzat.b2b2c.frozenfood.service.core.OrderStatusMachine;
import com.lezzat.b2b2c.frozenfood.service.core.PaymentStatusMachine;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

@Service
public class PaymentService {

    private static final ZoneId JAKARTA_ZONE = ZoneId.of("Asia/Jakarta");

    private final PaymentRepository paymentRepository;
    private final OrderRepository orderRepository;
    private final FefoInventoryService fefoInventoryService;
    private final AccessControlHelper accessControlHelper;
    private final Clock clock;

    @Value("${lezzat.payment.expiry-hours:24}")
    private long paymentExpiryHours = 24L;

    @Autowired
    public PaymentService(
            PaymentRepository paymentRepository,
            OrderRepository orderRepository,
            FefoInventoryService fefoInventoryService,
            AccessControlHelper accessControlHelper,
            Clock clock) {
        this.paymentRepository = paymentRepository;
        this.orderRepository = orderRepository;
        this.fefoInventoryService = fefoInventoryService;
        this.accessControlHelper = accessControlHelper;
        this.clock = clock != null ? clock : Clock.system(JAKARTA_ZONE);
    }

    @Transactional
    public PaymentResponse initiatePayment(PaymentRequest request, Authentication authentication) {
        Order order = orderRepository.findById(request.idOrder())
                .orElseThrow(() -> new EntityNotFoundException(
                        "Order dengan id " + request.idOrder() + " tidak ditemukan"));
        accessControlHelper.assertOrderOwnerOrAdmin(order, authentication);

        if (OrderStatusMachine.isFinal(order.getStatus())) {
            throw new IllegalStateException(
                    "Order dengan status final '" + order.getStatus() + "' tidak dapat dibuatkan pembayaran baru.");
        }

        // Tabel payments UNIQUE(id_order): 1 order hanya boleh 1 payment.
        if (!paymentRepository.findByOrder_IdOrder(request.idOrder()).isEmpty()) {
            throw new DuplicatePaymentException(
                    "Order " + request.idOrder() + " sudah memiliki pembayaran");
        }

        LocalDateTime now = LocalDateTime.now(clock);
        Payment payment = Payment.builder()
                .order(order)
                .gatewayRef("MOCK-" + UUID.randomUUID())
                .metodePay(request.metodePay())
                .jumlah(order.getTotalTagihan())
                .status(PaymentStatusMachine.PENDING)
                .expiredAt(now.plusHours(paymentExpiryHours))
                .createdAt(now)
                .updatedAt(now)
                .build();

        Payment saved = paymentRepository.save(payment);
        return toResponse(saved);
    }

    /**
     * Memperbarui status pembayaran secara aman melalui PaymentStatusMachine.
     * Transisi menuju GAGAL/EXPIRED akan membatalkan order terkait & mengembalikan stok secara idempoten (1x).
     */
    @Transactional
    public PaymentResponse handleCallback(PaymentCallbackRequest request) {
        String targetStatus = PaymentStatusMachine.normalisasi(request.status());

        Payment payment = paymentRepository.findByGatewayRefForUpdate(request.gatewayRef())
                .orElseThrow(() -> new EntityNotFoundException(
                        "Payment dengan gatewayRef " + request.gatewayRef() + " tidak ditemukan"));

        boolean changed = PaymentStatusMachine.validasiTransisi(payment.getStatus(), targetStatus);
        if (!changed) {
            return toResponse(payment);
        }

        LocalDateTime now = LocalDateTime.now(clock);
        Order order = lockOrder(payment.getOrder());

        if (PaymentStatusMachine.LUNAS.equals(targetStatus)) {
            if (OrderStatusMachine.DIBATALKAN.equalsIgnoreCase(order.getStatus())) {
                throw new IllegalStateException(
                        "Pesanan sudah dibatalkan sehingga pembayaran tidak dapat diubah menjadi LUNAS.");
            }
            payment.setStatus(PaymentStatusMachine.LUNAS);
            payment.setPaidAt(now);
            payment.setUpdatedAt(now);
            if (OrderStatusMachine.MENUNGGU_PEMBAYARAN.equalsIgnoreCase(order.getStatus())) {
                order.setStatus(OrderStatusMachine.DIBAYAR);
                orderRepository.save(order);
            }
        } else if (PaymentStatusMachine.isFailureOrExpired(targetStatus)) {
            payment.setStatus(targetStatus);
            payment.setUpdatedAt(now);
            cancelOrderAndRestoreStockOnce(order);
        }

        paymentRepository.save(payment);
        return toResponse(payment);
    }

    /**
     * Dipanggil oleh PaymentExpiryScheduler setiap 5 menit untuk menandai pembayaran PENDING
     * yang melewati expiredAt menjadi EXPIRED, membatalkan order terkait, dan mengembalikan stok secara atomik.
     */
    @Transactional
    public int expireOverduePayments() {
        LocalDateTime now = LocalDateTime.now(clock);
        List<Payment> overdueCandidates = paymentRepository.findExpiredPendingPayments(now);
        int expiredCount = 0;

        for (Payment candidate : overdueCandidates) {
            Payment lockedPayment = paymentRepository.findByIdForUpdate(candidate.getIdPayment()).orElse(null);
            if (lockedPayment == null) {
                continue;
            }
            if (!PaymentStatusMachine.PENDING.equalsIgnoreCase(lockedPayment.getStatus())) {
                continue;
            }
            if (lockedPayment.getExpiredAt() == null || !lockedPayment.getExpiredAt().isBefore(now)) {
                continue;
            }

            lockedPayment.setStatus(PaymentStatusMachine.EXPIRED);
            lockedPayment.setUpdatedAt(now);

            Order lockedOrder = lockOrder(lockedPayment.getOrder());
            if (lockedOrder != null) {
                cancelOrderAndRestoreStockOnce(lockedOrder);
            }

            paymentRepository.save(lockedPayment);
            expiredCount++;
        }

        return expiredCount;
    }

    @Transactional(readOnly = true)
    public PaymentResponse getById(UUID idPayment, Authentication authentication) {
        Payment payment = findOrThrow(idPayment);
        accessControlHelper.assertOrderOwnerOrAdmin(payment.getOrder(), authentication);
        return toResponse(payment);
    }

    @Transactional(readOnly = true)
    public List<PaymentResponse> getByOrderId(UUID idOrder, Authentication authentication) {
        Order order = orderRepository.findById(idOrder)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Order dengan id " + idOrder + " tidak ditemukan"));
        accessControlHelper.assertOrderOwnerOrAdmin(order, authentication);
        return paymentRepository.findByOrder_IdOrder(idOrder)
                .stream()
                .map(this::toResponse)
                .toList();
    }

    private Order lockOrder(Order order) {
        if (order == null || order.getIdOrder() == null) {
            return order;
        }
        return orderRepository.findByIdForUpdate(order.getIdOrder()).orElse(order);
    }

    private void cancelOrderAndRestoreStockOnce(Order order) {
        if (order == null || OrderStatusMachine.isFinal(order.getStatus())) {
            return;
        }
        order.setStatus(OrderStatusMachine.DIBATALKAN);
        orderRepository.save(order);
        fefoInventoryService.restoreStockForOrder(order);
    }

    private Payment findOrThrow(UUID idPayment) {
        return paymentRepository.findById(idPayment)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Payment dengan id " + idPayment + " tidak ditemukan"));
    }

    private PaymentResponse toResponse(Payment payment) {
        return new PaymentResponse(
                payment.getIdPayment(),
                payment.getOrder().getIdOrder(),
                payment.getGatewayRef(),
                payment.getMetodePay(),
                payment.getJumlah(),
                payment.getStatus(),
                payment.getPaidAt(),
                payment.getExpiredAt(),
                payment.getCreatedAt(),
                payment.getUpdatedAt()
        );
    }
}
