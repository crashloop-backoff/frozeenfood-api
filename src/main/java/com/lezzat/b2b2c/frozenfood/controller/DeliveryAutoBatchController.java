package com.lezzat.b2b2c.frozenfood.controller;

import com.lezzat.b2b2c.frozenfood.dto.response.AutoBatchResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.DeliverySlotResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.SetujuiSemuaResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.SimulasiBatasRantaiDinginResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.TripResponse;
import com.lezzat.b2b2c.frozenfood.service.AutoBatchService;
import com.lezzat.b2b2c.frozenfood.service.DeliverySlotService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/deliveries")
@RequiredArgsConstructor
public class DeliveryAutoBatchController {

    private final AutoBatchService autoBatchService;
    private final DeliverySlotService deliverySlotService;

    /** Menyusun dan menyimpan rencana perjalanan otomatis (status RENCANA, khusus ADMIN). */
    @PostMapping("/rencana-otomatis")
    public ResponseEntity<AutoBatchResponse> rencanakanOtomatis() {
        return ResponseEntity.ok(autoBatchService.rencanakanOtomatis());
    }

    /**
     * Simulasi sensitivitas batas rantai dingin secara read-only tanpa menyimpan apa pun (khusus ADMIN).
     * Contoh: GET /api/deliveries/rencana-otomatis/simulasi?batasMenit=60,90,120
     */
    @GetMapping("/rencana-otomatis/simulasi")
    public ResponseEntity<List<SimulasiBatasRantaiDinginResponse>> simulasiBatasRantaiDingin(
            @RequestParam(required = false, defaultValue = "60,90,120") String batasMenit
    ) {
        return ResponseEntity.ok(autoBatchService.simulasiBatasRantaiDingin(batasMenit));
    }

    /** Menyetujui satu trip RENCANA -> DISETUJUI (khusus ADMIN). */
    @PostMapping("/trips/{idTrip}/setujui")
    public ResponseEntity<TripResponse> setujuiTrip(
            @PathVariable UUID idTrip,
            Authentication authentication
    ) {
        return ResponseEntity.ok(autoBatchService.setujuiTrip(idTrip, authentication));
    }

    /** Menyetujui semua trip RENCANA yang valid (khusus ADMIN). */
    @PostMapping("/rencana-otomatis/setujui-semua")
    public ResponseEntity<SetujuiSemuaResponse> setujuiSemua(Authentication authentication) {
        return ResponseEntity.ok(autoBatchService.setujuiSemuaRencana(authentication));
    }

    /** Daftar slot pengiriman harian beserta sisa kuota (terbuka untuk user terautentikasi). */
    @GetMapping("/slot")
    public ResponseEntity<List<DeliverySlotResponse>> getSlot(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate tanggal
    ) {
        return ResponseEntity.ok(deliverySlotService.daftarSlot(tanggal));
    }
}
