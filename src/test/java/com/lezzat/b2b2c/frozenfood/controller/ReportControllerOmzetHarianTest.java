package com.lezzat.b2b2c.frozenfood.controller;

import com.lezzat.b2b2c.frozenfood.dto.response.OmzetHarianResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.OmzetHarianResponse.ItemHarian;
import com.lezzat.b2b2c.frozenfood.dto.response.OmzetHarianResponse.Periode;
import com.lezzat.b2b2c.frozenfood.exception.GlobalExceptionHandler;
import com.lezzat.b2b2c.frozenfood.exception.InvalidReportRangeException;
import com.lezzat.b2b2c.frozenfood.security.JwtAuthenticationFilter;
import com.lezzat.b2b2c.frozenfood.security.JwtTokenProvider;
import com.lezzat.b2b2c.frozenfood.security.SecurityConfig;
import com.lezzat.b2b2c.frozenfood.service.ReportService;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ReportController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, GlobalExceptionHandler.class})
class ReportControllerOmzetHarianTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    @Qualifier("springSecurityFilterChain")
    private Filter springSecurityFilterChain;

    private MockMvc mockMvc;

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
    void getOmzetHarian_tanpaTokenDitolak401DanNonAdminDitolak403() throws Exception {
        stubToken("token-b2c", "ritel@lezzat.id", "ROLE_B2C");
        stubToken("token-b2b", "mitra@lezzat.id", "ROLE_B2B");

        // Tanpa token -> 401 Unauthorized
        mockMvc.perform(get("/api/reports/omzet-harian")
                        .param("dari", "2026-11-01")
                        .param("sampai", "2026-11-07"))
                .andExpect(status().isUnauthorized());

        // Role B2C ditolak
        mockMvc.perform(get("/api/reports/omzet-harian")
                        .header("Authorization", "Bearer token-b2c")
                        .param("dari", "2026-11-01")
                        .param("sampai", "2026-11-07"))
                .andExpect(status().isForbidden());

        // Role B2B ditolak
        mockMvc.perform(get("/api/reports/omzet-harian")
                        .header("Authorization", "Bearer token-b2b")
                        .param("dari", "2026-11-01")
                        .param("sampai", "2026-11-07"))
                .andExpect(status().isForbidden());
    }

    @Test
    void getOmzetHarian_adminBerhasilMengembalikanKontrakJson() throws Exception {
        stubToken("token-admin", "admin@lezzat.id", "ROLE_ADMIN");

        LocalDate dari = LocalDate.of(2026, 11, 1);
        LocalDate sampai = LocalDate.of(2026, 11, 2);

        OmzetHarianResponse response = new OmzetHarianResponse(
                new Periode(dari, sampai),
                List.of(
                        new ItemHarian(dari, new BigDecimal("150000"), 2L, new BigDecimal("150000"), BigDecimal.ZERO, 4),
                        new ItemHarian(sampai, BigDecimal.ZERO, 0L, BigDecimal.ZERO, BigDecimal.ZERO, 0)
                )
        );
        when(reportService.getOmzetHarian(dari, sampai)).thenReturn(response);

        mockMvc.perform(get("/api/reports/omzet-harian")
                        .header("Authorization", "Bearer token-admin")
                        .param("dari", "2026-11-01")
                        .param("sampai", "2026-11-02"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.periode.dari").value("2026-11-01"))
                .andExpect(jsonPath("$.periode.sampai").value("2026-11-02"))
                .andExpect(jsonPath("$.harian.length()").value(2))
                .andExpect(jsonPath("$.harian[0].tanggal").value("2026-11-01"))
                .andExpect(jsonPath("$.harian[0].omzetBersih").value(150000))
                .andExpect(jsonPath("$.harian[0].jumlahTransaksi").value(2))
                .andExpect(jsonPath("$.harian[0].omzetB2C").value(150000))
                .andExpect(jsonPath("$.harian[0].omzetB2B").value(0))
                .andExpect(jsonPath("$.harian[0].unitTerjual").value(4))
                .andExpect(jsonPath("$.harian[1].tanggal").value("2026-11-02"))
                .andExpect(jsonPath("$.harian[1].omzetBersih").value(0))
                .andExpect(jsonPath("$.harian[1].jumlahTransaksi").value(0));
    }

    @Test
    void getOmzetHarian_rentangMelebihi366HariMengembalikan400() throws Exception {
        stubToken("token-admin", "admin@lezzat.id", "ROLE_ADMIN");

        LocalDate dari = LocalDate.of(2025, 1, 1);
        LocalDate sampai = LocalDate.of(2026, 1, 2);

        when(reportService.getOmzetHarian(dari, sampai))
                .thenThrow(new InvalidReportRangeException("Rentang tanggal maksimal 366 hari (diminta: 367 hari)"));

        mockMvc.perform(get("/api/reports/omzet-harian")
                        .header("Authorization", "Bearer token-admin")
                        .param("dari", "2025-01-01")
                        .param("sampai", "2026-01-02"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Rentang tanggal maksimal 366 hari (diminta: 367 hari)"));
    }
}
