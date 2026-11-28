package com.lezzat.b2b2c.frozenfood.controller;

import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryMetricsResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.EtaCalibrationResponse;
import com.lezzat.b2b2c.frozenfood.service.DeliveryMetricsService;
import com.lezzat.b2b2c.frozenfood.service.EtaCalibrationService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/deliveries")
@RequiredArgsConstructor
public class DeliveryAnalyticsController {

    private final EtaCalibrationService etaCalibrationService;
    private final DeliveryMetricsService deliveryMetricsService;

    /** Daftar faktor kalibrasi ETA per bucket jam (khusus ADMIN). */
    @GetMapping("/kalibrasi")
    public ResponseEntity<List<EtaCalibrationResponse>> getKalibrasi() {
        return ResponseEntity.ok(etaCalibrationService.daftarKalibrasi());
    }

    /** Hitung ulang penuh seluruh bucket kalibrasi ETA dari eta_log (khusus ADMIN). */
    @PostMapping("/kalibrasi/hitung-ulang")
    public ResponseEntity<List<EtaCalibrationResponse>> hitungUlangKalibrasi() {
        return ResponseEntity.ok(etaCalibrationService.hitungUlangSemua());
    }

    /** Metrik evaluasi kinerja pengiriman Smart Delivery (khusus ADMIN). */
    @GetMapping("/metrik")
    public ResponseEntity<DeliveryMetricsResponse> getMetrik(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dari,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate sampai
    ) {
        return ResponseEntity.ok(deliveryMetricsService.getMetrik(dari, sampai));
    }
}
