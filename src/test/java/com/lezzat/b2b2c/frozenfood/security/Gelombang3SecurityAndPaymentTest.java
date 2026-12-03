package com.lezzat.b2b2c.frozenfood.security;

import com.lezzat.b2b2c.frozenfood.controller.ChatController;
import com.lezzat.b2b2c.frozenfood.controller.CustomerController;
import com.lezzat.b2b2c.frozenfood.controller.PaymentController;
import com.lezzat.b2b2c.frozenfood.controller.ProductController;
import com.lezzat.b2b2c.frozenfood.dto.request.DeliveryKonfirmasiRequest;
import com.lezzat.b2b2c.frozenfood.dto.request.PaymentRequest;
import com.lezzat.b2b2c.frozenfood.entity.ChatMessage;
import com.lezzat.b2b2c.frozenfood.entity.Customer;
import com.lezzat.b2b2c.frozenfood.entity.Delivery;
import com.lezzat.b2b2c.frozenfood.entity.Order;
import com.lezzat.b2b2c.frozenfood.entity.OrderItem;
import com.lezzat.b2b2c.frozenfood.entity.Payment;
import com.lezzat.b2b2c.frozenfood.entity.Product;
import com.lezzat.b2b2c.frozenfood.exception.GlobalExceptionHandler;
import com.lezzat.b2b2c.frozenfood.repository.ChatMessageRepository;
import com.lezzat.b2b2c.frozenfood.repository.CustomerRepository;
import com.lezzat.b2b2c.frozenfood.repository.DeliveryRepository;
import com.lezzat.b2b2c.frozenfood.repository.OrderRepository;
import com.lezzat.b2b2c.frozenfood.repository.PaymentRepository;
import com.lezzat.b2b2c.frozenfood.repository.ProductRepository;
import com.lezzat.b2b2c.frozenfood.repository.TieringPriceRepository;
import com.lezzat.b2b2c.frozenfood.service.ChatService;
import com.lezzat.b2b2c.frozenfood.service.CustomerService;
import com.lezzat.b2b2c.frozenfood.service.DeliveryService;
import com.lezzat.b2b2c.frozenfood.service.DeliverySlotService;
import com.lezzat.b2b2c.frozenfood.service.PaymentService;
import com.lezzat.b2b2c.frozenfood.service.ProductService;
import com.lezzat.b2b2c.frozenfood.service.TieringPriceService;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryPlanner;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryProperties;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryStatusMachine;
import com.lezzat.b2b2c.frozenfood.service.core.FefoInventoryService;
import com.lezzat.b2b2c.frozenfood.service.core.MidtransClient;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Verifikasi Gelombang 3:
 * (a) Pengamanan pembayaran Midtrans: webhook signature SHA-512 + nominal + idempoten,
 *     snap-token & sync-status dari backend, demo simulator nonaktif default (C-03)
 * (b) Penutupan celah bypass ongkir Rp 0 pada initiatePayment & konfirmasiAdmin (C-10)
 * (c) Otorisasi & anti-IDOR pada /api/chats/* (C-14)
 * (d) Validasi file upload biner JPEG/PNG/WEBP, tolak SVG/HTML, UUID filename,
 *     sanitasi generateProductId, & header X-Content-Type-Options: nosniff (T-02)
 * (e) GlobalExceptionHandler: 400/409/413 & catch-all 500 tanpa membocorkan pesan internal (T-12)
 */
@WebMvcTest(controllers = {
        PaymentController.class,
        ChatController.class,
        CustomerController.class,
        ProductController.class
})
@AutoConfigureMockMvc(addFilters = false)
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        GlobalExceptionHandler.class,
        AccessControlHelper.class,
        PaymentService.class,
        ChatService.class,
        CustomerService.class,
        ProductService.class
})
class Gelombang3SecurityAndPaymentTest {

    private static final String TEST_MIDTRANS_KEY = "SB-Mid-server-TEST-KEY-GELOMBANG3-2026";
    private static final ZoneId JAKARTA = ZoneId.of("Asia/Jakarta");
    private static final Clock FIXED_CLOCK = Clock.fixed(
            Instant.parse("2026-11-29T04:00:00Z"),
            JAKARTA
    );

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    @Qualifier("springSecurityFilterChain")
    private Filter springSecurityFilterChain;

