package com.lezzat.b2b2c.frozenfood.repository;

import com.lezzat.b2b2c.frozenfood.entity.Payment;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {
    List<Payment> findByOrder_IdOrder(UUID idOrder);
    Optional<Payment> findByGatewayRef(String gatewayRef);
    Optional<Payment> findByMidtransOrderId(String midtransOrderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.midtransOrderId = :midtransOrderId")
    Optional<Payment> findByMidtransOrderIdForUpdate(@Param("midtransOrderId") String midtransOrderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.gatewayRef = :gatewayRef")
    Optional<Payment> findByGatewayRefForUpdate(@Param("gatewayRef") String gatewayRef);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.idPayment = :idPayment")
    Optional<Payment> findByIdForUpdate(@Param("idPayment") UUID idPayment);

    @Query("SELECT p FROM Payment p JOIN FETCH p.order o " +
            "WHERE p.status = 'PENDING' AND p.expiredAt IS NOT NULL AND p.expiredAt < :now")
    List<Payment> findExpiredPendingPayments(@Param("now") LocalDateTime now);

    // Dipakai ReportService untuk hitung omzet: pembayaran LUNAS dalam rentang waktu tertentu.
    List<Payment> findByStatusAndPaidAtBetween(String status, LocalDateTime awal, LocalDateTime akhir);

    // Dipakai ReportService untuk omzet + laba kotor (memuat order, items, batch, dan produk dalam 1 query).
    @Query("SELECT DISTINCT p FROM Payment p " +
            "JOIN FETCH p.order o " +
            "LEFT JOIN FETCH o.items oi " +
            "LEFT JOIN FETCH oi.productBatch pb " +
            "LEFT JOIN FETCH pb.product pr " +
            "WHERE p.status = :status " +
            "AND UPPER(o.status) <> 'DIBATALKAN' " +
            "AND p.paidAt BETWEEN :awal AND :akhir")
    List<Payment> findLunasWithFullItemsBetween(
            @Param("status") String status,
            @Param("awal") LocalDateTime awal,
            @Param("akhir") LocalDateTime akhir);

    // Dipakai ReportService untuk omzet & laba kotor harian (interval setengah-terbuka [awal, akhirEksklusif)).
    @Query("SELECT DISTINCT p FROM Payment p " +
            "JOIN FETCH p.order o " +
            "LEFT JOIN FETCH o.items oi " +
            "LEFT JOIN FETCH oi.productBatch pb " +
            "LEFT JOIN FETCH pb.product pr " +
            "WHERE p.status = :status " +
            "AND UPPER(o.status) <> 'DIBATALKAN' " +
            "AND p.paidAt >= :awal " +
            "AND p.paidAt < :akhirEksklusif")
    List<Payment> findLunasWithOrderItemsInRange(
            @Param("status") String status,
            @Param("awal") LocalDateTime awal,
            @Param("akhirEksklusif") LocalDateTime akhirEksklusif);
}
