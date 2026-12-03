package com.lezzat.b2b2c.frozenfood.service;

import com.lezzat.b2b2c.frozenfood.dto.request.PaymentCallbackRequest;
import com.lezzat.b2b2c.frozenfood.dto.request.PaymentRequest;
import com.lezzat.b2b2c.frozenfood.dto.response.PaymentResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.SnapTokenResponse;
import com.lezzat.b2b2c.frozenfood.entity.Customer;
import com.lezzat.b2b2c.frozenfood.entity.Delivery;
import com.lezzat.b2b2c.frozenfood.entity.Order;
import com.lezzat.b2b2c.frozenfood.entity.OrderItem;
import com.lezzat.b2b2c.frozenfood.entity.Payment;
import com.lezzat.b2b2c.frozenfood.exception.DuplicatePaymentException;
import com.lezzat.b2b2c.frozenfood.repository.DeliveryRepository;
import com.lezzat.b2b2c.frozenfood.repository.OrderRepository;
import com.lezzat.b2b2c.frozenfood.repository.PaymentRepository;
import com.lezzat.b2b2c.frozenfood.security.AccessControlHelper;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryStatusMachine;
import com.lezzat.b2b2c.frozenfood.service.core.FefoInventoryService;
import com.lezzat.b2b2c.frozenfood.service.core.MidtransClient;
import com.lezzat.b2b2c.frozenfood.service.core.OrderStatusMachine;
import com.lezzat.b2b2c.frozenfood.service.core.PaymentStatusMachine;
import jakarta.persistence.EntityNotFoundException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Slf4j
@Service
public class PaymentService {

    private static final ZoneId JAKARTA_ZONE = ZoneId.of("Asia/Jakarta");

    private final PaymentRepository paymentRepository;
    private final OrderRepository orderRepository;
    private final DeliveryRepository deliveryRepository;
    private final FefoInventoryService fefoInventoryService;
    private final AccessControlHelper accessControlHelper;
    private final MidtransClient midtransClient;
    private final Clock clock;

    @Value("${lezzat.payment.expiry-hours:24}")
    private long paymentExpiryHours = 24L;

    @Value("${app.payment.demo-simulator-enabled:false}")
    private boolean demoSimulatorEnabled = false;

    @Autowired
    public PaymentService(
            PaymentRepository paymentRepository,
            OrderRepository orderRepository,
            DeliveryRepository deliveryRepository,
            FefoInventoryService fefoInventoryService,
            AccessControlHelper accessControlHelper,
            MidtransClient midtransClient,
            Clock clock) {
        this.paymentRepository = paymentRepository;
        this.orderRepository = orderRepository;
        this.deliveryRepository = deliveryRepository;
        this.fefoInventoryService = fefoInventoryService;
        this.accessControlHelper = accessControlHelper;
        this.midtransClient = midtransClient;
        this.clock = clock != null ? clock : Clock.system(JAKARTA_ZONE);
    }

