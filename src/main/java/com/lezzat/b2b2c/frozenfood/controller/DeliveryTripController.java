package com.lezzat.b2b2c.frozenfood.controller;

import com.lezzat.b2b2c.frozenfood.dto.response.DeliverySelesaiResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryTrackingResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.TripResponse;
import com.lezzat.b2b2c.frozenfood.service.TripLifecycleService;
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
public class DeliveryTripController {

    private final TripLifecycleService tripLifecycleService;

    @GetMapping("/trips")
    public ResponseEntity<List<TripResponse>> getTrips(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate tanggal
    ) {
        return ResponseEntity.ok(tripLifecycleService.daftarTrips(status, tanggal));
    }

    @PostMapping("/trips/{idTrip}/mulai")
    public ResponseEntity<TripResponse> mulaiTrip(@PathVariable UUID idTrip) {
        return ResponseEntity.ok(tripLifecycleService.mulaiTrip(idTrip));
    }

    @PostMapping("/trips/{idTrip}/batalkan")
    public ResponseEntity<TripResponse> batalkanTrip(@PathVariable UUID idTrip) {
        return ResponseEntity.ok(tripLifecycleService.batalkanTrip(idTrip));
    }

    @PostMapping("/{idDelivery}/selesai")
    public ResponseEntity<DeliverySelesaiResponse> selesaikanDelivery(@PathVariable UUID idDelivery) {
        return ResponseEntity.ok(tripLifecycleService.selesaikanDelivery(idDelivery));
    }

    @GetMapping("/{idDelivery}/tracking")
    public ResponseEntity<DeliveryTrackingResponse> getTracking(
            @PathVariable UUID idDelivery,
            Authentication authentication
    ) {
        return ResponseEntity.ok(tripLifecycleService.getTracking(idDelivery, authentication));
    }
}