    private MockMvc mockMvc;

    @MockitoBean private PaymentRepository paymentRepository;
    @MockitoBean private OrderRepository orderRepository;
    @MockitoBean private DeliveryRepository deliveryRepository;
    @MockitoBean private FefoInventoryService fefoInventoryService;
    @MockitoBean private MidtransClient midtransClient;
    @MockitoBean private Clock clock;

    @MockitoBean private ChatMessageRepository chatMessageRepository;
    @MockitoBean private CustomerRepository customerRepository;
    @MockitoBean private PasswordEncoder passwordEncoder;

    @MockitoBean private ProductRepository productRepository;
    @MockitoBean private TieringPriceRepository tieringPriceRepository;
    @MockitoBean private TieringPriceService tieringPriceService;

    @MockitoBean private JwtTokenProvider jwtTokenProvider;
    @MockitoBean private UserDetailsService userDetailsService;

    private final List<Path> uploadedFilesToCleanup = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .addFilters(springSecurityFilterChain)
                .build();

        when(clock.instant()).thenReturn(FIXED_CLOCK.instant());
        when(clock.getZone()).thenReturn(JAKARTA);
        when(clock.millis()).thenReturn(FIXED_CLOCK.millis());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        for (Path p : uploadedFilesToCleanup) {
            try {
                Files.deleteIfExists(p);
            } catch (Exception ignored) {
                // Abaikan jika file sudah terhapus
            }
        }
        uploadedFilesToCleanup.clear();
    }

    private void stubToken(String token, String email, String role) {
        when(jwtTokenProvider.validateToken(token)).thenReturn(true);
        when(jwtTokenProvider.getUsernameFromJWT(token)).thenReturn(email);
        when(userDetailsService.loadUserByUsername(email))
                .thenReturn(User.withUsername(email)
                        .password("hashed")
                        .authorities(new SimpleGrantedAuthority(role))
                        .disabled(false)
                        .build());
    }

    private void stubRealMidtransSignatureVerifier() {
        MidtransClient realVerifier = new MidtransClient(TEST_MIDTRANS_KEY, false, "", "", 5000);
        when(midtransClient.verifyWebhookSignature(any(), any(), any(), any()))
                .thenAnswer(inv -> realVerifier.verifyWebhookSignature(
                        inv.getArgument(0), inv.getArgument(1), inv.getArgument(2), inv.getArgument(3)));
    }

    // ==================== (a) WEBHOOK SIGNATURE, NOMINAL, SNAP TOKEN & SYNC STATUS (C-03) ====================

    @Test
    void webhookTanpaSignatureAtauSignatureSalahAtauNominalSalahDitolakDanValidLunasIdempoten() throws Exception {
        stubRealMidtransSignatureVerifier();

        Customer budi = Customer.builder().idUser(UUID.randomUUID()).nama("Budi").email("budi@gmail.com").tipeAkun("B2C").isActive(true).build();
        UUID idOrder = UUID.randomUUID();
        Order order = Order.builder()
                .idOrder(idOrder)
                .customer(budi)
                .tipeOrder("B2C")
                .status("MENUNGGU_PEMBAYARAN")
                .ongkir(new BigDecimal("10000.00"))
                .totalTagihan(new BigDecimal("50000.00"))
                .items(List.of())
                .build();
        UUID idPayment = UUID.randomUUID();
        Payment payment = Payment.builder()
                .idPayment(idPayment)
                .order(order)
                .gatewayRef("PAY-REF-001")
                .midtransOrderId("LZZ-ORDER-001")
                .metodePay("QRIS")
                .jumlah(new BigDecimal("50000.00"))
                .status("PENDING")
                .expiredAt(LocalDateTime.now(FIXED_CLOCK).plusHours(24))
                .build();

        when(paymentRepository.findByMidtransOrderIdForUpdate("LZZ-ORDER-001")).thenReturn(Optional.of(payment));
        when(orderRepository.findByIdForUpdate(idOrder)).thenReturn(Optional.of(order));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> inv.getArgument(0));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        // 1. Payload lama tanpa signature -> 400 Bad Request
        mockMvc.perform(post("/api/payments/callback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "gatewayRef": "PAY-REF-001",
                                  "status": "LUNAS",
                                  "jumlahDikonfirmasi": 50000
                                }
                                """))
                .andExpect(status().isBadRequest());

        // 2. Signature palsu / salah -> 403 Forbidden
        mockMvc.perform(post("/api/payments/callback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "order_id": "LZZ-ORDER-001",
                                  "status_code": "200",
                                  "gross_amount": "50000.00",
                                  "transaction_status": "settlement",
                                  "fraud_status": "accept",
                                  "signature_key": "0000000000000000000000000000000000000000000000000000000000000000"
                                }
                                """))
                .andExpect(status().isForbidden());

        // 3. Signature valid tetapi gross_amount dimanipulasi (Rp 1.00 vs 50000.00) -> 400 Bad Request
        String sigWrongAmount = MidtransClient.computeSignatureHex("LZZ-ORDER-001", "200", "1.00", TEST_MIDTRANS_KEY);
        mockMvc.perform(post("/api/payments/callback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "order_id": "LZZ-ORDER-001",
                                  "status_code": "200",
                                  "gross_amount": "1.00",
                                  "transaction_status": "settlement",
                                  "fraud_status": "accept",
                                  "signature_key": "%s"
                                }
                                """.formatted(sigWrongAmount)))
                .andExpect(status().isBadRequest());
        assertEquals("PENDING", payment.getStatus());

        // 4. Signature valid + gross_amount cocok + settlement -> 200 OK (LUNAS & order DIBAYAR)
        String sigValid = MidtransClient.computeSignatureHex("LZZ-ORDER-001", "200", "50000.00", TEST_MIDTRANS_KEY);
        mockMvc.perform(post("/api/payments/callback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "order_id": "LZZ-ORDER-001",
                                  "status_code": "200",
                                  "gross_amount": "50000.00",
                                  "transaction_status": "settlement",
                                  "fraud_status": "accept",
                                  "signature_key": "%s"
                                }
                                """.formatted(sigValid)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LUNAS"));
        assertEquals("LUNAS", payment.getStatus());
        assertEquals("DIBAYAR", order.getStatus());

        // 5. Webhook settlement ulang bersifat idempoten -> 200 OK
        mockMvc.perform(post("/api/payments/callback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "order_id": "LZZ-ORDER-001",
                                  "status_code": "200",
                                  "gross_amount": "50000.00",
                                  "transaction_status": "settlement",
                                  "fraud_status": "accept",
                                  "signature_key": "%s"
                                }
                                """.formatted(sigValid)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LUNAS"));

        // 6. Perubahan mundur dari LUNAS -> expire/cancel ditolak 409 Conflict
        String sigExpire = MidtransClient.computeSignatureHex("LZZ-ORDER-001", "202", "50000.00", TEST_MIDTRANS_KEY);
        mockMvc.perform(post("/api/payments/callback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "order_id": "LZZ-ORDER-001",
                                  "status_code": "202",
                                  "gross_amount": "50000.00",
                                  "transaction_status": "expire",
                                  "signature_key": "%s"
                                }
                                """.formatted(sigExpire)))
                .andExpect(status().isConflict());
        assertEquals("LUNAS", payment.getStatus());
    }

    @Test
    void snapTokenDanSyncStatusDilindungiKepemilikanMembacaNominalDbDanDemoSimulatorNonaktifDefault() throws Exception {
        stubToken("token-budi", "budi@gmail.com", "ROLE_B2C");
        stubToken("token-siti", "siti@gmail.com", "ROLE_B2C");

        Customer budi = Customer.builder().idUser(UUID.randomUUID()).nama("Budi").email("budi@gmail.com").tipeAkun("B2C").isActive(true).build();
        UUID idOrder = UUID.randomUUID();
        Order order = Order.builder()
                .idOrder(idOrder)
                .customer(budi)
                .tipeOrder("B2C")
                .status("MENUNGGU_PEMBAYARAN")
                .ongkir(new BigDecimal("12000.00"))
                .totalTagihan(new BigDecimal("72000.00"))
                .items(List.of())
                .build();
        UUID idPayment = UUID.randomUUID();
        Payment payment = Payment.builder()
                .idPayment(idPayment)
                .order(order)
                .gatewayRef("PAY-BUDI-1")
                .metodePay("QRIS")
                .jumlah(new BigDecimal("72000.00"))
                .status("PENDING")
                .expiredAt(LocalDateTime.now(FIXED_CLOCK).plusHours(12))
                .build();

        when(paymentRepository.findByIdForUpdate(idPayment)).thenReturn(Optional.of(payment));
        when(orderRepository.findByIdForUpdate(idOrder)).thenReturn(Optional.of(order));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> inv.getArgument(0));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));
        when(midtransClient.createSnapTransaction(anyString(), eq(new BigDecimal("72000.00")), eq("QRIS"), eq("Budi"), eq("budi@gmail.com")))
                .thenReturn(new MidtransClient.SnapTransactionResult("snap-token-abc", "https://app.sandbox.midtrans.com/snap/v2/vtweb/abc"));

        // 1. Tanpa token -> 401
        mockMvc.perform(post("/api/payments/" + idPayment + "/snap-token")).andExpect(status().isUnauthorized());

        // 2. Pengguna lain (Siti) mencoba buat Snap token milik Budi -> 403
        mockMvc.perform(post("/api/payments/" + idPayment + "/snap-token")
                        .header("Authorization", "Bearer token-siti"))
                .andExpect(status().isForbidden());

        // 3. Pemilik sah (Budi) -> 200 OK, midtransOrderId tersimpan di Payment
        mockMvc.perform(post("/api/payments/" + idPayment + "/snap-token")
                        .header("Authorization", "Bearer token-budi"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").value("snap-token-abc"))
                .andExpect(jsonPath("$.jumlah").value(72000.0))
                .andExpect(jsonPath("$.midtransOrderId").isNotEmpty());
        assertNotNull(payment.getMidtransOrderId());

        // 4. Demo simulator nonaktif secara default (app.payment.demo-simulator-enabled=false) -> 403
        mockMvc.perform(post("/api/payments/" + idPayment + "/demo-simulate-lunas")
                        .header("Authorization", "Bearer token-budi"))
                .andExpect(status().isForbidden());

        // 5. sync-status menolak bila Midtrans mengembalikan gross_amount berbeda -> 400
        when(midtransClient.getTransactionStatus(payment.getMidtransOrderId()))
                .thenReturn(new MidtransClient.MidtransTransactionStatus(
                        "200", payment.getMidtransOrderId(), "settlement", "accept", "1000.00", "OK"));
        mockMvc.perform(post("/api/payments/" + idPayment + "/sync-status")
                        .header("Authorization", "Bearer token-budi"))
                .andExpect(status().isBadRequest());
        assertEquals("PENDING", payment.getStatus());

        // 6. sync-status dengan gross_amount cocok & settlement -> 200 OK, payment LUNAS & order DIBAYAR
        when(midtransClient.getTransactionStatus(payment.getMidtransOrderId()))
                .thenReturn(new MidtransClient.MidtransTransactionStatus(
                        "200", payment.getMidtransOrderId(), "settlement", "accept", "72000.00", "OK"));
        mockMvc.perform(post("/api/payments/" + idPayment + "/sync-status")
                        .header("Authorization", "Bearer token-budi"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LUNAS"));
        assertEquals("LUNAS", payment.getStatus());
        assertEquals("DIBAYAR", order.getStatus());
    }

    // ==================== (b) TUTUP CELAH BYPASS ONGKIR RP 0 (C-10) ====================

    @Test
    void initiatePaymentDitolakBilaDeliveryBelumAdaAtauMenungguKonfirmasiAdminDanKunciTotalSaatValid() throws Exception {
        stubToken("token-budi", "budi@gmail.com", "ROLE_B2C");

        Customer budi = Customer.builder().idUser(UUID.randomUUID()).nama("Budi").email("budi@gmail.com").tipeAkun("B2C").isActive(true).build();
        UUID idOrder = UUID.randomUUID();
        Order order = Order.builder()
                .idOrder(idOrder)
                .customer(budi)
                .tipeOrder("B2C")
                .status("MENUNGGU_PEMBAYARAN")
                .ongkir(BigDecimal.ZERO)
                .totalTagihan(new BigDecimal("80000.00"))
                .build();
        OrderItem item = OrderItem.builder()
                .idOrderItem(UUID.randomUUID())
                .order(order)
                .quantity(2)
                .hargaSatuanSnapshot(new BigDecimal("40000.00"))
                .subtotalItem(new BigDecimal("80000.00"))
                .build();
        order.setItems(List.of(item));

        when(orderRepository.findByIdForUpdate(idOrder)).thenReturn(Optional.of(order));
        when(paymentRepository.findByOrder_IdOrder(idOrder)).thenReturn(List.of());
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            p.setIdPayment(UUID.randomUUID());
            return p;
        });

        String payload = """
                {
                  "idOrder": "%s",
                  "metodePay": "QRIS"
                }
                """.formatted(idOrder);

        // 1. Delivery belum ada -> 409 Conflict
        when(deliveryRepository.findByOrder_IdOrder(idOrder)).thenReturn(Optional.empty());
        mockMvc.perform(post("/api/payments")
                        .header("Authorization", "Bearer token-budi")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isConflict());

        // 2. Delivery masih MENUNGGU_KONFIRMASI_ADMIN -> 409 Conflict
        Delivery deliveryPendingAdmin = Delivery.builder()
                .idDelivery(UUID.randomUUID())
                .order(order)
                .statusDelivery(DeliveryStatusMachine.MENUNGGU_KONFIRMASI_ADMIN)
                .ongkir(BigDecimal.ZERO)
                .build();
        when(deliveryRepository.findByOrder_IdOrder(idOrder)).thenReturn(Optional.of(deliveryPendingAdmin));
        mockMvc.perform(post("/api/payments")
                        .header("Authorization", "Bearer token-budi")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isConflict());

        // 3. Delivery berstatus DIBATALKAN -> 409 Conflict
        deliveryPendingAdmin.setStatusDelivery(DeliveryStatusMachine.DIBATALKAN);
        mockMvc.perform(post("/api/payments")
                        .header("Authorization", "Bearer token-budi")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isConflict());

        // 4. Delivery valid (MENUNGGU_PICKUP, ongkir 15.000) -> 201 Created, payment.jumlah = 80.000 + 15.000 = 95.000
        deliveryPendingAdmin.setStatusDelivery(DeliveryStatusMachine.MENUNGGU_PICKUP);
        deliveryPendingAdmin.setOngkir(new BigDecimal("15000.00"));
        mockMvc.perform(post("/api/payments")
                        .header("Authorization", "Bearer token-budi")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.jumlah").value(95000.0));
        assertEquals(0, new BigDecimal("15000.00").compareTo(order.getOngkir()));
        assertEquals(0, new BigDecimal("95000.00").compareTo(order.getTotalTagihan()));

        // 5. DeliveryService.konfirmasiAdmin ditolak 409 bila Payment untuk order tersebut sudah dibuat
        DeliveryRepository delivRepoUnit = mock(DeliveryRepository.class);
        OrderRepository orderRepoUnit = mock(OrderRepository.class);
        PaymentRepository payRepoUnit = mock(PaymentRepository.class);
        DeliveryService deliveryService = new DeliveryService(
                delivRepoUnit, orderRepoUnit, payRepoUnit, mock(ProductRepository.class),
                mock(DeliveryPlanner.class), new DeliveryProperties(), mock(DeliverySlotService.class),
                new AccessControlHelper());

        UUID idDeliv3p = UUID.randomUUID();
        Delivery deliv3p = Delivery.builder()
                .idDelivery(idDeliv3p)
                .order(order)
                .statusDelivery(DeliveryStatusMachine.MENUNGGU_KONFIRMASI_ADMIN)
                .ongkir(BigDecimal.ZERO)
                .build();
        Payment existingPay = Payment.builder().idPayment(UUID.randomUUID()).order(order).status("PENDING").build();

        when(delivRepoUnit.findById(idDeliv3p)).thenReturn(Optional.of(deliv3p));
        when(orderRepoUnit.findByIdForUpdate(idOrder)).thenReturn(Optional.of(order));
        when(payRepoUnit.findByOrder_IdOrder(idOrder)).thenReturn(List.of(existingPay));

        assertThrows(IllegalStateException.class, () -> deliveryService.konfirmasiAdmin(
                idDeliv3p, new DeliveryKonfirmasiRequest(new BigDecimal("25000"), "Kurir Ekspedisi")));
    }

    // ==================== (c) OTORISASI & ANTI-IDOR PADA /api/chats/* (C-14) ====================

    @Test
    void otorisasiDanAntiIdorEndpointLiveChat() throws Exception {
        stubToken("token-budi", "budi@gmail.com", "ROLE_B2C");
        stubToken("token-admin", "admin@lezzat.id", "ROLE_ADMIN");

        UUID budiId = UUID.randomUUID();
        UUID sitiId = UUID.randomUUID();
        Customer budi = Customer.builder().idUser(budiId).nama("Budi").email("budi@gmail.com").tipeAkun("B2C").isActive(true).build();
        Customer siti = Customer.builder().idUser(sitiId).nama("Siti").email("siti@gmail.com").tipeAkun("B2B").isActive(true).build();

        when(customerRepository.findByEmail("budi@gmail.com")).thenReturn(Optional.of(budi));
        when(customerRepository.findById(sitiId)).thenReturn(Optional.of(siti));
        when(chatMessageRepository.save(any(ChatMessage.class))).thenAnswer(inv -> {
            ChatMessage m = inv.getArgument(0);
            m.setIdMessage(UUID.randomUUID());
            return m;
        });

        // 1. Tanpa login -> 401
        mockMvc.perform(get("/api/chats/me")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/chats/admin/all")).andExpect(status().isUnauthorized());

        // 2. Non-admin mengakses /api/chats/admin/all -> 403
        mockMvc.perform(get("/api/chats/admin/all").header("Authorization", "Bearer token-budi"))
                .andExpect(status().isForbidden());

        // 3. Non-admin spoofing idCustomer milik Siti + senderRole=ADMIN -> dipaksa ke budiId + CUSTOMER
        mockMvc.perform(post("/api/chats/send")
                        .header("Authorization", "Bearer token-budi")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "idCustomer": "%s",
                                  "senderRole": "ADMIN",
                                  "pesan": "Halo tes spoofing"
                                }
                                """.formatted(sitiId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.idCustomer").value(budiId.toString()))
                .andExpect(jsonPath("$.senderRole").value("CUSTOMER"));

        // 4. Non-admin menandai percakapan milik Siti sudah dibaca -> 403 Forbidden (Anti-IDOR)
        mockMvc.perform(patch("/api/chats/read/" + sitiId)
                        .header("Authorization", "Bearer token-budi"))
                .andExpect(status().isForbidden());

        // 5. Admin membalas ke Siti & menandai pesan Siti sebagai dibaca -> 201 & 200 OK
        mockMvc.perform(post("/api/chats/send")
                        .header("Authorization", "Bearer token-admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "idCustomer": "%s",
                                  "pesan": "Halo Kak Siti, stok ready!"
                                }
                                """.formatted(sitiId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.idCustomer").value(sitiId.toString()))
                .andExpect(jsonPath("$.senderRole").value("ADMIN"));

        when(chatMessageRepository.markAsReadByCustomerAndSenderRole(sitiId, "CUSTOMER")).thenReturn(3);
        mockMvc.perform(patch("/api/chats/read/" + sitiId)
                        .header("Authorization", "Bearer token-admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updated").value(3));
    }

    // ==================== (d) PENGAMANAN UPLOAD FILE & SANITASI ID PRODUK (T-02) ====================

    @Test
    void uploadSvgDanNonGambarDitolak400SedangkanPngJpegWebpValidDisimpanUuidDanNosniffAktif() throws Exception {
        stubToken("token-budi", "budi@gmail.com", "ROLE_B2C");
        stubToken("token-admin", "admin@lezzat.id", "ROLE_ADMIN");

        Customer budi = Customer.builder().idUser(UUID.randomUUID()).nama("Budi").email("budi@gmail.com").tipeAkun("B2C").isActive(true).build();
        Product produk = Product.builder().idProduk("NGT-001").namaProduk("Nugget").kategori("Nugget")
                .hargaEceran(new BigDecimal("35000")).isActive(true).build();

        when(customerRepository.findByEmail("budi@gmail.com")).thenReturn(Optional.of(budi));
        when(customerRepository.save(any(Customer.class))).thenAnswer(inv -> inv.getArgument(0));
        when(productRepository.findById("NGT-001")).thenReturn(Optional.of(produk));
        when(productRepository.save(any(Product.class))).thenAnswer(inv -> inv.getArgument(0));
        when(tieringPriceRepository.findByProduct_IdProdukOrderByMinQtyAsc("NGT-001")).thenReturn(List.of());

        byte[] svgPayload = "<svg xmlns='http://www.w3.org/2000/svg'><script>alert(1)</script></svg>"
                .getBytes(StandardCharsets.UTF_8);
        byte[] htmlPayload = "<!DOCTYPE html><html><body><script>alert(1)</script></body></html>"
                .getBytes(StandardCharsets.UTF_8);

        // 1. SVG dengan MIME image/svg+xml -> 400 + header X-Content-Type-Options: nosniff
        MockMultipartFile svgFile = new MockMultipartFile("file", "xss.svg", "image/svg+xml", svgPayload);
        mockMvc.perform(multipart(HttpMethod.PUT, "/api/customers/me/photo")
                        .file(svgFile)
                        .header("Authorization", "Bearer token-budi"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));

        // 2. SVG menyamar sebagai image/png -> tetap ditolak 400 oleh validasi biner
        MockMultipartFile disguisedSvg = new MockMultipartFile("file", "fake.png", "image/png", svgPayload);
        mockMvc.perform(multipart(HttpMethod.PUT, "/api/products/NGT-001/image")
                        .file(disguisedSvg)
                        .header("Authorization", "Bearer token-admin"))
                .andExpect(status().isBadRequest());

        // 3. HTML / file non-gambar -> 400
        MockMultipartFile htmlFile = new MockMultipartFile("file", "evil.html", "text/html", htmlPayload);
        mockMvc.perform(multipart(HttpMethod.PUT, "/api/customers/me/photo")
                        .file(htmlFile)
                        .header("Authorization", "Bearer token-budi"))
                .andExpect(status().isBadRequest());

        // 4. PNG asli dengan nama file traversal ../../evil.svg -> 200 OK, tersimpan sbg UUID.png
        byte[] validPng = createSampleImageBytes("png");
        MockMultipartFile pngFile = new MockMultipartFile("file", "../../evil.svg", "image/png", validPng);
        mockMvc.perform(multipart(HttpMethod.PUT, "/api/customers/me/photo")
                        .file(pngFile)
                        .header("Authorization", "Bearer token-budi"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));

        assertNotNull(budi.getFotoProfil());
        assertTrue(budi.getFotoProfil().matches("^/uploads/profiles/[0-9a-f\\-]{36}\\.png$"),
                "Path foto profil harus murni UUID + .png, aktual: " + budi.getFotoProfil());
        Path savedProfilePath = Paths.get(budi.getFotoProfil().substring(1)).toAbsolutePath().normalize();
        uploadedFilesToCleanup.add(savedProfilePath);
        assertTrue(Files.exists(savedProfilePath));

        // 5. WEBP valid -> 200 OK, tersimpan sbg UUID.webp di uploads/products/
        byte[] validWebp = createMinimalValidWebpLosslessBytes();
        MockMultipartFile webpFile = new MockMultipartFile("file", "../produk.php", "image/webp", validWebp);
        mockMvc.perform(multipart(HttpMethod.PUT, "/api/products/NGT-001/image")
                        .file(webpFile)
                        .header("Authorization", "Bearer token-admin"))
                .andExpect(status().isOk());

        assertNotNull(produk.getGambar());
        assertTrue(produk.getGambar().matches("^/uploads/products/[0-9a-f\\-]{36}\\.webp$"),
                "Path gambar produk harus murni UUID + .webp, aktual: " + produk.getGambar());
        Path savedProductPath = Paths.get(produk.getGambar().substring(1)).toAbsolutePath().normalize();
        uploadedFilesToCleanup.add(savedProductPath);
        assertTrue(Files.exists(savedProductPath));

        // 6. Sanitasi prefix generateProductId hanya [A-Z0-9]
        ProductService productService = new ProductService(productRepository, tieringPriceRepository, tieringPriceService, FIXED_CLOCK);
        when(productRepository.findTopByIdProdukStartingWithOrderByIdProdukDesc(anyString())).thenReturn(Optional.empty());
        when(productRepository.existsByNamaProdukIgnoreCase(anyString())).thenReturn(false);
        when(productRepository.save(any(Product.class))).thenAnswer(inv -> inv.getArgument(0));

        var req1 = new com.lezzat.b2b2c.frozenfood.dto.request.ProductRequest();
        req1.setNamaProduk("Produk Traversal");
        req1.setKategori("../hack/!@#");
        req1.setHargaEceran(new BigDecimal("25000"));
        req1.setBerat(new BigDecimal("500"));
        var created1 = productService.createProduct(req1);
        assertTrue(created1.getIdProduk().matches("^[A-Z0-9]{3}-\\d{3}$"),
                "Prefix idProduk harus tersanitasi [A-Z0-9], aktual: " + created1.getIdProduk());

        var req2 = new com.lezzat.b2b2c.frozenfood.dto.request.ProductRequest();
        req2.setNamaProduk("Produk Simbol");
        req2.setKategori("!!/..");
        req2.setHargaEceran(new BigDecimal("25000"));
        req2.setBerat(new BigDecimal("500"));
        var created2 = productService.createProduct(req2);
        assertEquals("PRD-001", created2.getIdProduk());
    }

    // ==================== (e) GLOBAL EXCEPTION HANDLER ANTI-LEAK 500 & 413 (T-12) ====================

    @Test
    void globalExceptionHandlerTidakMembocorkanDetailInternalPada500DanTangani413() throws Exception {
        stubToken("token-budi", "budi@gmail.com", "ROLE_B2C");

        // 1. RuntimeException dengan pesan internal sensitif -> HTTP 500 generik, TIDAK bocor ke client
        when(customerRepository.findByEmail("budi@gmail.com"))
                .thenThrow(new RuntimeException("Kriminal: /var/lib/postgresql/secret_password_123"));

        mockMvc.perform(get("/api/customers/me").header("Authorization", "Bearer token-budi"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.message").value(
                        "Terjadi kesalahan pada server. Silakan coba lagi beberapa saat."))
                .andExpect(content().string(not(containsString("Kriminal"))))
                .andExpect(content().string(not(containsString("/var/lib"))))
                .andExpect(content().string(not(containsString("secret_password_123"))));

        // 2. MaxUploadSizeExceededException -> HTTP 413 dengan pesan ramah Indonesia
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        var resp413 = handler.handleMaxUploadSize(new MaxUploadSizeExceededException(2L * 1024 * 1024));
        assertEquals(413, resp413.getStatusCode().value());
        assertNotNull(resp413.getBody());
        assertTrue(String.valueOf(resp413.getBody().get("message")).contains("2 MB"));

        // 3. IllegalArgumentException -> 400, IllegalStateException -> 409
        assertEquals(400, handler.handleIllegalArgument(new IllegalArgumentException("Input tidak sah")).getStatusCode().value());
        assertEquals(409, handler.handleIllegalState(new IllegalStateException("Konflik status")).getStatusCode().value());
    }

    private static byte[] createSampleImageBytes(String format) throws Exception {
        BufferedImage img = new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB);
        img.setRGB(0, 0, Color.BLUE.getRGB());
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(img, format, baos));
        return baos.toByteArray();
    }

    private static byte[] createMinimalValidWebpLosslessBytes() {
        // Minimal valid RIFF + WEBP + VP8L header (26 bytes total, riffSize = 18)
        byte[] data = new byte[26];
        System.arraycopy("RIFF".getBytes(StandardCharsets.US_ASCII), 0, data, 0, 4);
        data[4] = 18; // little-endian RIFF payload size = 26 - 8 = 18
        System.arraycopy("WEBP".getBytes(StandardCharsets.US_ASCII), 0, data, 8, 4);
        System.arraycopy("VP8L".getBytes(StandardCharsets.US_ASCII), 0, data, 12, 4);
        data[16] = 6; // VP8L chunk size
        data[20] = 0x2F; // VP8L lossless signature byte
        return data;
    }
}
