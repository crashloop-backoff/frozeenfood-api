package com.lezzat.b2b2c.frozenfood.service.core;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Helper keamanan unggahan gambar (T-02):
 * 1. Memvalidasi ukuran maksimum (2 MB) dan menolak MIME berbahaya (SVG, HTML, XML, skrip).
 * 2. Memvalidasi isi biner asli (magic bytes + ImageIO.read untuk JPEG/PNG, serta header bitstream untuk WEBP).
 * 3. Menggunakan nama file murni UUID + ekstensi aman (mengabaikan originalFilename klien sepenuhnya).
 * 4. Memastikan path tujuan berada di dalam uploadRoot yang telah dinormalisasi (anti path traversal).
 */
@Slf4j
public final class ImageUploadHelper {

    public static final long MAX_IMAGE_SIZE_BYTES = 2L * 1024L * 1024L; // 2 MB

    private static final Set<String> ALLOWED_MIME_TYPES = Set.of(
            "image/jpeg",
            "image/jpg",
            "image/pjpeg",
            "image/png",
            "image/webp"
    );

    private static final byte[] PNG_SIGNATURE = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    };

    private ImageUploadHelper() {
    }

    /**
     * Memvalidasi dan menyimpan gambar raster (JPEG, PNG, WEBP) ke direktori unggahan yang ditentukan.
     *
     * @param file      berkas unggahan multipart
     * @param uploadDir direktori relatif target, mis. "uploads/profiles/" atau "uploads/products/"
     * @return path publik tersimpan, mis. "/uploads/profiles/<uuid>.png"
     */
    public static String saveValidatedImage(MultipartFile file, String uploadDir) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("File gambar tidak boleh kosong.");
        }
        if (file.getSize() > MAX_IMAGE_SIZE_BYTES) {
            throw new IllegalArgumentException("Ukuran file gambar maksimal 2 MB.");
        }

        validateDeclaredContentType(file.getContentType());

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            log.error("Gagal membaca stream file unggahan", ex);
            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "Gagal membaca berkas unggahan. Silakan coba lagi."
            );
        }

        if (bytes.length == 0) {
            throw new IllegalArgumentException("File gambar tidak boleh kosong.");
        }
        if (bytes.length > MAX_IMAGE_SIZE_BYTES) {
            throw new IllegalArgumentException("Ukuran file gambar maksimal 2 MB.");
        }

        String safeExt = detectAndValidateBinaryImageFormat(bytes);

        String normalizedDir = normalizeRelativeDir(uploadDir);
        Path uploadRoot = Paths.get(normalizedDir).toAbsolutePath().normalize();
        String fileName = UUID.randomUUID() + safeExt;
        Path target = uploadRoot.resolve(fileName).normalize();

        if (!target.startsWith(uploadRoot)) {
            throw new IllegalArgumentException("Path tujuan penyimpanan file tidak valid.");
        }

        try {
            Files.createDirectories(uploadRoot);
            Files.write(target, bytes);
            return "/" + normalizedDir + fileName;
        } catch (IOException ex) {
            log.error("Gagal menyimpan file gambar ke direktori unggahan {}", normalizedDir, ex);
            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "Gagal menyimpan file gambar. Silakan coba lagi beberapa saat."
            );
        }
    }

    static String detectAndValidateBinaryImageFormat(byte[] bytes) {
        if (bytes == null || bytes.length < 12) {
            throw new IllegalArgumentException(
                    "File bukan gambar valid. Hanya format JPEG, PNG, dan WEBP yang diizinkan.");
        }

        if (looksLikeMarkupOrScript(bytes)) {
            throw new IllegalArgumentException(
                    "Format SVG, HTML, atau teks tidak diperbolehkan. Unggah gambar JPEG, PNG, atau WEBP.");
        }

        if (isJpegMagic(bytes)) {
            verifyImageIoDecodable(bytes, "jpeg");
            return ".jpg";
        }
        if (isPngMagic(bytes)) {
            verifyImageIoDecodable(bytes, "png");
            return ".png";
        }
        if (isValidWebp(bytes)) {
            return ".webp";
        }

        throw new IllegalArgumentException(
                "Format gambar tidak didukung atau rusak. Hanya file JPEG, PNG, dan WEBP yang diizinkan.");
    }

    private static void validateDeclaredContentType(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            return; // Magic bytes + ImageIO tetap menjadi validasi wajib.
        }
        String normalized = contentType.split(";")[0].trim().toLowerCase(Locale.ROOT);
        if (normalized.contains("svg")
                || normalized.contains("html")
                || normalized.contains("xml")
                || normalized.contains("javascript")) {
            throw new IllegalArgumentException(
                    "Format SVG, HTML, atau skrip tidak diperbolehkan. Hanya JPEG, PNG, dan WEBP yang diizinkan.");
        }
        if (!ALLOWED_MIME_TYPES.contains(normalized)) {
            throw new IllegalArgumentException(
                    "Tipe file harus berupa gambar JPEG, PNG, atau WEBP.");
        }
    }

    private static boolean looksLikeMarkupOrScript(byte[] bytes) {
        int inspectLen = Math.min(bytes.length, 256);
        String prefix = new String(bytes, 0, inspectLen, StandardCharsets.UTF_8)
                .trim()
                .toLowerCase(Locale.ROOT);
        return prefix.startsWith("<svg")
                || prefix.startsWith("<?xml")
                || prefix.startsWith("<!doctype")
                || prefix.startsWith("<html")
                || prefix.startsWith("<script")
                || prefix.contains("<svg")
                || prefix.contains("<script");
    }

    private static boolean isJpegMagic(byte[] bytes) {
        return bytes.length >= 3
                && bytes[0] == (byte) 0xFF
                && bytes[1] == (byte) 0xD8
                && bytes[2] == (byte) 0xFF;
    }

    private static boolean isPngMagic(byte[] bytes) {
        if (bytes.length < PNG_SIGNATURE.length) {
            return false;
        }
        for (int i = 0; i < PNG_SIGNATURE.length; i++) {
            if (bytes[i] != PNG_SIGNATURE[i]) {
                return false;
            }
        }
        return true;
    }

    /**
     * Memvalidasi struktur biner RIFF/WEBP (VP8, VP8L, VP8X) karena JDK standar tidak menyertakan plugin ImageIO WEBP.
     */
    private static boolean isValidWebp(byte[] bytes) {
        if (bytes.length < 21) {
            return false;
        }
        boolean riff = bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F';
        boolean webp = bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P';
        if (!riff || !webp) {
            return false;
        }

        // Validasi ukuran RIFF little-endian tidak melampaui panjang file
        long riffSize = ((bytes[4] & 0xFFL))
                | ((bytes[5] & 0xFFL) << 8)
                | ((bytes[6] & 0xFFL) << 16)
                | ((bytes[7] & 0xFFL) << 24);
        if (riffSize < 12 || riffSize > bytes.length - 8L) {
            return false;
        }

        String chunkFourCC = new String(bytes, 12, 4, StandardCharsets.US_ASCII);
        return switch (chunkFourCC) {
            case "VP8 " -> bytes.length >= 26
                    && bytes[23] == (byte) 0x9D
                    && bytes[24] == (byte) 0x01
                    && bytes[25] == (byte) 0x2A;
            case "VP8L" -> bytes.length >= 25 && bytes[20] == (byte) 0x2F;
            case "VP8X" -> bytes.length >= 30;
            default -> false;
        };
    }

    private static void verifyImageIoDecodable(byte[] bytes, String expectedFormat) {
        try (ImageInputStream iis = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (iis == null) {
                throw new IllegalArgumentException("File gambar tidak dapat dibaca atau rusak.");
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (!readers.hasNext()) {
                throw new IllegalArgumentException(
                        "File bukan gambar JPEG atau PNG yang valid.");
            }
            ImageReader reader = readers.next();
            try {
                String actualFormat = reader.getFormatName().toLowerCase(Locale.ROOT);
                if (!actualFormat.contains(expectedFormat)) {
                    throw new IllegalArgumentException(
                            "Isi biner gambar tidak cocok dengan format yang diizinkan (JPEG, PNG, WEBP).");
                }
            } finally {
                reader.dispose();
            }

            BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(bytes));
            if (decoded == null || decoded.getWidth() <= 0 || decoded.getHeight() <= 0) {
                throw new IllegalArgumentException(
                        "File gambar rusak atau tidak memiliki dimensi gambar yang valid.");
            }
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalArgumentException(
                    "File bukan gambar valid (JPEG, PNG, atau WEBP).");
        }
    }

    private static String normalizeRelativeDir(String dir) {
        String cleaned = dir == null ? "uploads/" : dir.replace("\\", "/").trim();
        while (cleaned.startsWith("/")) {
            cleaned = cleaned.substring(1);
        }
        if (!cleaned.endsWith("/")) {
            cleaned = cleaned + "/";
        }
        return cleaned;
    }
}
