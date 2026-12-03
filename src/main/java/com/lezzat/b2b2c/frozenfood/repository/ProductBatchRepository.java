package com.lezzat.b2b2c.frozenfood.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.lezzat.b2b2c.frozenfood.entity.ProductBatch;

import jakarta.persistence.LockModeType;

public interface ProductBatchRepository extends JpaRepository<ProductBatch, String> {

    /**
     * Ambil batch aktif yang belum kedaluwarsa (tanggalExp >= :today) dalam urutan FEFO
     * secara deterministik (tanggalExp ASC, idProdBatch ASC) untuk bacaan katalog/gudang.
     */
    @Query("SELECT pb FROM ProductBatch pb JOIN FETCH pb.product " +
           "WHERE pb.deletedAt IS NULL " +
           "AND pb.product.idProduk = :productId " +
           "AND pb.stokOnline > :minStok " +
           "AND pb.tanggalExp >= :today " +
           "ORDER BY pb.tanggalExp ASC, pb.idProdBatch ASC")
    List<ProductBatch> findAvailableFefo(
            @Param("productId") String productId,
            @Param("minStok") int minStok,
            @Param("today") LocalDate today);

    /**
     * Ambil & kunci (SELECT ... FOR UPDATE) batch aktif yang belum kedaluwarsa dalam urutan FEFO
     * deterministik untuk pemotongan stok checkout tanpa race condition / overselling.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT pb FROM ProductBatch pb " +
           "WHERE pb.deletedAt IS NULL " +
           "AND pb.product.idProduk = :productId " +
           "AND pb.stokOnline > 0 " +
           "AND pb.tanggalExp >= :today " +
           "ORDER BY pb.tanggalExp ASC, pb.idProdBatch ASC")
    List<ProductBatch> findAvailableFefoForUpdate(
            @Param("productId") String productId,
            @Param("today") LocalDate today);

    /**
     * Kunci satu batch berdasarkan ID (termasuk bila pernah di-soft-delete, untuk akumulasi/reaktivasi aman).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT pb FROM ProductBatch pb WHERE pb.idProdBatch = :idProdBatch")
    Optional<ProductBatch> findByIdForUpdate(@Param("idProdBatch") String idProdBatch);

    /**
     * Kunci satu batch aktif (belum di-soft-delete) berdasarkan ID.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT pb FROM ProductBatch pb WHERE pb.idProdBatch = :idProdBatch AND pb.deletedAt IS NULL")
    Optional<ProductBatch> findActiveByIdForUpdate(@Param("idProdBatch") String idProdBatch);

    /**
     * Kunci sekumpulan batch dalam urutan idProdBatch ASC deterministik untuk restock aman tanpa deadlock.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT pb FROM ProductBatch pb WHERE pb.idProdBatch IN :ids ORDER BY pb.idProdBatch ASC")
    List<ProductBatch> findByIdInForUpdate(@Param("ids") List<String> ids);

    /**
     * Ambil satu batch aktif (deletedAt IS NULL).
     */
    @Query("SELECT pb FROM ProductBatch pb WHERE pb.idProdBatch = :idProdBatch AND pb.deletedAt IS NULL")
    Optional<ProductBatch> findByIdAndDeletedAtIsNull(@Param("idProdBatch") String idProdBatch);

    @Query("SELECT pb FROM ProductBatch pb JOIN FETCH pb.product " +
           "WHERE pb.deletedAt IS NULL " +
           "AND pb.tanggalExp <= :targetDate " +
           "AND pb.stokOnline > 0 " +
           "ORDER BY pb.tanggalExp ASC, pb.idProdBatch ASC")
    List<ProductBatch> findBatchesExpiringBefore(@Param("targetDate") LocalDate targetDate);

    @Query("SELECT pb FROM ProductBatch pb JOIN FETCH pb.product " +
           "WHERE pb.deletedAt IS NULL " +
           "ORDER BY pb.tanggalExp ASC, pb.idProdBatch ASC")
    List<ProductBatch> findAllWithProductOrderByTanggalExpAsc();

    @Query("SELECT pb FROM ProductBatch pb JOIN FETCH pb.product " +
           "WHERE pb.deletedAt IS NULL " +
           "AND pb.product.idProduk = :productId " +
           "ORDER BY pb.tanggalExp ASC, pb.idProdBatch ASC")
    List<ProductBatch> findByProductIdWithProductOrderByTanggalExpAsc(@Param("productId") String productId);
}
