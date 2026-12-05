package com.lezzat.b2b2c.frozenfood.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
public class CustomerResponse {
    private UUID idUser;
    private String nama;
    private String email;
    private String noTelp;
    private String alamat;
    private String tipeAkun;
    private String fotoProfil;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    /**
     * Token JWT baru yang diterbitkan otomatis saat pengguna mengubah email
     * melalui PUT /api/customers/me agar sesi tidak terputus (401).
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String token;
}