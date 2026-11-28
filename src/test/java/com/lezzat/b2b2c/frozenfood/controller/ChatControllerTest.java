package com.lezzat.b2b2c.frozenfood.controller;

import com.lezzat.b2b2c.frozenfood.dto.request.ChatAttachedProductDto;
import com.lezzat.b2b2c.frozenfood.dto.request.ChatSendRequest;
import com.lezzat.b2b2c.frozenfood.dto.response.ChatMessageResponse;
import com.lezzat.b2b2c.frozenfood.entity.ChatMessage;
import com.lezzat.b2b2c.frozenfood.entity.Customer;
import com.lezzat.b2b2c.frozenfood.exception.GlobalExceptionHandler;
import com.lezzat.b2b2c.frozenfood.repository.ChatMessageRepository;
import com.lezzat.b2b2c.frozenfood.repository.CustomerRepository;
import com.lezzat.b2b2c.frozenfood.security.AccessControlHelper;
import com.lezzat.b2b2c.frozenfood.security.JwtAuthenticationFilter;
import com.lezzat.b2b2c.frozenfood.security.JwtTokenProvider;
import com.lezzat.b2b2c.frozenfood.security.SecurityConfig;
import com.lezzat.b2b2c.frozenfood.service.ChatService;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ChatController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, GlobalExceptionHandler.class})
class ChatControllerTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    @Qualifier("springSecurityFilterChain")
    private Filter springSecurityFilterChain;

    @Value("${app.jwt-secret:}")
    private String resolvedJwtSecret;

    private MockMvc mockMvc;

    @MockitoBean private ChatService chatService;
    @MockitoBean private JwtTokenProvider jwtTokenProvider;
    @MockitoBean private UserDetailsService userDetailsService;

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
                .thenReturn(User.withUsername(email)
                        .password("hashed")
                        .authorities(new SimpleGrantedAuthority(role))
                        .disabled(false)
                        .build());
    }

    @Test
    void otorisasiEndpointChat_tanpaToken401_b2cDitolakDiAdminAll_adminBerhasil() throws Exception {
        stubToken("token-b2c", "budi@gmail.com", "ROLE_B2C");
        stubToken("token-admin", "admin@lezzat.id", "ROLE_ADMIN");

        // Tanpa token -> 401
        mockMvc.perform(get("/api/chats/me")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/chats/admin/all")).andExpect(status().isUnauthorized());

        // B2C mencoba akses /api/chats/admin/all -> 403
        mockMvc.perform(get("/api/chats/admin/all").header("Authorization", "Bearer token-b2c"))
                .andExpect(status().isForbidden());

        UUID msgId = UUID.randomUUID();
        UUID custId = UUID.randomUUID();
        ChatMessageResponse sample = new ChatMessageResponse(
                msgId,
                custId,
                "Budi Santoso",
                "budi@gmail.com",
                "B2C",
                "CUSTOMER",
                "Halo admin, nugget ready?",
                new ChatAttachedProductDto("NGT-001", "Nugget Ayam", "Nugget", new BigDecimal("35000"), null, false, BigDecimal.ZERO),
                false,
                Instant.parse("2026-11-28T09:00:00Z")
        );

        when(chatService.getAllAdminMessages()).thenReturn(List.of(sample));
        when(chatService.sendMessage(any(ChatSendRequest.class), any(Authentication.class))).thenReturn(sample);
        when(chatService.markAsRead(any(UUID.class), any(Authentication.class))).thenReturn(2);

        // ADMIN dapat membaca seluruh pesan
        mockMvc.perform(get("/api/chats/admin/all").header("Authorization", "Bearer token-admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].idMessage").value(msgId.toString()))
                .andExpect(jsonPath("$[0].senderRole").value("CUSTOMER"))
                .andExpect(jsonPath("$[0].isRead").value(false))
                .andExpect(jsonPath("$[0].attachedProduct.idProduk").value("NGT-001"));

        // B2C mengirim pesan dengan field ekstra dari frontend (harus lolos deserialisasi)
        mockMvc.perform(post("/api/chats/send")
                        .header("Authorization", "Bearer token-b2c")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "idMessage": "msg-temp-123",
                                  "idCustomer": "%s",
                                  "namaCustomer": "Spoof",
                                  "senderRole": "ADMIN",
                                  "pesan": "Halo admin, nugget ready?",
                                  "isRead": false,
                                  "createdAt": "2026-11-28T09:00:00Z"
                                }
                                """.formatted(custId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.idMessage").value(msgId.toString()))
                .andExpect(jsonPath("$.senderRole").value("CUSTOMER"));

        // PATCH mark as read
        mockMvc.perform(patch("/api/chats/read/" + custId)
                        .header("Authorization", "Bearer token-admin")
                        .param("readerRole", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updated").value(2));
    }

    @Test
    void chatServiceMencegahSpoofingRoleDanIdorSaatKirimAtauTandaiDibaca() {
        ChatMessageRepository chatRepo = mock(ChatMessageRepository.class);
        CustomerRepository customerRepo = mock(CustomerRepository.class);
        ChatService realService = new ChatService(chatRepo, customerRepo, new AccessControlHelper());

        UUID budiId = UUID.randomUUID();
        UUID korbanId = UUID.randomUUID();
        Customer budi = Customer.builder()
                .idUser(budiId)
                .nama("Budi")
                .email("budi@gmail.com")
                .tipeAkun("B2C")
                .isActive(true)
                .build();
        Customer korban = Customer.builder()
                .idUser(korbanId)
                .nama("Siti")
                .email("siti@gmail.com")
                .tipeAkun("B2B")
                .isActive(true)
                .build();

        when(customerRepo.findByEmail("budi@gmail.com")).thenReturn(Optional.of(budi));
        when(customerRepo.findById(korbanId)).thenReturn(Optional.of(korban));
        when(chatRepo.save(any(ChatMessage.class))).thenAnswer(inv -> {
            ChatMessage m = inv.getArgument(0);
            m.setIdMessage(UUID.randomUUID());
            return m;
        });

        Authentication authBudi = new UsernamePasswordAuthenticationToken(
                "budi@gmail.com", null, List.of(new SimpleGrantedAuthority("ROLE_B2C")));
        Authentication authAdmin = new UsernamePasswordAuthenticationToken(
                "admin@lezzat.id", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));

        // 0. Pastikan spring.config.import memuat JWT_SECRET dari file .env lokal
        assertNotNull(resolvedJwtSecret);
        assertEquals(true, resolvedJwtSecret.length() >= 32,
                "JWT_SECRET dari .env lokal harus otomatis terbaca (>= 32 byte)");

        // 1. Budi mengirim dengan idCustomer milik korban + produk terlampir -> tetap memakai budiId & senderRole=CUSTOMER
        ChatAttachedProductDto prod = new ChatAttachedProductDto(
                "NGT-001", "Nugget Ayam", "Nugget", new BigDecimal("35000"), "/uploads/products/ngt.jpg", true, new BigDecimal("20"));
        ChatMessageResponse sentByBudi = realService.sendMessage(
                new ChatSendRequest(korbanId.toString(), "Halo apakah stok ada?", prod), authBudi);
        assertEquals(budiId, sentByBudi.idCustomer());
        assertEquals("CUSTOMER", sentByBudi.senderRole());
        assertNotNull(sentByBudi.attachedProduct());
        assertEquals("NGT-001", sentByBudi.attachedProduct().idProduk());

        // 2. Budi mencoba menandai percakapan milik korban sudah dibaca -> AccessDeniedException (403)
        assertThrows(AccessDeniedException.class, () -> realService.markAsRead(korbanId, authBudi));

        // 3. Admin membalas ke Siti -> senderRole=ADMIN & idCustomer=korbanId
        ChatMessageResponse replyAdmin = realService.sendMessage(
                new ChatSendRequest(korbanId.toString(), "Ready kak, silakan checkout!", null), authAdmin);
        assertEquals(korbanId, replyAdmin.idCustomer());
        assertEquals("ADMIN", replyAdmin.senderRole());

        // 4. Admin menandai pesan pelanggan Siti sebagai dibaca -> menandai senderRole=CUSTOMER
        when(chatRepo.markAsReadByCustomerAndSenderRole(korbanId, "CUSTOMER")).thenReturn(1);
        assertEquals(1, realService.markAsRead(korbanId, authAdmin));
        verify(chatRepo).markAsReadByCustomerAndSenderRole(korbanId, "CUSTOMER");
    }
}