    /**
     * Inisiasi pembayaran secara aman & atomik (C-10):
     * - Order wajib berstatus MENUNGGU_PEMBAYARAN.
     * - Delivery wajib sudah dibuat dan statusnya BUKAN MENUNGGU_KONFIRMASI_ADMIN / DIBATALKAN.
     * - Nominal payment dikunci secara atomik = subtotalBarang + delivery.ongkir dan disinkronkan ke Order.
     */
    @Transactional
    public PaymentResponse initiatePayment(PaymentRequest request, Authentication authentication) {
        Order order = orderRepository.findByIdForUpdate(request.idOrder())
                .orElseThrow(() -> new EntityNotFoundException(
                        "Order dengan id " + request.idOrder() + " tidak ditemukan"));
        accessControlHelper.assertOrderOwnerOrAdmin(order, authentication);

        if (!OrderStatusMachine.MENUNGGU_PEMBAYARAN.equalsIgnoreCase(order.getStatus())) {
            throw new IllegalStateException(
                    "Pembayaran hanya dapat dibuat untuk pesanan berstatus MENUNGGU_PEMBAYARAN (saat ini: '"
                            + order.getStatus() + "').");
        }

        // Tabel payments UNIQUE(id_order): 1 order hanya boleh 1 payment.
        if (!paymentRepository.findByOrder_IdOrder(request.idOrder()).isEmpty()) {
            throw new DuplicatePaymentException(
                    "Order " + request.idOrder() + " sudah memiliki pembayaran");
        }

        Delivery delivery = deliveryRepository.findByOrder_IdOrder(order.getIdOrder())
                .orElseThrow(() -> new IllegalStateException(
                        "Data pengiriman untuk pesanan ini belum dibuat. Lengkapi pengiriman terlebih dahulu sebelum memulai pembayaran."));

        String deliveryStatus = delivery.getStatusDelivery();
        if (DeliveryStatusMachine.MENUNGGU_KONFIRMASI_ADMIN.equalsIgnoreCase(deliveryStatus)) {
            throw new IllegalStateException(
                    "Ongkos kirim pengiriman pihak ketiga masih menunggu konfirmasi admin. Pembayaran baru dapat dimulai setelah ongkir ditetapkan.");
        }
        if (DeliveryStatusMachine.DIBATALKAN.equalsIgnoreCase(deliveryStatus)) {
            throw new IllegalStateException(
                    "Pengiriman untuk pesanan ini sudah dibatalkan sehingga pembayaran tidak dapat diproses.");
        }

        BigDecimal subtotalBarang = computeSubtotalBarang(order);
        BigDecimal ongkir = delivery.getOngkir() != null
                ? delivery.getOngkir().setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        if (ongkir.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalStateException("Ongkos kirim pada data pengiriman tidak valid.");
        }

        BigDecimal totalFinal = subtotalBarang.add(ongkir).setScale(2, RoundingMode.HALF_UP);
        if (totalFinal.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalStateException("Total tagihan pembayaran harus lebih besar dari Rp 0.");
        }

        // Sinkronkan ongkir & totalTagihan order sebelum mengunci payment.jumlah
        order.setOngkir(ongkir);
        order.setTotalTagihan(totalFinal);
        orderRepository.save(order);

        LocalDateTime now = LocalDateTime.now(clock);
        Payment payment = Payment.builder()
                .order(order)
                .gatewayRef("PAY-" + UUID.randomUUID())
                .metodePay(request.metodePay().trim().toUpperCase(Locale.ROOT))
                .jumlah(totalFinal)
                .status(PaymentStatusMachine.PENDING)
                .expiredAt(now.plusHours(paymentExpiryHours))
                .createdAt(now)
                .updatedAt(now)
                .build();

        Payment saved = paymentRepository.save(payment);
        return toResponse(saved);
    }

    /**
     * Membuat Midtrans Snap Token dari backend (C-03):
     * - Dilindungi auth + assertOrderOwnerOrAdmin.
     * - Membaca nominal payment.jumlah langsung dari database (tidak pernah percaya body klien).
     * - Menghasilkan & menyimpan midtransOrderId unik di tabel payments.
     */
    @Transactional
    public SnapTokenResponse createSnapToken(UUID idPayment, Authentication authentication) {
        Payment payment = paymentRepository.findByIdForUpdate(idPayment)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Payment dengan id " + idPayment + " tidak ditemukan"));
        accessControlHelper.assertOrderOwnerOrAdmin(payment.getOrder(), authentication);

        if (!PaymentStatusMachine.PENDING.equalsIgnoreCase(payment.getStatus())) {
            throw new IllegalStateException(
                    "Pembayaran dengan status '" + payment.getStatus() + "' tidak dapat membuat sesi Midtrans Snap baru.");
        }

        LocalDateTime now = LocalDateTime.now(clock);
        if (payment.getExpiredAt() != null && payment.getExpiredAt().isBefore(now)) {
            throw new IllegalStateException("Batas waktu pembayaran telah berakhir.");
        }
        if (payment.getJumlah() == null || payment.getJumlah().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalStateException("Nominal pembayaran tidak valid.");
        }

        String midtransOrderId = buildUniqueMidtransOrderId(payment.getIdPayment());
        Customer customer = payment.getOrder() != null ? payment.getOrder().getCustomer() : null;
        String customerName = customer != null ? customer.getNama() : null;
        String customerEmail = customer != null ? customer.getEmail() : null;

        MidtransClient.SnapTransactionResult snapResult = midtransClient.createSnapTransaction(
                midtransOrderId,
                payment.getJumlah(),
                payment.getMetodePay(),
                customerName,
                customerEmail
        );

        payment.setMidtransOrderId(midtransOrderId);
        payment.setUpdatedAt(now);
        paymentRepository.save(payment);

        return new SnapTokenResponse(
                payment.getIdPayment(),
                midtransOrderId,
                payment.getJumlah(),
                snapResult.token(),
                snapResult.redirectUrl()
        );
    }

