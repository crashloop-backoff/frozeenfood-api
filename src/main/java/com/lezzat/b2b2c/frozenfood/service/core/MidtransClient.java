package com.lezzat.b2b2c.frozenfood.service.core;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Klien resmi server-to-server Midtrans (Snap API, Transaction Status API, dan verifikasi signature SHA-512).
 * Seluruh kredensial dibaca dari environment variable MIDTRANS_SERVER_KEY — tidak pernah hardcoded.
 */
@Slf4j
@Component
public class MidtransClient {

    private static final String SANDBOX_SNAP_URL = "https://app.sandbox.midtrans.com/snap/v1/transactions";
    private static final String PRODUCTION_SNAP_URL = "https://app.midtrans.com/snap/v1/transactions";
    private static final String SANDBOX_API_BASE_URL = "https://api.sandbox.midtrans.com";
    private static final String PRODUCTION_API_BASE_URL = "https://api.midtrans.com";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final String serverKey;
    private final boolean production;
    private final String snapUrl;
    private final String apiBaseUrl;
    private final Duration timeout;
    private final HttpClient httpClient;

    public record SnapTransactionResult(String token, String redirectUrl) {}

    public record MidtransTransactionStatus(
            String statusCode,
            String orderId,
            String transactionStatus,
            String fraudStatus,
            String grossAmount,
            String statusMessage
    ) {}

    @Autowired
    public MidtransClient(
            @Value("${app.midtrans.server-key:}") String serverKey,
            @Value("${app.midtrans.is-production:false}") boolean production,
            @Value("${app.midtrans.snap-url:}") String snapUrl,
            @Value("${app.midtrans.api-base-url:}") String apiBaseUrl,
            @Value("${app.midtrans.timeout-ms:10000}") long timeoutMs) {
        this.serverKey = serverKey != null ? serverKey.trim() : "";
        this.production = production;
        this.snapUrl = (snapUrl != null && !snapUrl.isBlank())
                ? snapUrl.trim()
                : (production ? PRODUCTION_SNAP_URL : SANDBOX_SNAP_URL);
        this.apiBaseUrl = trimTrailingSlash((apiBaseUrl != null && !apiBaseUrl.isBlank())
                ? apiBaseUrl.trim()
                : (production ? PRODUCTION_API_BASE_URL : SANDBOX_API_BASE_URL));
        long clampedTimeoutMs = Math.max(1000L, Math.min(timeoutMs, 30000L));
        this.timeout = Duration.ofMillis(clampedTimeoutMs);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(this.timeout)
                .build();
    }

    public boolean isConfigured() {
        return !serverKey.isBlank() && !serverKey.contains("GANTI_DENGAN");
    }

    public boolean isProduction() {
        return production;
    }

    /**
     * Membuat Snap token di Midtrans menggunakan nominal langsung dari database backend.
     */
    public SnapTransactionResult createSnapTransaction(
            String midtransOrderId,
            BigDecimal grossAmount,
            String metodePay,
            String customerName,
            String customerEmail) {
        assertConfigured();

        long roundedGrossAmount = grossAmount.setScale(0, RoundingMode.HALF_UP).longValueExact();
        if (roundedGrossAmount <= 0) {
            throw new IllegalArgumentException("Nominal pembayaran harus lebih besar dari 0.");
        }

        List<String> enabledPayments = "TRANSFER".equalsIgnoreCase(metodePay)
                ? List.of("bca_va", "bni_va", "bri_va", "echannel", "permata_va", "other_va")
                : List.of("other_qris", "gopay", "shopeepay");

        Map<String, Object> transactionDetails = new LinkedHashMap<>();
        transactionDetails.put("order_id", midtransOrderId);
        transactionDetails.put("gross_amount", roundedGrossAmount);

        Map<String, Object> customerDetails = new LinkedHashMap<>();
        customerDetails.put("first_name",
                (customerName != null && !customerName.isBlank()) ? customerName.trim() : "Pelanggan Lezzat");
        customerDetails.put("email",
                (customerEmail != null && !customerEmail.isBlank()) ? customerEmail.trim() : "customer@lezzat.id");

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("transaction_details", transactionDetails);
        payload.put("enabled_payments", enabledPayments);
        payload.put("customer_details", customerDetails);

        try {
            String jsonBody = OBJECT_MAPPER.writeValueAsString(payload);
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(snapUrl))
                    .timeout(timeout)
                    .header("Accept", "application/json")
                    .header("Content-Type", "application/json")
                    .header("Authorization", buildBasicAuthHeader())
                    .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JsonNode root = parseJsonQuietly(response.body());

            String token = root != null ? root.path("token").asText("") : "";
            String redirectUrl = root != null ? root.path("redirect_url").asText("") : "";

            if (response.statusCode() < 200 || response.statusCode() >= 300 || token.isBlank()) {
                log.warn("[MIDTRANS] Gagal membuat Snap token (orderId={}, status={})",
                        midtransOrderId, response.statusCode());
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY,
                        "Gagal memulai sesi pembayaran online di Midtrans. Silakan coba beberapa saat lagi."
                );
            }

