package com.lezzat.b2b2c.frozenfood.controller;

import com.lezzat.b2b2c.frozenfood.dto.request.ProductRequest;
import com.lezzat.b2b2c.frozenfood.dto.response.AdminProductResponse;
import com.lezzat.b2b2c.frozenfood.service.ProductService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Endpoint produk KHUSUS ADMIN yang menyertakan field hargaModal.
 * Endpoint publik /api/products tetap mengembalikan ProductCatalogResponse tanpa hargaModal.
 */
@RestController
@RequestMapping("/api/admin/products")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class AdminProductController {

    private final ProductService productService;

    @GetMapping
    public ResponseEntity<List<AdminProductResponse>> getAllProductsAdmin() {
        return ResponseEntity.ok(productService.getAllProductsAdmin());
    }

    @GetMapping("/{id}")
    public ResponseEntity<AdminProductResponse> getProductByIdAdmin(@PathVariable String id) {
        return ResponseEntity.ok(productService.getProductByIdAdmin(id));
    }

    @PostMapping
    public ResponseEntity<AdminProductResponse> createProductAdmin(@Valid @RequestBody ProductRequest request) {
        return new ResponseEntity<>(productService.createProductAdmin(request), HttpStatus.CREATED);
    }

    @PutMapping("/{id}")
    public ResponseEntity<AdminProductResponse> updateProductAdmin(
            @PathVariable String id,
            @Valid @RequestBody ProductRequest request) {
        return ResponseEntity.ok(productService.updateProductAdmin(id, request));
    }
}
