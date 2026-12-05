package com.lezzat.b2b2c.frozenfood.service.core;

import com.lezzat.b2b2c.frozenfood.service.AutoBatchService;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Scheduler OPSIONAL untuk perencana otomatis (auto-batching).
 * Nonaktif secara default (lezzat.delivery.auto-batch.enabled=false).
 * Saat aktif, hanya menyusun ulang trip berstatus RENCANA dan TIDAK PERNAH menyetujui otomatis.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "lezzat.delivery.auto-batch", name = "enabled", havingValue = "true")
public class AutoBatchScheduler {

    private static final Logger log = LoggerFactory.getLogger(AutoBatchScheduler.class);

    private final AutoBatchService autoBatchService;
    private final DeliveryProperties props;

    @Scheduled(
            cron = "${lezzat.delivery.auto-batch.cron:0 */15 6-21 * * *}",
            zone = "${lezzat.delivery.schedule.zone:Asia/Jakarta}"
    )
    public void jalankanPerencanaanOtomatis() {
        if (!props.getAutoBatch().isEnabled()) {
            return;
        }
        try {
            var hasil = autoBatchService.rencanakanOtomatis();
            log.info("Auto-batch scheduler selesai: {} trip RENCANA, {} pengiriman, {} tidak terjadwal",
                    hasil.ringkasan().jumlahTrip(),
                    hasil.ringkasan().jumlahPengiriman(),
                    hasil.tidakTerjadwal().size());
        } catch (Exception ex) {
            log.warn("Auto-batch scheduler gagal dijalankan: {}", ex.getMessage());
        }
    }
}
