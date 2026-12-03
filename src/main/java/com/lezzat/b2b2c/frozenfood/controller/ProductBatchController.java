package com.lezzat.b2b2c.frozenfood.controller;

import com.lezzat.b2b2c.frozenfood.dto.request.ProductBatchRequest;
import com.lezzat.b2b2c.frozenfood.dto.response.ProductBatchResponse;
import com.lezzat.b2b2c.frozenfood.service.ProductBatchService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
// import java.util.UUID; sudah dihapus

@RestController
@RequestMapping("/api/inventory/batches")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class ProductBatchController {

    private final ProductBatchService productBatchService;

    // POST: Tambah stok batch baru
    @PostMapping
    public ResponseEntity<ProductBatchResponse> createBatch(@Valid @RequestBody ProductBatchRequest request) {
        ProductBatchResponse response = productBatchService.createBatch(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    // === TAMBAHAN DUA METHOD GET UNTUK FEFO ===

    // GET: Lihat semua riwayat batch di sistem (mendukung filter opsional ?productId=NGT-001)
    @GetMapping
    public ResponseEntity<List<ProductBatchResponse>> getAllBatches(
            @RequestParam(required = false) String productId) {
        return ResponseEntity.ok(productBatchService.getBatches(productId));
    }

    // GET: Lihat stok yang tersedia per produk (Logika FEFO)
    // Parameter diubah dari UUID menjadi String (Contoh URL: /api/inventory/batches/product/NGT-001)
    @GetMapping("/product/{idProduk}")
    public ResponseEntity<List<ProductBatchResponse>> getAvailableBatches(@PathVariable String idProduk) {
        return ResponseEntity.ok(productBatchService.getAvailableBatches(idProduk));
    }

    public record BatchPricingRequest(java.math.BigDecimal hargaOverride, java.math.BigDecimal diskon) {}

    public record BatchUpdateRequest(
            Integer stokAwal,
            Integer stokOnline,
            java.time.LocalDate tanggalExp,
            java.math.BigDecimal hargaOverride,
            java.math.BigDecimal diskon,
            @PositiveOrZero(message = "Harga modal batch harus bernilai 0 atau positif")
            java.math.BigDecimal hargaModal
    ) {
        public BatchUpdateRequest(
                Integer stokAwal,
                Integer stokOnline,
                java.time.LocalDate tanggalExp,
                java.math.BigDecimal hargaOverride,
                java.math.BigDecimal diskon
        ) {
            this(stokAwal, stokOnline, tanggalExp, hargaOverride, diskon, null);
        }
    }

    @PatchMapping("/{idProdBatch}/pricing")
    public ResponseEntity<ProductBatchResponse> updateBatchPricing(
            @PathVariable String idProdBatch,
            @RequestBody BatchPricingRequest request) {
        return ResponseEntity.ok(productBatchService.updateBatchPricing(
                idProdBatch, request.hargaOverride(), request.diskon()));
    }

    @PutMapping("/{idProdBatch}")
    public ResponseEntity<ProductBatchResponse> updateBatch(
            @PathVariable String idProdBatch,
            @Valid @RequestBody BatchUpdateRequest request) {
        return ResponseEntity.ok(productBatchService.updateBatch(idProdBatch, request));
    }

    @DeleteMapping("/{idProdBatch}")
    public ResponseEntity<Void> deleteBatch(@PathVariable String idProdBatch) {
        productBatchService.deleteBatch(idProdBatch);
        return ResponseEntity.noContent().build();
    }
}