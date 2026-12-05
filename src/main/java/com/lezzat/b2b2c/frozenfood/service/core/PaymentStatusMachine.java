package com.lezzat.b2b2c.frozenfood.service.core;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * State machine status pembayaran (Payment).
 *
 * PENDING              -> LUNAS | EXPIRED | GAGAL
 * LUNAS, EXPIRED, GAGAL -> (status final, tidak dapat diubah ke status lain)
 */
public final class PaymentStatusMachine {

    public static final String PENDING = "PENDING";
    public static final String LUNAS = "LUNAS";
    public static final String EXPIRED = "EXPIRED";
    public static final String GAGAL = "GAGAL";

    private static final Map<String, Set<String>> TRANSISI = Map.of(
            PENDING, Set.of(LUNAS, EXPIRED, GAGAL),
            LUNAS, Set.of(),
            EXPIRED, Set.of(),
            GAGAL, Set.of()
    );

    private PaymentStatusMachine() {
    }

    public static String normalisasi(String status) {
        if (status == null || status.isBlank()) {
            throw new IllegalArgumentException("Status pembayaran wajib diisi.");
        }
        String normalized = status.trim().toUpperCase(Locale.ROOT);
        if (!TRANSISI.containsKey(normalized)) {
            throw new IllegalArgumentException(
                    "Status pembayaran '" + status + "' tidak dikenal. Status valid: " + semuaStatus());
        }
        return normalized;
    }

    public static Set<String> semuaStatus() {
        return new TreeSet<>(TRANSISI.keySet());
    }

    public static boolean isFailureOrExpired(String status) {
        if (status == null) {
            return false;
        }
        String normalized = status.trim().toUpperCase(Locale.ROOT);
        return EXPIRED.equals(normalized) || GAGAL.equals(normalized);
    }

    /**
     * Memvalidasi transisi status pembayaran.
     *
     * @return {@code true} bila status benar-benar berubah, {@code false} bila idempoten (status sama).
     * @throws IllegalArgumentException bila status target tidak dikenal / kosong.
     * @throws IllegalStateException    bila mencoba menimpa status final (LUNAS/EXPIRED/GAGAL).
     */
    public static boolean validasiTransisi(String dariRaw, String keRaw) {
        String target = normalisasi(keRaw);
        String dari = dariRaw != null ? dariRaw.trim().toUpperCase(Locale.ROOT) : "";

        if (!TRANSISI.containsKey(dari)) {
            throw new IllegalStateException(
                    "Status pembayaran saat ini '" + dariRaw + "' tidak valid untuk dipindahkan ke " + target);
        }
        if (dari.equals(target)) {
            return false;
        }

        Set<String> diizinkan = TRANSISI.get(dari);
        if (diizinkan.isEmpty()) {
            throw new IllegalStateException(
                    "Pembayaran dengan status final '" + dari + "' tidak dapat diubah ke '" + target + "'.");
        }
        if (!diizinkan.contains(target)) {
            throw new IllegalStateException(
                    "Transisi status pembayaran " + dari + " -> " + target + " tidak diizinkan.");
        }
        return true;
    }
}
