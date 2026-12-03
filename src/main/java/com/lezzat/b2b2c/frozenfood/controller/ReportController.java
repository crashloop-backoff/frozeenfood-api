package com.lezzat.b2b2c.frozenfood.controller;

import com.lezzat.b2b2c.frozenfood.dto.response.LaporanPenjualanResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.OmzetHarianResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.ReportResponse;
import com.lezzat.b2b2c.frozenfood.service.ReportService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/reports")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class ReportController {

    private final ReportService reportService;

    // UC-32: Laporan Keuangan (omzet & laba kotor, berbasis Payment LUNAS).
    // Contoh panggilan: GET /api/reports/omzet?mulai=2026-09-01&akhir=2026-09-30
    @GetMapping("/omzet")
    public ResponseEntity<ReportResponse> getLaporanOmzet(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate mulai,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate akhir) {
        return ResponseEntity.ok(reportService.getLaporanOmzet(mulai, akhir));
    }

    // UC-31: Laporan Penjualan (volume pesanan, unit terjual, dan laba/margin produk terlaris).
    // Contoh panggilan: GET /api/reports/penjualan?mulai=2026-09-01&akhir=2026-09-30
    @GetMapping("/penjualan")
    public ResponseEntity<LaporanPenjualanResponse> getLaporanPenjualan(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate mulai,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate akhir) {
        return ResponseEntity.ok(reportService.getLaporanPenjualan(mulai, akhir));
    }

    // Rincian tren omzet & laba kotor harian berbasis Payment LUNAS, batas hari zona Asia/Jakarta (khusus ADMIN).
    // Contoh panggilan: GET /api/reports/omzet-harian?dari=2026-11-01&sampai=2026-11-28
    @GetMapping("/omzet-harian")
    public ResponseEntity<OmzetHarianResponse> getOmzetHarian(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dari,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate sampai) {
        return ResponseEntity.ok(reportService.getOmzetHarian(dari, sampai));
    }
}
