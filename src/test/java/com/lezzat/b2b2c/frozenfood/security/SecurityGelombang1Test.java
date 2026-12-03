package com.lezzat.b2b2c.frozenfood.security;

import com.lezzat.b2b2c.frozenfood.controller.AuthController;
import com.lezzat.b2b2c.frozenfood.controller.CustomerController;
import com.lezzat.b2b2c.frozenfood.controller.DeliveryController;
import com.lezzat.b2b2c.frozenfood.controller.InventoryController;
import com.lezzat.b2b2c.frozenfood.controller.NotaController;
import com.lezzat.b2b2c.frozenfood.controller.OrderB2CController;
import com.lezzat.b2b2c.frozenfood.controller.OrderController;
import com.lezzat.b2b2c.frozenfood.controller.PaymentController;
import com.lezzat.b2b2c.frozenfood.controller.ProductController;
import com.lezzat.b2b2c.frozenfood.dto.request.DeliveryEstimateRequest;
import com.lezzat.b2b2c.frozenfood.dto.request.DeliveryRequest;
import com.lezzat.b2b2c.frozenfood.dto.request.OrderB2CRequest;
import com.lezzat.b2b2c.frozenfood.dto.request.OrderItemRequest;
import com.lezzat.b2b2c.frozenfood.dto.request.OrderRequest;
import com.lezzat.b2b2c.frozenfood.dto.request.PaymentRequest;
import com.lezzat.b2b2c.frozenfood.dto.request.RegisterRequest;
import com.lezzat.b2b2c.frozenfood.dto.response.CustomerResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.ProductCatalogResponse;
import com.lezzat.b2b2c.frozenfood.entity.Customer;
import com.lezzat.b2b2c.frozenfood.entity.Delivery;
import com.lezzat.b2b2c.frozenfood.entity.Order;
import com.lezzat.b2b2c.frozenfood.entity.Payment;
import com.lezzat.b2b2c.frozenfood.entity.Product;
import com.lezzat.b2b2c.frozenfood.entity.ProductBatch;
import com.lezzat.b2b2c.frozenfood.exception.GlobalExceptionHandler;
import com.lezzat.b2b2c.frozenfood.repository.CustomerRepository;
import com.lezzat.b2b2c.frozenfood.repository.DeliveryRepository;
import com.lezzat.b2b2c.frozenfood.repository.ExpiryAlertRepository;
import com.lezzat.b2b2c.frozenfood.repository.OrderRepository;
import com.lezzat.b2b2c.frozenfood.repository.PaymentRepository;
import com.lezzat.b2b2c.frozenfood.repository.ProductBatchRepository;
import com.lezzat.b2b2c.frozenfood.repository.ProductRepository;
import com.lezzat.b2b2c.frozenfood.repository.TieringPriceRepository;
import com.lezzat.b2b2c.frozenfood.service.AuthService;
import com.lezzat.b2b2c.frozenfood.service.CustomerService;
import com.lezzat.b2b2c.frozenfood.service.DeliveryService;
import com.lezzat.b2b2c.frozenfood.service.DeliverySlotService;
import com.lezzat.b2b2c.frozenfood.service.NotaPdfService;
import com.lezzat.b2b2c.frozenfood.service.OrderB2CService;
import com.lezzat.b2b2c.frozenfood.service.OrderService;
import com.lezzat.b2b2c.frozenfood.service.PaymentService;
import com.lezzat.b2b2c.frozenfood.service.ProductService;
import com.lezzat.b2b2c.frozenfood.service.TieringPriceService;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryPlanner;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryProperties;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryRoutePlanner;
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
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifikasi keamanan Gelombang 1:
 * C-01 (Privilege Escalation), C-02 (Hardcoded JWT Secret), T-04 (Akun Nonaktif),
 * C-04 (Mutasi Produk), C-05 (BFLA Endpoint Admin), C-06 (Checkout B2C IDOR & Guard),
 * T-01 (IDOR Order/Nota/Payment/Delivery), C-13 (401 Unauthorized & JWT Refresh Ganti Email).
 */
