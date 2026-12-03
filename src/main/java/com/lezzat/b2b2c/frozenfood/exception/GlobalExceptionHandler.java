package com.lezzat.b2b2c.frozenfood.exception;

import jakarta.persistence.EntityNotFoundException;
import lombok.extern.slf4j.Slf4j;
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
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final String GENERIC_SERVER_ERROR_MESSAGE =
            "Terjadi kesalahan pada server. Silakan coba lagi beberapa saat.";
    private static final String MAX_UPLOAD_SIZE_MESSAGE =
            "Ukuran file terlalu besar. Maksimal ukuran file yang diizinkan adalah 2 MB.";

    @ExceptionHandler(EntityNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleNotFound(EntityNotFoundException ex) {
        return buildResponse(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Map<String, Object>> handleNoResourceFound(NoResourceFoundException ex) {
        return buildResponse(HttpStatus.NOT_FOUND, "Sumber daya yang diminta tidak ditemukan.");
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

    // Validasi argumen bisnis (mis. tipeAkun tidak valid, produk nonaktif, file invalid) -> 400.
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleIllegalArgument(IllegalArgumentException ex) {
        String pesan = (ex.getMessage() != null && !ex.getMessage().isBlank())
                ? ex.getMessage()
                : "Permintaan tidak valid.";
        return buildResponse(HttpStatus.BAD_REQUEST, pesan);
    }

    // Konflik status bisnis (mis. transisi status final, batch dipakai order, duplikat email/produk) -> 409.
    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, Object>> handleIllegalState(IllegalStateException ex) {
        String pesan = (ex.getMessage() != null && !ex.getMessage().isBlank())
                ? ex.getMessage()
                : "Permintaan tidak dapat diproses pada kondisi data saat ini.";
        return buildResponse(HttpStatus.CONFLICT, pesan);
    }

    // Batas ukuran file unggahan terlampaui -> 413 Payload Too Large.
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, Object>> handleMaxUploadSize(MaxUploadSizeExceededException ex) {
        return buildResponse(HttpStatus.valueOf(413), MAX_UPLOAD_SIZE_MESSAGE);
    }

    @ExceptionHandler(MultipartException.class)
    public ResponseEntity<Map<String, Object>> handleMultipartException(MultipartException ex) {
        Throwable cause = ex.getCause();
        while (cause != null) {
            if (cause instanceof MaxUploadSizeExceededException) {
                return buildResponse(HttpStatus.valueOf(413), MAX_UPLOAD_SIZE_MESSAGE);
            }
            cause = cause.getCause();
        }
        return buildResponse(HttpStatus.BAD_REQUEST,
                "Gagal memproses berkas unggahan. Pastikan format file dan permintaan valid.");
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
        log.warn("Pelanggaran integritas data database", ex);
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

    @ExceptionHandler({MissingServletRequestParameterException.class, MissingServletRequestPartException.class})
    public ResponseEntity<Map<String, Object>> handleMissingParamOrPart(Exception ex) {
        return buildResponse(HttpStatus.BAD_REQUEST,
                "Parameter atau berkas permintaan yang wajib tidak lengkap.");
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex) {
        return buildResponse(HttpStatus.METHOD_NOT_ALLOWED,
                "Metode HTTP tidak didukung untuk endpoint ini.");
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> handleMediaTypeNotSupported(HttpMediaTypeNotSupportedException ex) {
        return buildResponse(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                "Tipe konten permintaan tidak didukung.");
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
                : (status.is5xxServerError() ? GENERIC_SERVER_ERROR_MESSAGE : status.getReasonPhrase());
        return buildResponse(status, pesan);
    }

    // Catch-all 500: catat detail di SLF4J logger, JANGAN bocorkan stacktrace/path/pesan internal ke client.
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleUnexpected(Exception ex) {
        log.error("Terjadi kesalahan tak terduga pada server", ex);
        return buildResponse(HttpStatus.INTERNAL_SERVER_ERROR, GENERIC_SERVER_ERROR_MESSAGE);
    }

    private ResponseEntity<Map<String, Object>> buildResponse(HttpStatus status, String message) {
        Map<String, Object> body = new HashMap<>();
        body.put("timestamp", LocalDateTime.now());
        body.put("status", status.value());
        body.put("message", message);
        return ResponseEntity.status(status).body(body);
    }
}
