package com.lezzat.b2b2c.frozenfood.repository;

import com.lezzat.b2b2c.frozenfood.entity.EtaLog;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface EtaLogRepository extends JpaRepository<EtaLog, UUID> {

    List<EtaLog> findByIdTripOrderByDicatatPadaAsc(UUID idTrip);

    List<EtaLog> findByDicatatPadaGreaterThanEqual(Instant sejak);

    List<EtaLog> findByDicatatPadaGreaterThanEqualAndDicatatPadaLessThan(Instant awal, Instant akhir);
}