    /**
     * Menyinkronkan status pembayaran secara aman dengan menanyakan langsung ke Midtrans Status API
     * (GET /v2/{midtransOrderId}/status) memakai MIDTRANS_SERVER_KEY dari backend (C-03).
     * Menggantikan panggilan browser langsung ke /api/payments/callback agar demo di localhost tetap 100% aman.
     */
    @Transactional
    public PaymentResponse syncStatusWithMidtrans(UUID idPayment, Authentication authentication) {
        Payment payment = paymentRepository.findByIdForUpdate(idPayment)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Payment dengan id " + idPayment + " tidak ditemukan"));
        accessControlHelper.assertOrderOwnerOrAdmin(payment.getOrder(), authentication);

        // Status final bersifat idempoten — tidak perlu memanggil Midtrans lagi
        if (!PaymentStatusMachine.PENDING.equalsIgnoreCase(payment.getStatus())) {
            return toResponse(payment);
        }

        String midtransOrderId = payment.getMidtransOrderId();
        if (midtransOrderId == null || midtransOrderId.isBlank()) {
            throw new IllegalStateException(
                    "Sesi pembayaran Midtrans belum dibuat. Silakan buka jendela pembayaran terlebih dahulu.");
        }

        MidtransClient.MidtransTransactionStatus gatewayStatus = midtransClient.getTransactionStatus(midtransOrderId);
        if ("404".equals(gatewayStatus.statusCode())) {
            // Pengguna belum memilih metode / transaksi belum tercatat di Midtrans -> tetap PENDING
            return toResponse(payment);
        }

        if (gatewayStatus.orderId() != null
                && !gatewayStatus.orderId().isBlank()
                && !gatewayStatus.orderId().equals(midtransOrderId)) {
            throw new IllegalStateException("ID transaksi dari Midtrans tidak cocok dengan data pembayaran.");
        }

        String targetStatus = mapMidtransTransactionStatus(
                gatewayStatus.transactionStatus(), gatewayStatus.fraudStatus());

        verifyGatewayGrossAmount(gatewayStatus.grossAmount(), payment.getJumlah());

        if (PaymentStatusMachine.PENDING.equals(targetStatus)) {
            return toResponse(payment);
        }

        applyStatusTransition(payment, targetStatus);
        return toResponse(payment);
    }

    /**
     * Webhook resmi server-to-server dari Midtrans (POST /api/payments/callback):
     * - Wajib verifikasi signature_key SHA-512 constant-time (MessageDigest.isEqual).
     * - Wajib cek kecocokan nominal gross_amount.compareTo(payment.getJumlah()) == 0.
     * - Transisi status idempoten & menolak perubahan mundur dari status final (LUNAS/EXPIRED/GAGAL).
     */
    @Transactional
    public PaymentResponse handleCallback(PaymentCallbackRequest request) {
        if (request == null
                || isBlank(request.orderId())
                || isBlank(request.statusCode())
                || isBlank(request.grossAmount())
                || isBlank(request.signatureKey())
                || isBlank(request.transactionStatus())) {
            throw new IllegalArgumentException(
                    "Payload webhook pembayaran tidak lengkap. Wajib menyertakan order_id, status_code, gross_amount, transaction_status, dan signature_key.");
        }

        boolean validSignature = midtransClient.verifyWebhookSignature(
                request.orderId(),
                request.statusCode(),
                request.grossAmount(),
                request.signatureKey()
        );
        if (!validSignature) {
            log.warn("[PAYMENT-WEBHOOK] Signature tidak valid ditolak untuk order_id={}", request.orderId());
            throw new AccessDeniedException("Signature webhook pembayaran tidak valid.");
        }

        String targetStatus = mapMidtransTransactionStatus(request.transactionStatus(), request.fraudStatus());

        Payment payment = paymentRepository.findByMidtransOrderIdForUpdate(request.orderId())
                .or(() -> paymentRepository.findByGatewayRefForUpdate(request.orderId()))
                .orElseThrow(() -> new EntityNotFoundException(
                        "Payment dengan order_id " + request.orderId() + " tidak ditemukan"));

        verifyGatewayGrossAmount(request.grossAmount(), payment.getJumlah());

        applyStatusTransition(payment, targetStatus);
        return toResponse(payment);
    }

