package com.lezzat.b2b2c.frozenfood.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * DTO produk KHUSUS ADMIN (/api/admin/products) yang menyertakan hargaModal.
 * Terpisah secara tegas dari ProductCatalogResponse (publik) agar hargaModal
 * tidak pernah bocor ke pelanggan atau endpoint publik.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AdminProductResponse {
    private String idProduk;
    private String namaProduk;
    private String deskripsiProduk;
    private String kategori;
    private BigDecimal hargaEceran;
    private BigDecimal hargaBeli;
    private BigDecimal hargaModal;
    private BigDecimal keuntungan;
    private BigDecimal berat;
    private BigDecimal volume;
    private String gambar;
    private Boolean isActive;
    private Integer totalStock;
    private Boolean isClearance;
    private Integer stokClearance;
    private BigDecimal hargaClearance;
    private BigDecimal hargaSetelahDiskon;
    private BigDecimal diskonPersen;
    private Long sisaHariExpired;
    private String tipeDeal;
    private String labelDeal;
    private LocalDate nearestExpDate;
    private List<ProductCatalogResponse.TieringPriceItem> tieringPrices;
    private List<ProductCatalogResponse.BatchCatalogItem> activeBatches;

    public Integer getTotalStokOnline() {
        return totalStock != null ? totalStock : 0;
    }
}
