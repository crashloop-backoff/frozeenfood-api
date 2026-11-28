package com.lezzat.b2b2c.frozenfood.security;

import java.nio.charset.StandardCharsets;
import java.util.Date;

import javax.crypto.SecretKey;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;

@Component
public class JwtTokenProvider {

    private static final int MIN_SECRET_BYTES = 32;

    // Wajib disuntikkan lewat environment variable JWT_SECRET (app.jwt-secret), tanpa hardcoded fallback.
    @Value("${app.jwt-secret:}")
    private String jwtSecret;

    // Default masa berlaku token: 1 Hari (86400000 ms)
    @Value("${app.jwt-expiration-milliseconds:86400000}")
    private long jwtExpirationDate;

    @PostConstruct
    public void validateJwtSecret() {
        if (jwtSecret == null || jwtSecret.isBlank()) {
            throw new IllegalStateException(
                    "Konfigurasi app.jwt-secret (env JWT_SECRET) wajib diisi dan tidak boleh kosong. "
                            + "Lihat frozeenfood-api/.env.example untuk panduan konfigurasi lokal."
            );
        }
        int byteLength = jwtSecret.getBytes(StandardCharsets.UTF_8).length;
        if (byteLength < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "Konfigurasi app.jwt-secret (env JWT_SECRET) minimal " + MIN_SECRET_BYTES
                            + " byte (256-bit), saat ini hanya " + byteLength + " byte."
            );
        }
    }

    private SecretKey key() {
        return Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8));
    }

    public String generateToken(Authentication authentication) {
        String username = authentication.getName();
        String role = authentication.getAuthorities().iterator().next().getAuthority();
        return generateToken(username, role);
    }

    public String generateToken(String username, String role) {
        Date currentDate = new Date();
        Date expireDate = new Date(currentDate.getTime() + jwtExpirationDate);

        return Jwts.builder()
                .subject(username)
                .claim("role", role)
                .issuedAt(currentDate)
                .expiration(expireDate)
                .signWith(key())
                .compact();
    }

    public String getUsernameFromJWT(String token) {
        return Jwts.parser()
                .verifyWith(key())
                .build()
                .parseSignedClaims(token)
                .getPayload()
                .getSubject();
    }

    public boolean validateToken(String token) {
        try {
            Jwts.parser().verifyWith(key()).build().parseSignedClaims(token);
            return true;
        } catch (JwtException | IllegalArgumentException e) {
            // Di lingkungan production, log exception ditangkap di sini
            return false;
        }
    }
}