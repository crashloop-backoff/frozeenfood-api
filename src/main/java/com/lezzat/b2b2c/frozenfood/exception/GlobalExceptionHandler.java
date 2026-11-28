package com.lezzat.b2b2c.frozenfood.exception;

import jakarta.persistence.EntityNotFoundException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(EntityNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleNotFound(EntityNotFoundException ex) {
        return buildResponse(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    // Login gagal / token Google tidak valid -> 401 (bukan 500 atau 403).
    @ExceptionHandler(BadCredentialsException.class)
    public ResponseEntity<Map<String, Object>> handleBadCredentials(BadCredentialsException ex) {
        return buildResponse(HttpStatus.UNAUTHORIZED, ex.getMessage());
    }

    // Akun nonaktif (isActive = false) -> 403 dengan pesan ramah Indonesia.
    @ExceptionHandler(DisabledException.class)
    public ResponseEntity<Map<String, Object>> handleDisabledAccount(DisabledException ex) {
        return buildResponse(HttpStatus.FORBIDDEN,
                "Akun Anda sedang nonaktif. Silakan hubungi admin Lezzat Frozen Food untuk bantuan lebih lanjut.");
    }

    // Validasi argumen bisnis (mis. tipeAkun tidak valid, produk nonaktif) -> 400.
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleIllegalArgument(IllegalArgumentException ex) {
        String pesan = (ex.getMessage() != null && !ex.getMessage().isBlank())
                ? ex.getMessage()
                : "Permintaan tidak valid.";
        return buildResponse(HttpStatus.BAD_REQUEST, pesan);
    }

    // Konflik status bisnis (mis. transisi status final, batch dipakai order) -> 409.
    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, Object>> handleIllegalState(IllegalStateException ex) {
        String pesan = (ex.getMessage() != null && !ex.getMessage().isBlank())
                ? ex.getMessage()
                : "Permintaan tidak dapat diproses pada kondisi data saat ini.";
        return buildResponse(HttpStatus.CONFLICT, pesan);
    }

    @ExceptionHandler(DeliveryRadiusExceededException.class)
    public ResponseEntity<Map<String, Object>> handleRadiusExceeded(DeliveryRadiusExceededException ex) {
        return buildResponse(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(InvalidDeliveryStatusException.class)
    public ResponseEntity<Map<String, Object>> handleInvalidDeliveryStatus(InvalidDeliveryStatusException ex) {
        return buildResponse(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(InvalidDeliveryRouteException.class)
    public ResponseEntity<Map<String, Object>> handleInvalidDeliveryRoute(InvalidDeliveryRouteException ex) {
        return buildResponse(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(InvalidReportRangeException.class)
    public ResponseEntity<Map<String, Object>> handleInvalidReportRange(InvalidReportRangeException ex) {
        return buildResponse(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(InvalidTripTransitionException.class)
    public ResponseEntity<Map<String, Object>> handleInvalidTripTransition(InvalidTripTransitionException ex) {
        return buildResponse(HttpStatus.CONFLICT, ex.getMessage());
    }

    @ExceptionHandler({PessimisticLockingFailureException.class, ObjectOptimisticLockingFailureException.class})
    public ResponseEntity<Map<String, Object>> handleLockConflict(RuntimeException ex) {
        return buildResponse(HttpStatus.CONFLICT,
                "Perencanaan pengiriman sedang diproses oleh admin lain, silakan coba kembali beberapa saat lagi");
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> handleAccessDenied(AccessDeniedException ex) {
        String pesan = (ex.getMessage() != null && !ex.getMessage().isBlank())
                ? ex.getMessage()
                : "Anda tidak memiliki izin untuk mengakses data ini";
        return buildResponse(HttpStatus.FORBIDDEN, pesan);
    }

    @ExceptionHandler(DuplicateDeliveryException.class)
    public ResponseEntity<Map<String, Object>> handleDuplicateDelivery(DuplicateDeliveryException ex) {
        return buildResponse(HttpStatus.CONFLICT, ex.getMessage());
    }

    @ExceptionHandler(InsufficientStockException.class)
    public ResponseEntity<Map<String, Object>> handleInsufficientStock(InsufficientStockException ex) {
        return buildResponse(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    // 1 order hanya boleh 1 payment (UNIQUE id_order).
    @ExceptionHandler(DuplicatePaymentException.class)
    public ResponseEntity<Map<String, Object>> handleDuplicatePayment(DuplicatePaymentException ex) {
        return buildResponse(HttpStatus.CONFLICT, ex.getMessage());
    }

    // Pelanggaran constraint database (UNIQUE/FK/CHECK/NOT NULL). Pesan SQL
    // sengaja TIDAK dikirim ke klien supaya struktur database tidak bocor;
    // detail lengkap tetap tercatat di log server.
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Map<String, Object>> handleDataIntegrity(DataIntegrityViolationException ex) {
        return buildResponse(HttpStatus.CONFLICT,
                "Data tidak dapat diproses karena melanggar aturan data (mis. data ganda atau relasi tidak valid)");
    }

    // JSON rusak atau tipe salah, mis. idUser bukan UUID.
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleUnreadable(HttpMessageNotReadableException ex) {
        return buildResponse(HttpStatus.BAD_REQUEST,
                "Format request tidak valid (cek JSON dan tipe data, mis. UUID)");
    }

    // Parameter URL salah tipe, mis. /api/deliveries/abc padahal harus UUID.
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
        return buildResponse(HttpStatus.BAD_REQUEST,
                "Parameter '" + ex.getName() + "' bernilai tidak valid");
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(MethodArgumentNotValidException ex) {
        Map<String, String> errors = new HashMap<>();
        for (FieldError error : ex.getBindingResult().getFieldErrors()) {
            errors.put(error.getField(), error.getDefaultMessage());
        }
        Map<String, Object> body = new HashMap<>();
        body.put("timestamp", LocalDateTime.now());
        body.put("status", HttpStatus.BAD_REQUEST.value());
        body.put("errors", errors);
        return ResponseEntity.badRequest().body(body);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> handleResponseStatus(ResponseStatusException ex) {
        HttpStatus status = HttpStatus.resolve(ex.getStatusCode().value());
        if (status == null) {
            status = HttpStatus.INTERNAL_SERVER_ERROR;
        }
        String pesan = (ex.getReason() != null && !ex.getReason().isBlank())
                ? ex.getReason()
                : status.getReasonPhrase();
        return buildResponse(status, pesan);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleUnexpected(Exception ex) {
        log.error("Terjadi kesalahan tak terduga pada server", ex);
        return buildResponse(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "Terjadi kesalahan internal pada server. Silakan coba kembali beberapa saat lagi."
        );
    }

    private ResponseEntity<Map<String, Object>> buildResponse(HttpStatus status, String message) {
        Map<String, Object> body = new HashMap<>();
        body.put("timestamp", LocalDateTime.now());
        body.put("status", status.value());
        body.put("message", message);
        return ResponseEntity.status(status).body(body);
    }
}