    /**
     * Endpoint terpisah khusus simulasi demo lokal — NONAKTIF secara default
     * (`app.payment.demo-simulator-enabled: false`). Tidak pernah membypass webhook publik.
     */
    @Transactional
    public PaymentResponse demoSimulateLunas(UUID idPayment, Authentication authentication) {
        if (!demoSimulatorEnabled) {
            throw new AccessDeniedException("Mode simulator pembayaran lokal tidak aktif.");
        }
        Payment payment = paymentRepository.findByIdForUpdate(idPayment)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Payment dengan id " + idPayment + " tidak ditemukan"));
        accessControlHelper.assertOrderOwnerOrAdmin(payment.getOrder(), authentication);

        applyStatusTransition(payment, PaymentStatusMachine.LUNAS);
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

    private void applyStatusTransition(Payment payment, String targetStatus) {
        boolean changed = PaymentStatusMachine.validasiTransisi(payment.getStatus(), targetStatus);
        if (!changed) {
            return;
        }

        LocalDateTime now = LocalDateTime.now(clock);
        Order order = lockOrder(payment.getOrder());

        if (PaymentStatusMachine.LUNAS.equals(targetStatus)) {
            if (order != null && OrderStatusMachine.DIBATALKAN.equalsIgnoreCase(order.getStatus())) {
                throw new IllegalStateException(
                        "Pesanan sudah dibatalkan sehingga pembayaran tidak dapat diubah menjadi LUNAS.");
            }
            payment.setStatus(PaymentStatusMachine.LUNAS);
            payment.setPaidAt(now);
            payment.setUpdatedAt(now);
            if (order != null && OrderStatusMachine.MENUNGGU_PEMBAYARAN.equalsIgnoreCase(order.getStatus())) {
                order.setStatus(OrderStatusMachine.DIBAYAR);
                orderRepository.save(order);
            }
        } else if (PaymentStatusMachine.isFailureOrExpired(targetStatus)) {
            payment.setStatus(targetStatus);
            payment.setUpdatedAt(now);
            cancelOrderAndRestoreStockOnce(order);
        }

        paymentRepository.save(payment);
    }

    private void verifyGatewayGrossAmount(String rawGrossAmount, BigDecimal expectedAmount) {
        if (isBlank(rawGrossAmount) || expectedAmount == null) {
            throw new IllegalArgumentException("Nominal pembayaran dari gateway tidak valid atau kosong.");
        }
        BigDecimal gatewayAmount;
        try {
            gatewayAmount = new BigDecimal(rawGrossAmount.trim());
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Format nominal pembayaran (gross_amount) tidak valid.");
        }
        if (gatewayAmount.compareTo(BigDecimal.ZERO) <= 0 || gatewayAmount.compareTo(expectedAmount) != 0) {
            throw new IllegalArgumentException(
                    "Nominal pembayaran dari gateway tidak sesuai dengan tagihan pesanan.");
        }
    }

    private String mapMidtransTransactionStatus(String transactionStatusRaw, String fraudStatusRaw) {
        if (isBlank(transactionStatusRaw)) {
            throw new IllegalArgumentException("transaction_status pembayaran wajib diisi.");
        }
        String tx = transactionStatusRaw.trim().toLowerCase(Locale.ROOT);
        String fraud = fraudStatusRaw != null ? fraudStatusRaw.trim().toLowerCase(Locale.ROOT) : "";

        return switch (tx) {
            case "settlement" -> PaymentStatusMachine.LUNAS;
            case "capture" -> {
                if (fraud.isEmpty() || "accept".equals(fraud)) {
                    yield PaymentStatusMachine.LUNAS;
                }
                if ("challenge".equals(fraud)) {
                    yield PaymentStatusMachine.PENDING;
                }
                yield PaymentStatusMachine.GAGAL;
            }
            case "pending" -> PaymentStatusMachine.PENDING;
            case "expire" -> PaymentStatusMachine.EXPIRED;
            case "cancel", "deny", "failure" -> PaymentStatusMachine.GAGAL;
            default -> throw new IllegalArgumentException(
                    "Status transaksi pembayaran '" + transactionStatusRaw + "' tidak dikenal.");
        };
    }

    private BigDecimal computeSubtotalBarang(Order order) {
        if (order.getItems() != null && !order.getItems().isEmpty()) {
            BigDecimal sum = BigDecimal.ZERO;
            for (OrderItem item : order.getItems()) {
                if (item != null && item.getSubtotalItem() != null) {
                    sum = sum.add(item.getSubtotalItem());
                }
            }
            return sum.setScale(2, RoundingMode.HALF_UP);
        }

        BigDecimal total = order.getTotalTagihan() != null ? order.getTotalTagihan() : BigDecimal.ZERO;
        BigDecimal existingOngkir = order.getOngkir() != null ? order.getOngkir() : BigDecimal.ZERO;
        BigDecimal derived = total.subtract(existingOngkir);
        return derived.compareTo(BigDecimal.ZERO) > 0
                ? derived.setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    private String buildUniqueMidtransOrderId(UUID idPayment) {
        String compactId = idPayment.toString().replace("-", "").substring(0, 12).toUpperCase(Locale.ROOT);
        return "LZZ-" + compactId + "-" + clock.millis();
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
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
                payment.getUpdatedAt(),
                payment.getMidtransOrderId()
        );
    }
}