            return new SnapTransactionResult(token, redirectUrl);
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.error("[MIDTRANS] Permintaan Snap token terinterupsi untuk orderId={}", midtransOrderId, ex);
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Koneksi ke layanan pembayaran terputus. Silakan coba lagi."
            );
        } catch (Exception ex) {
            log.error("[MIDTRANS] Error menghubungi Midtrans Snap API untuk orderId={}", midtransOrderId, ex);
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Tidak dapat terhubung ke layanan pembayaran online. Silakan coba beberapa saat lagi."
            );
        }
    }

    /**
     * Memeriksa status transaksi aktual langsung ke Midtrans Status API (GET /v2/{orderId}/status).
     */
    public MidtransTransactionStatus getTransactionStatus(String midtransOrderId) {
        assertConfigured();

        String encodedOrderId = URLEncoder.encode(midtransOrderId, StandardCharsets.UTF_8);
        String url = apiBaseUrl + "/v2/" + encodedOrderId + "/status";

        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(timeout)
                    .header("Accept", "application/json")
                    .header("Authorization", buildBasicAuthHeader())
                    .GET()
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JsonNode root = parseJsonQuietly(response.body());

            if (response.statusCode() == 404 || (root != null && "404".equals(root.path("status_code").asText("")))) {
                return new MidtransTransactionStatus(
                        "404",
                        midtransOrderId,
                        "pending",
                        null,
                        null,
                        "Transaksi belum dipilih atau belum tercatat di Midtrans"
                );
            }

            if (response.statusCode() < 200 || response.statusCode() >= 300 || root == null) {
                log.warn("[MIDTRANS] Gagal mengambil status transaksi (orderId={}, httpStatus={})",
                        midtransOrderId, response.statusCode());
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY,
                        "Gagal memverifikasi status pembayaran ke Midtrans. Silakan coba beberapa saat lagi."
                );
            }

            String statusCode = root.path("status_code").asText("");
            String orderId = root.path("order_id").asText("");
            String transactionStatus = root.path("transaction_status").asText("");
            String fraudStatus = root.path("fraud_status").asText("");
            String grossAmount = root.path("gross_amount").asText("");
            String statusMessage = root.path("status_message").asText("");

            if ("404".equals(statusCode)) {
                return new MidtransTransactionStatus("404", midtransOrderId, "pending", null, null, statusMessage);
            }
            if (transactionStatus.isBlank()) {
                log.warn("[MIDTRANS] Respons status Midtrans tidak memiliki transaction_status (orderId={}, statusCode={})",
                        midtransOrderId, statusCode);
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY,
                        "Respons status pembayaran dari Midtrans tidak lengkap. Silakan coba lagi."
                );
            }

            return new MidtransTransactionStatus(
                    statusCode,
                    orderId,
                    transactionStatus,
                    fraudStatus.isBlank() ? null : fraudStatus,
                    grossAmount.isBlank() ? null : grossAmount,
                    statusMessage
            );
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.error("[MIDTRANS] Permintaan status terinterupsi untuk orderId={}", midtransOrderId, ex);
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Koneksi verifikasi pembayaran terputus. Silakan coba lagi."
            );
        } catch (Exception ex) {
            log.error("[MIDTRANS] Error menghubungi Midtrans Status API untuk orderId={}", midtransOrderId, ex);
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Gagal menghubungi layanan verifikasi pembayaran Midtrans. Silakan coba beberapa saat lagi."
            );
        }
    }

    /**
     * Memverifikasi signature_key Midtrans SHA-512 secara constant-time (MessageDigest.isEqual).
     * Rumus resmi Midtrans: SHA512(order_id + status_code + gross_amount + server_key).
     */
    public boolean verifyWebhookSignature(
            String orderId,
            String statusCode,
            String grossAmount,
            String signatureKey) {
        if (!isConfigured()) {
            log.warn("[MIDTRANS] Webhook ditolak karena MIDTRANS_SERVER_KEY belum dikonfigurasi.");
            return false;
        }
        if (orderId == null || orderId.isBlank()
                || statusCode == null || statusCode.isBlank()
                || grossAmount == null || grossAmount.isBlank()
                || signatureKey == null || signatureKey.isBlank()) {
            return false;
        }

        String expectedHex = computeSignatureHex(orderId, statusCode, grossAmount, serverKey);
        byte[] expectedBytes = expectedHex.getBytes(StandardCharsets.UTF_8);
        byte[] providedBytes = signatureKey.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expectedBytes, providedBytes);
    }

    public static String computeSignatureHex(
            String orderId,
            String statusCode,
            String grossAmount,
            String serverKey) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-512");
            String raw = orderId + statusCode + grossAmount + serverKey;
            byte[] hashed = digest.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hashed.length * 2);
            for (byte b : hashed) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("Algoritma SHA-512 tidak tersedia di JVM.", ex);
        }
    }

    private void assertConfigured() {
        if (!isConfigured()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Layanan pembayaran online belum dikonfigurasi di server. Hubungi admin untuk bantuan."
            );
        }
    }

    private String buildBasicAuthHeader() {
        String credentials = serverKey + ":";
        return "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
    }

    private JsonNode parseJsonQuietly(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return OBJECT_MAPPER.readTree(body);
        } catch (Exception ex) {
            return null;
        }
    }

    private static String trimTrailingSlash(String url) {
        if (url == null) {
            return "";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
