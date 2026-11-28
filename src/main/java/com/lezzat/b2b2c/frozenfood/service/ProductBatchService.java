package com.lezzat.b2b2c.frozenfood.service;

import com.lezzat.b2b2c.frozenfood.dto.request.ProductBatchRequest;
import com.lezzat.b2b2c.frozenfood.dto.response.ProductBatchResponse;
import com.lezzat.b2b2c.frozenfood.entity.Product;
import com.lezzat.b2b2c.frozenfood.entity.ProductBatch;
import com.lezzat.b2b2c.frozenfood.repository.OrderItemRepository;
import com.lezzat.b2b2c.frozenfood.repository.ProductBatchRepository;
import com.lezzat.b2b2c.frozenfood.repository.ProductRepository;
import com.lezzat.b2b2c.frozenfood.service.core.ExpiryAlertScheduler;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
public class ProductBatchService {

    private static final ZoneId JAKARTA_ZONE = ZoneId.of("Asia/Jakarta");
    private static final BigDecimal MAX_DISKON = new BigDecimal("100");

    private final ProductBatchRepository productBatchRepository;
    private final ProductRepository productRepository;
    private final OrderItemRepository orderItemRepository;
    private final ExpiryAlertScheduler expiryAlertScheduler;
    private final Clock clock;

    @Autowired
    public ProductBatchService(
            ProductBatchRepository productBatchRepository,
            ProductRepository productRepository,
            OrderItemRepository orderItemRepository,
            ExpiryAlertScheduler expiryAlertScheduler,
            Clock clock) {
        this.productBatchRepository = productBatchRepository;
        this.productRepository = productRepository;
        this.orderItemRepository = orderItemRepository;
        this.expiryAlertScheduler = expiryAlertScheduler;
        this.clock = clock != null ? clock : Clock.system(JAKARTA_ZONE);
    }

    @Transactional
    public ProductBatchResponse updateBatchPricing(String idProdBatch, BigDecimal hargaOverride, BigDecimal diskon) {
        validatePricingInputs(hargaOverride, diskon);
        ProductBatch batch = productBatchRepository.findActiveByIdForUpdate(idProdBatch)
                .orElseThrow(() -> new EntityNotFoundException("Batch dengan ID " + idProdBatch + " tidak ditemukan"));
        batch.setHargaOverride(hargaOverride);
        batch.setDiskon(diskon);
        batch.setManualPricing(hargaOverride != null || diskon != null);
        ProductBatch saved = productBatchRepository.save(batch);
        expiryAlertScheduler.scanAndGenerateExpiryAlerts();
        return mapToResponse(saved);
    }

    @Transactional
    public ProductBatchResponse updateBatch(
            String idProdBatch,
            com.lezzat.b2b2c.frozenfood.controller.ProductBatchController.BatchUpdateRequest req) {
        validatePricingInputs(req.hargaOverride(), req.diskon());
        if (req.hargaModal() != null && req.hargaModal().compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Harga modal batch tidak boleh negatif");
        }

        ProductBatch batch = productBatchRepository.findActiveByIdForUpdate(idProdBatch)
                .orElseThrow(() -> new EntityNotFoundException("Batch dengan ID " + idProdBatch + " tidak ditemukan"));

        int nextStokAwal = batch.getStokAwal() != null ? batch.getStokAwal() : 0;
        int nextStokOnline = batch.getStokOnline() != null ? batch.getStokOnline() : 0;

        if (req.stokAwal() != null) {
            if (req.stokAwal() < 0) {
                throw new IllegalArgumentException("Stok awal tidak boleh negatif");
            }
            nextStokAwal = req.stokAwal();
        }
        if (req.stokOnline() != null) {
            if (req.stokOnline() < 0) {
                throw new IllegalArgumentException("Stok online tidak boleh negatif");
            }
            nextStokOnline = req.stokOnline();
        }
        if (nextStokOnline > nextStokAwal) {
            throw new IllegalArgumentException("Stok online tidak boleh melebihi stok awal (" + nextStokAwal + ")");
        }

        batch.setStokAwal(nextStokAwal);
        batch.setStokOnline(nextStokOnline);
        if (req.tanggalExp() != null) {
            batch.setTanggalExp(req.tanggalExp());
        }
        batch.setHargaOverride(req.hargaOverride());
        batch.setDiskon(req.diskon());
        batch.setManualPricing(req.hargaOverride() != null || req.diskon() != null);
        batch.setHargaModal(req.hargaModal());

        ProductBatch saved = productBatchRepository.save(batch);
        expiryAlertScheduler.scanAndGenerateExpiryAlerts();
        return mapToResponse(saved);
    }

    @Transactional
    public void deleteBatch(String idProdBatch) {
        ProductBatch batch = productBatchRepository.findActiveByIdForUpdate(idProdBatch)
                .orElseThrow(() -> new EntityNotFoundException("Batch dengan ID " + idProdBatch + " tidak ditemukan"));

        if (orderItemRepository.existsByProductBatch_IdProdBatch(idProdBatch)) {
            throw new IllegalStateException(
                    "Batch '" + idProdBatch + "' tidak dapat dihapus karena sudah tercatat pada riwayat pesanan. "
                            + "Silakan ubah stok online menjadi 0 untuk menonaktifkannya.");
        }

        batch.setStokOnline(0);
        productBatchRepository.save(batch);
        productBatchRepository.delete(batch);
    }

