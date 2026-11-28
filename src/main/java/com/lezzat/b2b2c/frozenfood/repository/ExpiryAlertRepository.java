package com.lezzat.b2b2c.frozenfood.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import com.lezzat.b2b2c.frozenfood.entity.ExpiryAlert;
import com.lezzat.b2b2c.frozenfood.entity.ProductBatch;

@Repository
public interface ExpiryAlertRepository extends JpaRepository<ExpiryAlert, UUID> {
    // Cek apakah batch ini sudah punya alert pada level tertentu (baik resolved maupun belum)
    boolean existsByProductBatchAndAlertLevel(ProductBatch productBatch, String alertLevel);

    // Cek apakah batch ini sudah punya alert yang belum diselesaikan
    boolean existsByProductBatchAndIsResolvedFalse(ProductBatch productBatch);

    Optional<ExpiryAlert> findFirstByProductBatchAndIsResolvedFalseOrderByCreatedAtDesc(ProductBatch productBatch);

    @Query("SELECT a FROM ExpiryAlert a JOIN FETCH a.productBatch pb JOIN FETCH pb.product " +
           "WHERE pb.deletedAt IS NULL ORDER BY a.createdAt DESC")
    List<ExpiryAlert> findAllWithBatchAndProduct();
}
