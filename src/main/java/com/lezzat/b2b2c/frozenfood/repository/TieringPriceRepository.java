package com.lezzat.b2b2c.frozenfood.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.lezzat.b2b2c.frozenfood.entity.TieringPrice;

public interface TieringPriceRepository extends JpaRepository<TieringPrice, UUID> {

    /**
     * Mesin Pencari Tiering Dinamis B2B.
     * Mengembalikan List terurut dari harga termurah (hargaPerUnit ASC) agar aman
     * dari NonUniqueResultException walau ada data lama yang rentangnya tumpang tindih.
     */
    @Query("SELECT t FROM TieringPrice t " +
           "WHERE t.product.idProduk = :productId " +
           "AND :quantity >= t.minQty " +
           "AND (t.maxQty IS NULL OR :quantity <= t.maxQty) " +
           "ORDER BY t.hargaPerUnit ASC, t.minQty DESC")
    List<TieringPrice> findDynamicB2BPrice(
        @Param("productId") String productId,
        @Param("quantity") int quantity
    );

    List<TieringPrice> findByProduct_IdProdukOrderByMinQtyAsc(String productId);
}