@WebMvcTest(controllers = {
        AuthController.class,
        ProductController.class,
        CustomerController.class,
        OrderController.class,
        OrderB2CController.class,
        NotaController.class,
        PaymentController.class,
        DeliveryController.class,
        InventoryController.class
})
@AutoConfigureMockMvc(addFilters = false)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, GlobalExceptionHandler.class})
class SecurityGelombang1Test {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    @Qualifier("springSecurityFilterChain")
    private Filter springSecurityFilterChain;

    private MockMvc mockMvc;

    @MockitoBean private AuthService authService;
    @MockitoBean private ProductService productService;
    @MockitoBean private CustomerService customerService;
    @MockitoBean private OrderService orderService;
    @MockitoBean private OrderB2CService orderB2CService;
    @MockitoBean private NotaPdfService notaPdfService;
    @MockitoBean private PaymentService paymentService;
    @MockitoBean private DeliveryService deliveryService;
    @MockitoBean private DeliveryRoutePlanner deliveryRoutePlanner;
    @MockitoBean private FefoInventoryService fefoInventoryService;
    @MockitoBean private ExpiryAlertRepository expiryAlertRepository;
    @MockitoBean private JwtTokenProvider jwtTokenProvider;
    @MockitoBean private UserDetailsService userDetailsService;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .addFilters(springSecurityFilterChain)
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void stubActiveToken(String token, String email, String role) {
        when(jwtTokenProvider.validateToken(token)).thenReturn(true);
        when(jwtTokenProvider.getUsernameFromJWT(token)).thenReturn(email);
        when(userDetailsService.loadUserByUsername(email))
                .thenReturn(User.withUsername(email)
                        .password("hashed")
                        .authorities(new SimpleGrantedAuthority(role))
                        .disabled(false)
                        .build());
    }

    // ==================== C-01: PRIVILEGE ESCALATION REGISTER ====================

    @Test
    void registerSebagaiAdminDitolak400OlehDtoDanAuthService() throws Exception {
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "nama": "Penyusup",
                                  "email": "evil@example.com",
                                  "password": "password123",
                                  "noTelp": "081234567890",
                                  "alamat": "Jl. Test 123",
                                  "tipeAkun": "ADMIN"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.tipeAkun").exists());

        // Defense-in-depth langsung pada AuthService.register()
        AuthService realAuthService = new AuthService(
                mock(AuthenticationManager.class),
                mock(JwtTokenProvider.class),
                mock(CustomerRepository.class),
                mock(PasswordEncoder.class),
                mock(GoogleTokenVerifier.class),
                mock(UserDetailsService.class)
        );
        RegisterRequest adminReq = new RegisterRequest();
        adminReq.setNama("Penyusup");
        adminReq.setEmail("evil@example.com");
        adminReq.setPassword("password123");
        adminReq.setNoTelp("081234567890");
        adminReq.setAlamat("Jl. Test 123");
        adminReq.setTipeAkun("ADMIN");

        assertThrows(IllegalArgumentException.class, () -> realAuthService.register(adminReq));
    }

    // ==================== C-02: VALIDASI JWT SECRET ====================

    @Test
    void jwtTokenProviderMenolakSecretKosongAtauPendek() {
        JwtTokenProvider emptyProvider = new JwtTokenProvider();
        ReflectionTestUtils.setField(emptyProvider, "jwtSecret", "");
        assertThrows(IllegalStateException.class, emptyProvider::validateJwtSecret);

        JwtTokenProvider shortProvider = new JwtTokenProvider();
        ReflectionTestUtils.setField(shortProvider, "jwtSecret", "terlalu-pendek-123");
        assertThrows(IllegalStateException.class, shortProvider::validateJwtSecret);

        JwtTokenProvider validProvider = new JwtTokenProvider();
        ReflectionTestUtils.setField(validProvider, "jwtSecret", "ini-rahasia-jwt-valid-minimal-32-byte-2026!");
        ReflectionTestUtils.setField(validProvider, "jwtExpirationDate", 60000L);
        validProvider.validateJwtSecret();
        String token = validProvider.generateToken("budi@gmail.com", "ROLE_B2C");
        assertTrue(validProvider.validateToken(token));
        assertEquals("budi@gmail.com", validProvider.getUsernameFromJWT(token));
    }

