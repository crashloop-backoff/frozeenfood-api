package com.lezzat.b2b2c.frozenfood.repository;

import com.lezzat.b2b2c.frozenfood.entity.DeliveryTrip;
import com.lezzat.b2b2c.frozenfood.entity.TripStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DeliveryTripRepository extends JpaRepository<DeliveryTrip, UUID> {

    List<DeliveryTrip> findByStatusOrderByDibuatPadaDesc(TripStatus status);

    List<DeliveryTrip> findAllByOrderByDibuatPadaDesc();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM DeliveryTrip t WHERE t.idTrip = :idTrip")
    Optional<DeliveryTrip> findByIdForUpdate(@Param("idTrip") UUID idTrip);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM DeliveryTrip t WHERE t.status = :status ORDER BY t.idTrip ASC")
    List<DeliveryTrip> findByStatusForUpdate(@Param("status") TripStatus status);
}
