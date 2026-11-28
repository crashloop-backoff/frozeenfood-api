package com.lezzat.b2b2c.frozenfood.controller;

import com.lezzat.b2b2c.frozenfood.dto.response.AdminProductResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.LaporanPenjualanResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.OrderItemResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.OrderResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.ProductBatchResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.ProductCatalogResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.ReportResponse;
import com.lezzat.b2b2c.frozenfood.exception.GlobalExceptionHandler;
import com.lezzat.b2b2c.frozenfood.security.JwtAuthenticationFilter;
import com.lezzat.b2b2c.frozenfood.security.JwtTokenProvider;
import com.lezzat.b2b2c.frozenfood.security.SecurityConfig;
import com.lezzat.b2b2c.frozenfood.service.OrderService;
import com.lezzat.b2b2c.frozenfood.service.ProductBatchService;
import com.lezzat.b2b2c.frozenfood.service.ProductService;
import com.lezzat.b2b2c.frozenfood.service.ReportService;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {
        ProductController.class,
        AdminProductController.class,
        ProductBatchController.class,
        OrderController.class,
        ReportController.class
})
@AutoConfigureMockMvc(addFilters = false)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, GlobalExceptionHandler.class})
class PublicResponseSecurityTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    @Qualifier("springSecurityFilterChain")
    private Filter springSecurityFilterChain;

    private MockMvc mockMvc;

    @MockitoBean
    private ProductService productService;

    @MockitoBean
    private ProductBatchService productBatchService;

    @MockitoBean
    private OrderService orderService;

    @MockitoBean
    private ReportService reportService;

    @MockitoBean
    private JwtTokenProvider jwtTokenProvider;

    @MockitoBean
    private UserDetailsService userDetailsService;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .addFilters(springSecurityFilterChain)
                .build();
    }

    private void stubToken(String token, String email, String role) {
        when(jwtTokenProvider.validateToken(token)).thenReturn(true);
        when(jwtTokenProvider.getUsernameFromJWT(token)).thenReturn(email);
        when(userDetailsService.loadUserByUsername(email))
                .thenReturn(new User(email, "hashed", List.of(new SimpleGrantedAuthority(role))));
    }

    @Test
    void responsPublikDanPelangganTidakMemuatHargaModal() throws Exception {
        stubToken("token-b2c", "budi@gmail.com", "ROLE_B2C");

        ProductCatalogResponse catalogItem = ProductCatalogResponse.builder()
                .idProduk("NGT-001")
                .namaProduk("Nugget Ayam Crispy")
                .kategori("Nugget")
                .hargaEceran(new BigDecimal("40000.00"))
                .totalStock(15)
                .isActive(true)
                .build();
        when(productService.getAllProducts()).thenReturn(List.of(catalogItem));
        when(productService.getProductById("NGT-001")).thenReturn(catalogItem);
        when(productService.searchProducts("nugget")).thenReturn(List.of(catalogItem));

        OrderResponse orderResponse = new OrderResponse(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "B2C",
                "DIBAYAR",
                new BigDecimal("10000.00"),
                new BigDecimal("90000.00"),
                null,
                List.of(new OrderItemResponse(
                        UUID.randomUUID(),
                        "NGT-001",
                        "Nugget Ayam Crispy",
                        "B-NGT001-270501",
                        2,
                        new BigDecimal("40000.00"),
                        new BigDecimal("40000.00"),
                        BigDecimal.ZERO,
                        "Harga Normal",
                        new BigDecimal("80000.00")
                )),
                LocalDateTime.of(2026, 11, 20, 10, 0)
        );
        when(orderService.getMyOrders()).thenReturn(List.of(orderResponse));

        // 1. Katalog publik GET /api/products (tanpa hargaModal, hargaBeli, maupun keuntungan)
        mockMvc.perform(get("/api/products"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("hargaModal"))))
                .andExpect(content().string(not(containsString("hargaBeli"))))
                .andExpect(content().string(not(containsString("keuntungan"))));

        // 2. Detail produk publik GET /api/products/{id}
        mockMvc.perform(get("/api/products/NGT-001"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("hargaModal"))))
                .andExpect(content().string(not(containsString("hargaBeli"))))
                .andExpect(content().string(not(containsString("keuntungan"))));

        // 3. Pencarian produk publik GET /api/products/search
        mockMvc.perform(get("/api/products/search").param("keyword", "nugget"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("hargaModal"))))
                .andExpect(content().string(not(containsString("hargaBeli"))))
                .andExpect(content().string(not(containsString("keuntungan"))));

        // 4. Riwayat pesanan pelanggan GET /api/orders/my
        mockMvc.perform(get("/api/orders/my").header("Authorization", "Bearer token-b2c"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("hargaModal"))))
                .andExpect(content().string(not(containsString("hargaModalSatuan"))));
    }

    @Test
    void endpointAdminModalDanLaporanHanyaUntukAdminDanValidasiNegatif400() throws Exception {
        stubToken("token-b2c", "budi@gmail.com", "ROLE_B2C");
        stubToken("token-b2b", "mitra@kuliner.id", "ROLE_B2B");
        stubToken("token-admin", "admin@lezzat.id", "ROLE_ADMIN");

        // Non-ADMIN ditolak 403 pada /api/admin/products, /api/inventory/batches, /api/reports/omzet, /api/reports/penjualan
        mockMvc.perform(get("/api/admin/products").header("Authorization", "Bearer token-b2c"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/inventory/batches").header("Authorization", "Bearer token-b2b"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/reports/omzet")
                        .header("Authorization", "Bearer token-b2c")
                        .param("mulai", "2026-11-01")
                        .param("akhir", "2026-11-28"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/reports/penjualan")
                        .header("Authorization", "Bearer token-b2b")
                        .param("mulai", "2026-11-01")
                        .param("akhir", "2026-11-28"))
                .andExpect(status().isForbidden());

        // ADMIN berhasil melihat hargaModal pada /api/admin/products dan /api/inventory/batches
        AdminProductResponse adminProd = AdminProductResponse.builder()
                .idProduk("NGT-001")
                .namaProduk("Nugget Ayam")
                .hargaEceran(new BigDecimal("40000.00"))
                .hargaModal(new BigDecimal("28000.00"))
                .build();
        when(productService.getAllProductsAdmin()).thenReturn(List.of(adminProd));
        when(productBatchService.getBatches(null)).thenReturn(List.of(new ProductBatchResponse(
                "B-NGT001-270501", "NGT-001", "Nugget Ayam", 50, 40,
                LocalDate.of(2027, 5, 1), null, null, new BigDecimal("27500.00")
        )));
        when(reportService.getLaporanOmzet(any(), any())).thenReturn(new ReportResponse(
                LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 28),
                new BigDecimal("100000"), 1L, new BigDecimal("100000"),
                new BigDecimal("100000"), BigDecimal.ZERO,
                new BigDecimal("70000"), new BigDecimal("30000"), new BigDecimal("30.00"),
                0L, false
        ));
        when(reportService.getLaporanPenjualan(any(), any())).thenReturn(new LaporanPenjualanResponse(
                LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 28),
                1L, 2, 1L, 0L, 2, 0, List.of()
        ));

        mockMvc.perform(get("/api/admin/products").header("Authorization", "Bearer token-admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].hargaModal").value(28000.0));

        mockMvc.perform(get("/api/inventory/batches").header("Authorization", "Bearer token-admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].hargaModal").value(27500.0));

        mockMvc.perform(get("/api/reports/omzet")
                        .header("Authorization", "Bearer token-admin")
                        .param("mulai", "2026-11-01")
                        .param("akhir", "2026-11-28"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hppTotal").value(70000))
                .andExpect(jsonPath("$.labaKotor").value(30000))
                .andExpect(jsonPath("$.marginPersen").value(30.0))
                .andExpect(jsonPath("$.jumlahItemTanpaModal").value(0))
                .andExpect(jsonPath("$.modalEstimasi").value(false));

        // Validasi hargaModal negatif ditolak 400 Bad Request
        mockMvc.perform(post("/api/admin/products")
                        .header("Authorization", "Bearer token-admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "namaProduk": "Nugget Test",
                                  "kategori": "Nugget",
                                  "hargaEceran": 40000,
                                  "hargaModal": -5000,
                                  "berat": 0.5
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.hargaModal").exists());

        mockMvc.perform(post("/api/inventory/batches")
                        .header("Authorization", "Bearer token-admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "productId": "NGT-001",
                                  "stokAwal": 10,
                                  "tanggalExp": "2028-05-01",
                                  "hargaModal": -1000
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.hargaModal").exists());
    }
}
