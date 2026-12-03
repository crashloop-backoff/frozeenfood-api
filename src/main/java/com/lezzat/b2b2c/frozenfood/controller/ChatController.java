package com.lezzat.b2b2c.frozenfood.controller;

import com.lezzat.b2b2c.frozenfood.dto.request.ChatSendRequest;
import com.lezzat.b2b2c.frozenfood.dto.response.ChatMessageResponse;
import com.lezzat.b2b2c.frozenfood.service.ChatService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/chats")
@RequiredArgsConstructor
public class ChatController {

    private final ChatService chatService;

    @GetMapping("/me")
    public ResponseEntity<List<ChatMessageResponse>> getMyMessages(Authentication authentication) {
        return ResponseEntity.ok(chatService.getMyMessages(authentication));
    }

    @GetMapping("/admin/all")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<List<ChatMessageResponse>> getAllAdminMessages() {
        return ResponseEntity.ok(chatService.getAllAdminMessages());
    }

    @PostMapping("/send")
    public ResponseEntity<ChatMessageResponse> sendMessage(
            @Valid @RequestBody ChatSendRequest request,
            Authentication authentication) {
        ChatMessageResponse saved = chatService.sendMessage(request, authentication);
        return ResponseEntity.status(HttpStatus.CREATED).body(saved);
    }

    @PatchMapping("/read/{customerId}")
    public ResponseEntity<Map<String, Object>> markAsRead(
            @PathVariable UUID customerId,
            @RequestParam(required = false) String readerRole,
            Authentication authentication) {
        // readerRole dari query diabaikan; peran pembaca selalu ditentukan dari Authentication.
        int updated = chatService.markAsRead(customerId, authentication);
        return ResponseEntity.ok(Map.of(
                "idCustomer", customerId,
                "updated", updated
        ));
    }
}