    // ==================== T-04 & C-13: AKUN NONAKTIF & 401 UNAUTHORIZED ====================

    @Test
    void akunNonaktifDitolakSaatLoginDanJwtLamaDitolak401() throws Exception {
        // 1. UserDetailsServiceImpl menandai isActive=false sebagai disabled
        CustomerRepository repo = mock(CustomerRepository.class);
        Customer inactive = Customer.builder()
                .idUser(UUID.randomUUID())
                .email("nonaktif@gmail.com")
                .password("$2a$10$hashed")
                .tipeAkun("B2C")
                .isActive(false)
                .build();
        when(repo.findByEmail("nonaktif@gmail.com")).thenReturn(Optional.of(inactive));

        UserDetailsServiceImpl uds = new UserDetailsServiceImpl(repo);
        UserDetails details = uds.loadUserByUsername("nonaktif@gmail.com");
        assertFalse(details.isEnabled());

        // 2. JwtAuthenticationFilter menolak token milik akun nonaktif -> 401 Unauthorized
        when(jwtTokenProvider.validateToken("token-disabled")).thenReturn(true);
        when(jwtTokenProvider.getUsernameFromJWT("token-disabled")).thenReturn("nonaktif@gmail.com");
        when(userDetailsService.loadUserByUsername("nonaktif@gmail.com")).thenReturn(details);

        mockMvc.perform(get("/api/customers/me").header("Authorization", "Bearer token-disabled"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        // 3. Request tanpa token / token expired -> 401 Unauthorized (bukan 403)
        mockMvc.perform(get("/api/customers/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        // 4. Login akun nonaktif (DisabledException) -> 403 pesan ramah Indonesia
        when(authService.login(any())).thenThrow(new DisabledException("User is disabled"));
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"nonaktif@gmail.com\",\"password\":\"password123\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(
                        "Akun Anda sedang nonaktif. Silakan hubungi admin Lezzat Frozen Food untuk bantuan lebih lanjut."));
    }

    // ==================== C-04: MUTASI PRODUK WAJIB ADMIN ====================

    @Test
    void mutasiProdukDitolakUntukPublikDanPelangganBiasaNamunGetTetapPublik() throws Exception {
        stubActiveToken("token-b2c", "budi@gmail.com", "ROLE_B2C");
        stubActiveToken("token-admin", "admin@lezzat.id", "ROLE_ADMIN");

        when(productService.getAllProducts()).thenReturn(List.of(
                ProductCatalogResponse.builder().idProduk("NGT-001").namaProduk("Nugget").build()
        ));

        // Publik boleh GET katalog
        mockMvc.perform(get("/api/products")).andExpect(status().isOk());

        // Tanpa login -> 401 pada mutasi produk
        mockMvc.perform(delete("/api/products/NGT-001")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/products/NGT-001/tiering")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"minQty\":10,\"maxQty\":50,\"hargaPerUnit\":1000}"))
                .andExpect(status().isUnauthorized());

        // Pelanggan B2C -> 403 pada semua mutasi produk
        mockMvc.perform(post("/api/products")
                        .header("Authorization", "Bearer token-b2c")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"namaProduk\":\"Hack\",\"kategori\":\"Nugget\",\"hargaEceran\":1,\"berat\":500}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/products/NGT-001")
                        .header("Authorization", "Bearer token-b2c")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"namaProduk\":\"Hack\",\"kategori\":\"Nugget\",\"hargaEceran\":1,\"berat\":500}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/products/NGT-001").header("Authorization", "Bearer token-b2c"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/products/NGT-001/tiering")
                        .header("Authorization", "Bearer token-b2c")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"minQty\":10,\"maxQty\":50,\"hargaPerUnit\":1}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/products/tiering/" + UUID.randomUUID())
                        .header("Authorization", "Bearer token-b2c"))
                .andExpect(status().isForbidden());

