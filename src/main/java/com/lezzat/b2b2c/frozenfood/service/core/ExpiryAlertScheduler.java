package com.lezzat.b2b2c.frozenfood.service.core;

import com.lezzat.b2b2c.frozenfood.entity.ExpiryAlert;
import com.lezzat.b2b2c.frozenfood.entity.ProductBatch;
import com.lezzat.b2b2c.frozenfood.repository.ExpiryAlertRepository;
import com.lezzat.b2b2c.frozenfood.repository.ProductBatchRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

@Slf4j
@Service
public class ExpiryAlertScheduler {

    public static final String LEVEL_EXPIRED = "EXPIRED";
    public static final String LEVEL_CLEARANCE = "CLEARANCE";
    public static final String LEVEL_NEAR_EXPIRY = "NEAR_EXPIRY";

    private static final ZoneId JAKARTA_ZONE = ZoneId.of("Asia/Jakarta");
    private static final int THRESHOLD_DAYS = 30;
    private static final int CLEARANCE_DAYS = 7;
    private static final int MAX_PESAN_LENGTH = 255;
    private static final BigDecimal CLEARANCE_DISCOUNT = new BigDecimal("50.00");
    private static final BigDecimal NEAR_EXPIRY_DISCOUNT = new BigDecimal("20.00");

    private final ProductBatchRepository productBatchRepository;
    private final ExpiryAlertRepository expiryAlertRepository;
    private final Clock clock;

    @Autowired
    public ExpiryAlertScheduler(
            ProductBatchRepository productBatchRepository,
            ExpiryAlertRepository expiryAlertRepository,
            Clock clock) {
        this.productBatchRepository = productBatchRepository;
        this.expiryAlertRepository = expiryAlertRepository;
        this.clock = clock != null ? clock : Clock.system(JAKARTA_ZONE);
    }

    public ExpiryAlertScheduler(
            ProductBatchRepository productBatchRepository,
            ExpiryAlertRepository expiryAlertRepository) {
        this(productBatchRepository, expiryAlertRepository, Clock.system(JAKARTA_ZONE));
    }

    // Jalan harian setiap tengah malam (00:00 WIB)
    @Scheduled(cron = "0 0 0 * * *", zone = "Asia/Jakarta")
    @Transactional
    public void scanAndGenerateExpiryAlerts() {
        log.info("///// [CRON-JOB] Memulai pemindaian stok kedaluwarsa...");

        LocalDate today = LocalDate.now(clock);
        LocalDate thresholdDate = today.plusDays(THRESHOLD_DAYS);
        LocalDate clearanceDate = today.plusDays(CLEARANCE_DAYS);

        List<ProductBatch> criticalBatches = productBatchRepository.findBatchesExpiringBefore(thresholdDate);

        int alertCount = 0;
        for (ProductBatch batch : criticalBatches) {
            if (batch == null
                    || batch.getDeletedAt() != null
                    || batch.getTanggalExp() == null
                    || batch.getStokOnline() == null
                    || batch.getStokOnline() <= 0) {
                continue;
            }

            boolean isExpired = batch.getTanggalExp().isBefore(today);
            boolean isClearance = !isExpired && !batch.getTanggalExp().isAfter(clearanceDate);
            boolean isManualPricing = Boolean.TRUE.equals(batch.getManualPricing());

            String alertLevel;
            String rawMessage;
            String namaProduk = batch.getProduct() != null && batch.getProduct().getNamaProduk() != null
                    ? batch.getProduct().getNamaProduk()
                    : "Produk";

            if (isExpired) {
                alertLevel = LEVEL_EXPIRED;
                // Batch kedaluwarsa TIDAK BOLEH diberi diskon clearance 50%
                rawMessage = "EXPIRED: Produk " + namaProduk
                        + " (Batch: " + batch.getIdProdBatch() + ") telah kedaluwarsa pada "
                        + batch.getTanggalExp() + " dan dikecualikan dari penjualan.";
            } else if (isClearance) {
                alertLevel = LEVEL_CLEARANCE;
                if (!isManualPricing
                        && batch.getHargaOverride() == null
                        && (batch.getDiskon() == null || batch.getDiskon().compareTo(CLEARANCE_DISCOUNT) < 0)) {
                    batch.setDiskon(CLEARANCE_DISCOUNT);
                    productBatchRepository.save(batch);
                }
                BigDecimal effectiveDisc = batch.getDiskon() != null ? batch.getDiskon() : CLEARANCE_DISCOUNT;
                rawMessage = "CLEARANCE " + effectiveDisc.stripTrailingZeros().toPlainString() + "%: Produk "
                        + namaProduk + " (Batch: " + batch.getIdProdBatch()
                        + ") kedaluwarsa pada " + batch.getTanggalExp();
            } else {
                alertLevel = LEVEL_NEAR_EXPIRY;
                if (!isManualPricing
                        && batch.getHargaOverride() == null
                        && (batch.getDiskon() == null || batch.getDiskon().compareTo(BigDecimal.ZERO) <= 0)) {
                    batch.setDiskon(NEAR_EXPIRY_DISCOUNT);
                    productBatchRepository.save(batch);
                }
                BigDecimal effectiveDisc = batch.getDiskon() != null ? batch.getDiskon() : NEAR_EXPIRY_DISCOUNT;
                rawMessage = "DARURAT (FEFO DEAL " + effectiveDisc.stripTrailingZeros().toPlainString()
                        + "%): Produk " + namaProduk + " (Batch: " + batch.getIdProdBatch()
                        + ") kedaluwarsa pada " + batch.getTanggalExp();
            }

            // Cegah duplikasi / respawn setelah admin menyelesaikan (isResolved = true) untuk (batch, alertLevel) sama
            if (expiryAlertRepository.existsByProductBatchAndAlertLevel(batch, alertLevel)) {
                continue;
            }

            String safeMessage = truncatePesan(rawMessage, MAX_PESAN_LENGTH);
            ExpiryAlert alert = ExpiryAlert.builder()
                    .productBatch(batch)
                    .alertLevel(alertLevel)
                    .pesan(safeMessage)
                    .isResolved(false)
                    .build();

            expiryAlertRepository.save(alert);
            alertCount++;
            log.warn("[ALERT DIBUAT - {}] {}", alertLevel, alert.getPesan());
        }

        log.info("[CRON-JOB] Pemindaian selesai. {} peringatan baru dibuat.", alertCount);
    }

    static String truncatePesan(String text, int maxLength) {
        if (text == null || text.length() <= maxLength) {
            return text;
        }
        return text.substring(0, maxLength - 3) + "...";
    }
}
