package com.lezzat.b2b2c.frozenfood.repository;

import com.lezzat.b2b2c.frozenfood.entity.Delivery;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DeliveryRepository extends JpaRepository<Delivery, UUID> {

    Optional<Delivery> findByOrder_IdOrder(UUID idOrder);

    /** Dipakai planner untuk tahu berapa pengantar sedang bertugas. */
    long countByPelaksanaAndStatusDeliveryIn(String pelaksana, Collection<String> statusDelivery);

    List<Delivery> findByTrip_IdTripOrderByUrutanStopAsc(UUID idTrip);

    List<Delivery> findByTrip_IdTripInOrderByUrutanStopAsc(Collection<UUID> idTrips);

    @Query("""
            SELECT d FROM Delivery d
            LEFT JOIN FETCH d.order o
            LEFT JOIN FETCH o.customer
            LEFT JOIN FETCH d.trip
            WHERE d.idDelivery = :idDelivery
            """)
    Optional<Delivery> findByIdWithOrderCustomerAndTrip(@Param("idDelivery") UUID idDelivery);

    /** Kunci baris kandidat auto-batch (tanpa outer join / distinct agar 100% kompatibel PostgreSQL FOR UPDATE). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT d FROM Delivery d
            WHERE d.pelaksana = :pelaksana
              AND d.statusDelivery IN :statuses
            ORDER BY d.idDelivery ASC
            """)
    List<Delivery> findKandidatForUpdate(
            @Param("pelaksana") String pelaksana,
            @Param("statuses") Collection<String> statuses);

    /** Versi baca saja untuk simulasi sensitivitas tanpa mengunci atau menulis baris. */
    @Query("""
            SELECT d FROM Delivery d
            WHERE d.pelaksana = :pelaksana
              AND d.statusDelivery IN :statuses
            ORDER BY d.idDelivery ASC
            """)
    List<Delivery> findKandidatReadOnly(
            @Param("pelaksana") String pelaksana,
            @Param("statuses") Collection<String> statuses);

    /** Kunci baris delivery milik trip tertentu untuk validasi persetujuan anti-race-condition. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM Delivery d WHERE d.trip.idTrip = :idTrip ORDER BY d.urutanStop ASC, d.idDelivery ASC")
    List<Delivery> findByTripIdForUpdate(@Param("idTrip") UUID idTrip);

    /** Ambil kandidat lengkap dengan order, item, batch, dan produk dalam satu query. */
    @Query("""
            SELECT DISTINCT d FROM Delivery d
            LEFT JOIN FETCH d.trip
            LEFT JOIN FETCH d.order o
            LEFT JOIN FETCH o.items i
            LEFT JOIN FETCH i.productBatch pb
            LEFT JOIN FETCH pb.product
            WHERE d.idDelivery IN :ids
            """)
    List<Delivery> findAllByIdWithOrderItems(@Param("ids") Collection<UUID> ids);

    /** Hitung jumlah delivery aktif (bukan DIBATALKAN) yang memesan slot waktu tertentu. */
    @Query("""
            SELECT COUNT(d) FROM Delivery d
            WHERE d.slotMulai = :slotMulai
              AND d.slotSelesai = :slotSelesai
              AND d.statusDelivery <> :statusBatal
            """)
    long countActiveBySlot(
            @Param("slotMulai") Instant slotMulai,
            @Param("slotSelesai") Instant slotSelesai,
            @Param("statusBatal") String statusBatal);

    /** Daftar delivery aktif yang memiliki slot di rentang tanggal tertentu (untuk agregasi kuota slot harian). */
    @Query("""
            SELECT d FROM Delivery d
            WHERE d.slotMulai >= :awal
              AND d.slotMulai < :akhir
              AND d.statusDelivery <> :statusBatal
            """)
    List<Delivery> findActiveWithSlotInRange(
            @Param("awal") Instant awal,
            @Param("akhir") Instant akhir,
            @Param("statusBatal") String statusBatal);
}
