package com.lezzat.b2b2c.frozenfood.controller;

import com.lezzat.b2b2c.frozenfood.dto.response.ProdukTanpaDimensiResponse;
import com.lezzat.b2b2c.frozenfood.service.AdminDataQualityService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/admin/data-quality")
@RequiredArgsConstructor
public class AdminDataQualityController {

    private final AdminDataQualityService adminDataQualityService;

    @GetMapping("/produk-tanpa-dimensi")
    public ResponseEntity<List<ProdukTanpaDimensiResponse>> getProdukTanpaDimensi() {
        return ResponseEntity.ok(adminDataQualityService.getProdukTanpaDimensi());
    }
}