    @Transactional
    public ProductBatchResponse createBatch(ProductBatchRequest request) {
        if (request.stokAwal() == null || request.stokAwal() <= 0) {
            throw new IllegalArgumentException("Stok awal batch harus lebih dari 0.");
        }
        validatePricingInputs(request.hargaOverride(), request.diskon());
        if (request.hargaModal() != null && request.hargaModal().compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Harga modal batch tidak boleh negatif.");
        }

        Product product = productRepository.findById(request.productId())
                .orElseThrow(() -> new EntityNotFoundException(
                        "Produk master dengan ID " + request.productId() + " tidak ditemukan"));

        String customBatchId = generateBatchId(product.getIdProduk(), request.tanggalExp());

        // Kunci baris batch (PESSIMISTIC_WRITE) agar akumulasi stok tidak terkena lost update
        Optional<ProductBatch> existingBatchOpt = productBatchRepository.findByIdForUpdate(customBatchId);
        boolean hasManualPrice = request.hargaOverride() != null || request.diskon() != null;

        ProductBatch savedBatch;
        if (existingBatchOpt.isPresent()) {
            ProductBatch existingBatch = existingBatchOpt.get();
            if (existingBatch.getDeletedAt() != null) {
                // Reaktivasi batch yang pernah di-soft-delete (belum pernah dipakai order)
                existingBatch.setDeletedAt(null);
                existingBatch.setStokAwal(request.stokAwal());
                existingBatch.setStokOnline(request.stokAwal());
                existingBatch.setHargaOverride(request.hargaOverride());
                existingBatch.setDiskon(request.diskon());
                existingBatch.setHargaModal(request.hargaModal());
                existingBatch.setManualPricing(hasManualPrice);
            } else {
                existingBatch.setStokAwal(Math.addExact(existingBatch.getStokAwal(), request.stokAwal()));
                existingBatch.setStokOnline(Math.addExact(existingBatch.getStokOnline(), request.stokAwal()));
                if (request.hargaOverride() != null) {
                    existingBatch.setHargaOverride(request.hargaOverride());
                    existingBatch.setManualPricing(true);
                }
                if (request.diskon() != null) {
                    existingBatch.setDiskon(request.diskon());
                    existingBatch.setManualPricing(true);
                }
                if (request.hargaModal() != null) {
                    existingBatch.setHargaModal(request.hargaModal());
                }
            }
            savedBatch = productBatchRepository.save(existingBatch);
        } else {
            ProductBatch batch = ProductBatch.builder()
                    .idProdBatch(customBatchId)
                    .product(product)
                    .stokAwal(request.stokAwal())
                    .stokOnline(request.stokAwal())
                    .tanggalExp(request.tanggalExp())
                    .hargaOverride(request.hargaOverride())
                    .diskon(request.diskon())
                    .hargaModal(request.hargaModal())
                    .manualPricing(hasManualPrice)
                    .build();

            savedBatch = productBatchRepository.save(batch);
        }

        expiryAlertScheduler.scanAndGenerateExpiryAlerts();
        return mapToResponse(savedBatch);
    }

    @Transactional(readOnly = true)
    public List<ProductBatchResponse> getAllBatches() {
        return productBatchRepository.findAllWithProductOrderByTanggalExpAsc().stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<ProductBatchResponse> getBatches(String productId) {
        List<ProductBatch> batches = (productId != null && !productId.isBlank())
                ? productBatchRepository.findByProductIdWithProductOrderByTanggalExpAsc(productId)
                : productBatchRepository.findAllWithProductOrderByTanggalExpAsc();

        return batches.stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<ProductBatchResponse> getAvailableBatches(String idProduk) {
        LocalDate today = LocalDate.now(clock);
        return productBatchRepository.findAvailableFefo(idProduk, 0, today).stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    private void validatePricingInputs(BigDecimal hargaOverride, BigDecimal diskon) {
        if (hargaOverride != null && hargaOverride.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Harga override tidak boleh negatif.");
        }
        if (diskon != null && (diskon.compareTo(BigDecimal.ZERO) < 0 || diskon.compareTo(MAX_DISKON) > 0)) {
            throw new IllegalArgumentException("Diskon batch harus berada pada rentang 0 hingga 100 persen.");
        }
    }

    private String generateBatchId(String idProduk, LocalDate tanggalExp) {
        String cleanProductCode = idProduk.replace("-", "");
        String expFormatted = tanggalExp.format(DateTimeFormatter.ofPattern("yyMMdd"));
        return "B-" + cleanProductCode + "-" + expFormatted;
    }

    private ProductBatchResponse mapToResponse(ProductBatch batch) {
        return new ProductBatchResponse(
                batch.getIdProdBatch(),
                batch.getProduct().getIdProduk(),
                batch.getProduct().getNamaProduk(),
                batch.getStokAwal(),
                batch.getStokOnline(),
                batch.getTanggalExp(),
                batch.getHargaOverride(),
                batch.getDiskon(),
                batch.getHargaModal()
        );
    }
}
