package com.lezzat.b2b2c.frozenfood.service;

import com.lezzat.b2b2c.frozenfood.dto.request.ChatAttachedProductDto;
import com.lezzat.b2b2c.frozenfood.dto.request.ChatSendRequest;
import com.lezzat.b2b2c.frozenfood.dto.response.ChatMessageResponse;
import com.lezzat.b2b2c.frozenfood.entity.ChatMessage;
import com.lezzat.b2b2c.frozenfood.entity.Customer;
import com.lezzat.b2b2c.frozenfood.repository.ChatMessageRepository;
import com.lezzat.b2b2c.frozenfood.repository.CustomerRepository;
import com.lezzat.b2b2c.frozenfood.security.AccessControlHelper;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class ChatService {

    public static final String ROLE_CUSTOMER = "CUSTOMER";
    public static final String ROLE_ADMIN = "ADMIN";

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final ChatMessageRepository chatMessageRepository;
    private final CustomerRepository customerRepository;
    private final AccessControlHelper accessControlHelper;

    @Transactional(readOnly = true)
    public List<ChatMessageResponse> getMyMessages(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated() || authentication.getName() == null) {
            throw new AccessDeniedException("Anda harus masuk terlebih dahulu untuk melihat percakapan.");
        }
        if (accessControlHelper.isAdmin(authentication)) {
            return List.of();
        }
        Customer customer = findCustomerByEmail(authentication.getName());
        return chatMessageRepository.findByCustomerIdOrderByCreatedAtAsc(customer.getIdUser())
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ChatMessageResponse> getAllAdminMessages() {
        return chatMessageRepository.findAllWithCustomerOrderByCreatedAtAsc()
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public ChatMessageResponse sendMessage(ChatSendRequest request, Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated() || authentication.getName() == null) {
            throw new AccessDeniedException("Anda harus masuk terlebih dahulu untuk mengirim pesan.");
        }

        String trimmedPesan = request.pesan() != null ? request.pesan().trim() : "";
        if (trimmedPesan.isEmpty()) {
            throw new IllegalArgumentException("Pesan tidak boleh kosong.");
        }

        boolean isAdmin = accessControlHelper.isAdmin(authentication);
        Customer targetCustomer;
        String senderRole;

        if (isAdmin) {
            if (request.idCustomer() == null || request.idCustomer().isBlank()) {
                throw new IllegalArgumentException("idCustomer wajib diisi saat admin membalas pesan.");
            }
            UUID targetCustomerId;
            try {
                targetCustomerId = UUID.fromString(request.idCustomer().trim());
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("Format idCustomer tidak valid (harus UUID).");
            }
            targetCustomer = customerRepository.findById(targetCustomerId)
                    .orElseThrow(() -> new EntityNotFoundException(
                            "Pelanggan dengan ID " + targetCustomerId + " tidak ditemukan."));
            if ("ADMIN".equalsIgnoreCase(targetCustomer.getTipeAkun())) {
                throw new IllegalArgumentException("Tidak dapat mengirim pesan pelanggan ke akun ADMIN.");
            }
            senderRole = ROLE_ADMIN;
        } else {
            // Pelanggan selalu mengirim atas namanya sendiri — abaikan idCustomer/senderRole dari body
            targetCustomer = findCustomerByEmail(authentication.getName());
            if (!Boolean.TRUE.equals(targetCustomer.getIsActive())) {
                throw new AccessDeniedException("Akun Anda sedang nonaktif dan tidak dapat mengirim pesan.");
            }
            senderRole = ROLE_CUSTOMER;
        }

        String attachedJson = serializeAttachedProduct(request.attachedProduct());

        ChatMessage message = ChatMessage.builder()
                .customer(targetCustomer)
                .senderRole(senderRole)
                .pesan(trimmedPesan)
                .attachedProductJson(attachedJson)
                .isRead(false)
                .createdAt(Instant.now())
                .build();

        ChatMessage saved = chatMessageRepository.save(message);
        return toResponse(saved);
    }

    @Transactional
    public int markAsRead(UUID customerId, Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated() || authentication.getName() == null) {
            throw new AccessDeniedException("Anda harus masuk terlebih dahulu.");
        }

        boolean isAdmin = accessControlHelper.isAdmin(authentication);
        if (isAdmin) {
            // Admin menandai pesan dari CUSTOMER sebagai sudah dibaca
            return chatMessageRepository.markAsReadByCustomerAndSenderRole(customerId, ROLE_CUSTOMER);
        }

        // Pelanggan hanya boleh menandai percakapan miliknya sendiri (pesan dari ADMIN)
        Customer currentCustomer = findCustomerByEmail(authentication.getName());
        if (!currentCustomer.getIdUser().equals(customerId)) {
            throw new AccessDeniedException("Anda tidak memiliki izin mengubah status baca percakapan lain.");
        }
        return chatMessageRepository.markAsReadByCustomerAndSenderRole(customerId, ROLE_ADMIN);
    }

    private Customer findCustomerByEmail(String email) {
        return customerRepository.findByEmail(email)
                .orElseThrow(() -> new EntityNotFoundException("Akun dengan email " + email + " tidak ditemukan."));
    }

    private String serializeAttachedProduct(ChatAttachedProductDto dto) {
        if (dto == null || dto.idProduk() == null || dto.idProduk().isBlank()) {
            return null;
        }
        try {
            return OBJECT_MAPPER.writeValueAsString(dto);
        } catch (Exception ex) {
            log.warn("Gagal serialisasi attachedProduct untuk chat: {}", ex.getMessage());
            return null;
        }
    }

    private ChatAttachedProductDto deserializeAttachedProduct(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return OBJECT_MAPPER.readValue(json, ChatAttachedProductDto.class);
        } catch (Exception ex) {
            log.warn("Gagal deserialisasi attachedProductJson pada chat: {}", ex.getMessage());
            return null;
        }
    }

    private ChatMessageResponse toResponse(ChatMessage msg) {
        Customer c = msg.getCustomer();
        return new ChatMessageResponse(
                msg.getIdMessage(),
                c.getIdUser(),
                c.getNama(),
                c.getEmail(),
                c.getTipeAkun(),
                msg.getSenderRole(),
                msg.getPesan(),
                deserializeAttachedProduct(msg.getAttachedProductJson()),
                Boolean.TRUE.equals(msg.getIsRead()),
                msg.getCreatedAt()
        );
    }
}
