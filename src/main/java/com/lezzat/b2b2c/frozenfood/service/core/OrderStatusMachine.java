package com.lezzat.b2b2c.frozenfood.service.core;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * State machine status pesanan (Order).
 *
 * MENUNGGU_PEMBAYARAN -> DIBAYAR | DIPROSES | DIBATALKAN
 * DIBAYAR             -> DIPROSES | DIKIRIM | SELESAI | DIBATALKAN
 * DIPROSES            -> DIKIRIM | SELESAI | DIBATALKAN
 * DIKIRIM             -> SELESAI | DIBATALKAN
 * SELESAI, DIBATALKAN -> (status final, tidak dapat diubah ke status lain)
 */
public final class OrderStatusMachine {

    public static final String MENUNGGU_PEMBAYARAN = "MENUNGGU_PEMBAYARAN";
    public static final String DIBAYAR = "DIBAYAR";
    public static final String DIPROSES = "DIPROSES";
    public static final String DIKIRIM = "DIKIRIM";
    public static final String SELESAI = "SELESAI";
    public static final String DIBATALKAN = "DIBATALKAN";

    private static final Map<String, Set<String>> TRANSISI = Map.of(
            MENUNGGU_PEMBAYARAN, Set.of(DIBAYAR, DIPROSES, DIBATALKAN),
            DIBAYAR, Set.of(DIPROSES, DIKIRIM, SELESAI, DIBATALKAN),
            DIPROSES, Set.of(DIKIRIM, SELESAI, DIBATALKAN),
            DIKIRIM, Set.of(SELESAI, DIBATALKAN),
            SELESAI, Set.of(),
            DIBATALKAN, Set.of()
    );

    private OrderStatusMachine() {
    }

    public static String normalisasi(String status) {
        if (status == null || status.isBlank()) {
            throw new IllegalArgumentException("Status pesanan wajib diisi.");
        }
        String normalized = status.trim().toUpperCase(Locale.ROOT);
        if (!TRANSISI.containsKey(normalized)) {
            throw new IllegalArgumentException(
                    "Status pesanan '" + status + "' tidak dikenal. Status valid: " + semuaStatus());
        }
        return normalized;
    }

    public static Set<String> semuaStatus() {
        return new TreeSet<>(TRANSISI.keySet());
    }

    public static boolean isFinal(String status) {
        if (status == null) {
            return false;
        }
        Set<String> allowed = TRANSISI.get(status.trim().toUpperCase(Locale.ROOT));
        return allowed != null && allowed.isEmpty();
    }

    /**
     * Memvalidasi transisi status pesanan.
     *
     * @return {@code true} bila status benar-benar berubah, {@code false} bila idempoten (status sama).
     * @throws IllegalArgumentException bila status target tidak dikenal / kosong.
     * @throws IllegalStateException    bila transisi mundur atau dari status final ditolak.
     */
    public static boolean validasiTransisi(String dariRaw, String keRaw) {
        String target = normalisasi(keRaw);
        String dari = dariRaw != null ? dariRaw.trim().toUpperCase(Locale.ROOT) : "";

        if (!TRANSISI.containsKey(dari)) {
            throw new IllegalStateException(
                    "Status pesanan saat ini '" + dariRaw + "' tidak valid untuk dipindahkan ke " + target);
        }
        if (dari.equals(target)) {
            return false;
        }

        Set<String> diizinkan = TRANSISI.get(dari);
        if (diizinkan.isEmpty()) {
            throw new IllegalStateException(
                    "Pesanan dengan status final '" + dari + "' tidak dapat diubah ke '" + target + "'.");
        }
        if (!diizinkan.contains(target)) {
            throw new IllegalStateException(
                    "Transisi status pesanan " + dari + " -> " + target + " tidak diizinkan. "
                            + "Dari " + dari + " hanya boleh ke: " + new TreeSet<>(diizinkan));
        }
        return true;
    }
}