        // ADMIN boleh menghapus produk
        mockMvc.perform(delete("/api/products/NGT-001").header("Authorization", "Bearer token-admin"))
                .andExpect(status().isNoContent());

        // C-06 (HTTP layer): ADMIN ditolak 403 saat mencoba checkout lewat /api/orders/retail maupun /api/orders/checkout
        mockMvc.perform(post("/api/orders/retail")
                        .header("Authorization", "Bearer token-admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"idProduk\":\"NGT-001\",\"quantity\":1}]}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/orders/checkout")
                        .header("Authorization", "Bearer token-admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"idProduk\":\"NGT-001\",\"quantity\":1}]}"))
                .andExpect(status().isForbidden());
    }

    // ==================== C-05: BFLA ENDPOINT ADMIN ====================

    @Test
    void endpointAdminDitolak403UntukPelangganBiasaNamunCustomersMeTetapDiizinkan() throws Exception {
        stubActiveToken("token-b2c", "budi@gmail.com", "ROLE_B2C");
        UUID randomId = UUID.randomUUID();

        when(customerService.getMyProfile("budi@gmail.com")).thenReturn(
                CustomerResponse.builder().idUser(randomId).email("budi@gmail.com").nama("Budi").tipeAkun("B2C").build()
        );

        // /api/customers/me tetap dapat diakses user terautentikasi
        mockMvc.perform(get("/api/customers/me").header("Authorization", "Bearer token-b2c"))
                .andExpect(status().isOk());

        // Semua jalur admin ditolak 403 untuk B2C
        mockMvc.perform(get("/api/customers").header("Authorization", "Bearer token-b2c"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/customers/" + randomId).header("Authorization", "Bearer token-b2c"))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/customers/" + randomId).header("Authorization", "Bearer token-b2c"))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/orders").header("Authorization", "Bearer token-b2c"))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/orders/" + randomId + "/status")
                        .header("Authorization", "Bearer token-b2c")
                        .param("status", "DIBAYAR"))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/deliveries").header("Authorization", "Bearer token-b2c"))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/deliveries/" + randomId + "/konfirmasi-admin")
                        .header("Authorization", "Bearer token-b2c")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ongkir\":0,\"namaPengantar\":\"Sendiri\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/deliveries/" + randomId + "/pengantar")
                        .header("Authorization", "Bearer token-b2c")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"namaPengantar\":\"Hack\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/deliveries/" + randomId + "/status")
                        .header("Authorization", "Bearer token-b2c")
                        .param("statusDelivery", "TERKIRIM"))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/inventory/alerts").header("Authorization", "Bearer token-b2c"))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/inventory/alerts/" + randomId + "/resolve")
                        .header("Authorization", "Bearer token-b2c"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/inventory/deduct")
                        .header("Authorization", "Bearer token-b2c")
                        .param("productId", "NGT-001")
                        .param("quantity", "100"))
                .andExpect(status().isForbidden());
    }

    @Test
    void customerServiceMenolakPenghapusanAdminDanMenerbitkanJwtBaruSaatGantiEmail() {
        CustomerRepository repo = mock(CustomerRepository.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        JwtTokenProvider realJwt = new JwtTokenProvider();
        ReflectionTestUtils.setField(realJwt, "jwtSecret", "ini-rahasia-jwt-valid-minimal-32-byte-2026!");
        ReflectionTestUtils.setField(realJwt, "jwtExpirationDate", 60000L);
        realJwt.validateJwtSecret();

        UUID adminId = UUID.randomUUID();
        Customer admin = Customer.builder().idUser(adminId).email("admin@lezzat.id").tipeAkun("ADMIN").isActive(true).build();
        when(repo.findByIdAndDeletedAtIsNull(adminId)).thenReturn(Optional.of(admin));

        CustomerService svc = new CustomerService(repo, encoder, realJwt);
        assertThrows(AccessDeniedException.class, () -> svc.deleteCustomerById(adminId));

        // C-13: ganti email menerbitkan token JWT baru
        UUID userId = UUID.randomUUID();
        Customer budi = Customer.builder().idUser(userId).nama("Budi").email("lama@gmail.com").tipeAkun("B2C").isActive(true).build();
        when(repo.findByEmail("lama@gmail.com")).thenReturn(Optional.of(budi));
        when(repo.existsByEmailAndIdUserNot("baru@gmail.com", userId)).thenReturn(false);
        when(repo.save(any(Customer.class))).thenAnswer(inv -> inv.getArgument(0));

        var req = new com.lezzat.b2b2c.frozenfood.dto.request.CustomerUpdateRequest();
        req.setEmail("baru@gmail.com");
        CustomerResponse updated = svc.updateMyProfile("lama@gmail.com", req);
        assertNotNull(updated.getToken());
        assertEquals("baru@gmail.com", realJwt.getUsernameFromJWT(updated.getToken()));
    }

    // ==================== C-06: B2C CHECKOUT IDOR & GUARD ====================

    @Test
    void checkoutB2CMengabaikanIdUserBodyDanMenolakAdminAtauProdukNonaktif() {
        OrderRepository orderRepo = mock(OrderRepository.class);
        CustomerRepository customerRepo = mock(CustomerRepository.class);
        ProductRepository productRepo = mock(ProductRepository.class);
        ProductBatchRepository batchRepo = mock(ProductBatchRepository.class);
        FefoInventoryService realFefo = new FefoInventoryService(batchRepo);
        TieringPriceRepository tieringRepo = mock(TieringPriceRepository.class);
        TieringPriceService tieringService = new TieringPriceService(tieringRepo, batchRepo);
        AccessControlHelper acl = new AccessControlHelper();

        OrderB2CService b2cService = new OrderB2CService(
                orderRepo, customerRepo, productRepo, tieringService, acl);

        UUID idB2c = UUID.randomUUID();
        UUID idKorbanB2b = UUID.randomUUID();
        Customer b2cCustomer = Customer.builder().idUser(idB2c).email("budi@gmail.com").tipeAkun("B2C").isActive(true).build();
        Product produkAktif = Product.builder().idProduk("NGT-001").namaProduk("Nugget").hargaEceran(new BigDecimal("40000")).isActive(true).build();
        Product produkNonaktif = Product.builder().idProduk("NGT-OFF").namaProduk("Nugget Lama").hargaEceran(new BigDecimal("40000")).isActive(false).build();
        ProductBatch batch = ProductBatch.builder().idProdBatch("B-1").product(produkAktif).stokAwal(10).stokOnline(10).tanggalExp(LocalDate.now().plusDays(60)).build();

        when(customerRepo.findByEmail("budi@gmail.com")).thenReturn(Optional.of(b2cCustomer));
        when(productRepo.findById("NGT-001")).thenReturn(Optional.of(produkAktif));
        when(productRepo.findById("NGT-OFF")).thenReturn(Optional.of(produkNonaktif));
        when(batchRepo.findAvailableFefoForUpdate(eq("NGT-001"), any(LocalDate.class))).thenReturn(List.of(batch));
        when(tieringRepo.findDynamicB2BPrice("NGT-001", 1)).thenReturn(List.of());
        when(tieringRepo.findByProduct_IdProdukOrderByMinQtyAsc("NGT-001")).thenReturn(List.of());
        when(orderRepo.save(any(Order.class))).thenAnswer(inv -> {
            Order o = inv.getArgument(0);
            o.setIdOrder(UUID.randomUUID());
            return o;
        });

        Authentication authB2c = new UsernamePasswordAuthenticationToken(
                "budi@gmail.com", null, List.of(new SimpleGrantedAuthority("ROLE_B2C")));

        // Mengirim idUser milik korban B2B -> diabaikan, order tetap milik budi (B2C)
        var res = b2cService.createRetailOrder(
                new OrderB2CRequest(idKorbanB2b, List.of(new OrderItemRequest("NGT-001", 1)), null), authB2c);
        assertEquals(idB2c, res.idUser());
        assertEquals(0, new BigDecimal("40000.00").compareTo(res.totalTagihan()));

        // Produk nonaktif ditolak 400 (IllegalArgumentException)
        assertThrows(IllegalArgumentException.class, () -> b2cService.createRetailOrder(
                new OrderB2CRequest(null, List.of(new OrderItemRequest("NGT-OFF", 1)), null), authB2c));

        // ADMIN ditolak checkout pada B2C maupun B2B OrderService
        Authentication authAdmin = new UsernamePasswordAuthenticationToken(
                "admin@lezzat.id", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        assertThrows(AccessDeniedException.class, () -> b2cService.createRetailOrder(
                new OrderB2CRequest(null, List.of(new OrderItemRequest("NGT-001", 1)), null), authAdmin));

        OrderService realOrderService = new OrderService(orderRepo, customerRepo, productRepo, tieringService, realFefo, acl);
        SecurityContextHolder.getContext().setAuthentication(authAdmin);
        OrderRequest b2bReq = new OrderRequest();
        OrderRequest.ItemRequest item = new OrderRequest.ItemRequest();
        item.setIdProduk("NGT-001");
        item.setQuantity(1);
        b2bReq.setItems(List.of(item));
        assertThrows(AccessDeniedException.class, () -> realOrderService.createOrder(b2bReq));

        // Produk nonaktif ditolak pada OrderService
        SecurityContextHolder.getContext().setAuthentication(authB2c);
        OrderRequest inactiveProdReq = new OrderRequest();
        OrderRequest.ItemRequest offItem = new OrderRequest.ItemRequest();
        offItem.setIdProduk("NGT-OFF");
        offItem.setQuantity(1);
        inactiveProdReq.setItems(List.of(offItem));
        assertThrows(IllegalArgumentException.class, () -> realOrderService.createOrder(inactiveProdReq));
    }

    // ==================== T-01: IDOR GUARD ORDER, NOTA, PAYMENT, DELIVERY ====================

    @Test
    void idorGuardMenolakAksesPesananNotaPaymentDeliveryMilikOrangLain() {
        AccessControlHelper acl = new AccessControlHelper();

        Customer korban = Customer.builder().idUser(UUID.randomUUID()).email("korban@gmail.com").tipeAkun("B2C").isActive(true).build();
        UUID idOrder = UUID.randomUUID();
        Order orderKorban = Order.builder()
                .idOrder(idOrder)
                .customer(korban)
                .tipeOrder("B2C")
                .status("MENUNGGU_PEMBAYARAN")
                .ongkir(BigDecimal.ZERO)
                .totalTagihan(new BigDecimal("50000.00"))
                .items(List.of())
                .build();

        UUID idPayment = UUID.randomUUID();
        Payment paymentKorban = Payment.builder().idPayment(idPayment).order(orderKorban).status("PENDING").build();

        UUID idDelivery = UUID.randomUUID();
        Delivery deliveryKorban = Delivery.builder().idDelivery(idDelivery).order(orderKorban).statusDelivery("MENUNGGU_PICKUP").build();

        Authentication authPenyerang = new UsernamePasswordAuthenticationToken(
                "penyerang@gmail.com", null, List.of(new SimpleGrantedAuthority("ROLE_B2C")));
        Authentication authKorban = new UsernamePasswordAuthenticationToken(
                "korban@gmail.com", null, List.of(new SimpleGrantedAuthority("ROLE_B2C")));
        Authentication authAdmin = new UsernamePasswordAuthenticationToken(
                "admin@lezzat.id", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));

        // 1. OrderService.getOrderById
        OrderRepository orderRepo = mock(OrderRepository.class);
        when(orderRepo.findByIdWithItems(idOrder)).thenReturn(Optional.of(orderKorban));
        when(orderRepo.findById(idOrder)).thenReturn(Optional.of(orderKorban));
        when(orderRepo.findByIdForUpdate(idOrder)).thenReturn(Optional.of(orderKorban));
        OrderService realOrderService = new OrderService(
                orderRepo, mock(CustomerRepository.class), mock(ProductRepository.class),
                mock(TieringPriceService.class), mock(FefoInventoryService.class), acl);
        assertThrows(AccessDeniedException.class, () -> realOrderService.getOrderById(idOrder, authPenyerang));
        assertNotNull(realOrderService.getOrderById(idOrder, authKorban));
        assertNotNull(realOrderService.getOrderById(idOrder, authAdmin));

        // 2. NotaPdfService.generateNotaPdf
        PaymentRepository payRepo = mock(PaymentRepository.class);
        DeliveryRepository delivRepo = mock(DeliveryRepository.class);
        NotaPdfService realNotaService = new NotaPdfService(
                orderRepo, payRepo, delivRepo, mock(TieringPriceService.class), acl);
        assertThrows(AccessDeniedException.class, () -> realNotaService.generateNotaPdf(idOrder, authPenyerang));

        // 3. PaymentService (initiatePayment, getById, getByOrderId)
        when(payRepo.findById(idPayment)).thenReturn(Optional.of(paymentKorban));
        when(payRepo.findByOrder_IdOrder(idOrder)).thenReturn(List.of(paymentKorban));
        PaymentService realPaymentService = new PaymentService(
                payRepo, orderRepo, delivRepo, mock(FefoInventoryService.class), acl,
                mock(MidtransClient.class),
                java.time.Clock.system(java.time.ZoneId.of("Asia/Jakarta")));
        assertThrows(AccessDeniedException.class, () -> realPaymentService.initiatePayment(new PaymentRequest(idOrder, "QRIS"), authPenyerang));
        assertThrows(AccessDeniedException.class, () -> realPaymentService.getById(idPayment, authPenyerang));
        assertThrows(AccessDeniedException.class, () -> realPaymentService.getByOrderId(idOrder, authPenyerang));
        assertEquals(1, realPaymentService.getByOrderId(idOrder, authKorban).size());
        assertEquals(1, realPaymentService.getByOrderId(idOrder, authAdmin).size());

        // 4. DeliveryService (createDelivery, estimate with idOrder, getById, getByOrderId)
        when(delivRepo.findById(idDelivery)).thenReturn(Optional.of(deliveryKorban));
        when(delivRepo.findByOrder_IdOrder(idOrder)).thenReturn(Optional.of(deliveryKorban));
        DeliveryService realDeliveryService = new DeliveryService(
                delivRepo, orderRepo, payRepo, mock(ProductRepository.class), mock(DeliveryPlanner.class),
                new DeliveryProperties(), mock(DeliverySlotService.class), acl);

        assertThrows(AccessDeniedException.class, () -> realDeliveryService.createDelivery(
                new DeliveryRequest(idOrder, "Jl. Palsu", -7.78, 110.37, null), authPenyerang));
        assertThrows(AccessDeniedException.class, () -> realDeliveryService.estimate(
                new DeliveryEstimateRequest(-7.78, 110.37, idOrder, null), authPenyerang));
        assertThrows(AccessDeniedException.class, () -> realDeliveryService.getById(idDelivery, authPenyerang));
        assertThrows(AccessDeniedException.class, () -> realDeliveryService.getByOrderId(idOrder, authPenyerang));
        assertEquals(idDelivery, realDeliveryService.getByOrderId(idOrder, authKorban).idDelivery());
        assertEquals(idDelivery, realDeliveryService.getByOrderId(idOrder, authAdmin).idDelivery());
        verify(delivRepo).findById(eq(idDelivery));
    }
}
