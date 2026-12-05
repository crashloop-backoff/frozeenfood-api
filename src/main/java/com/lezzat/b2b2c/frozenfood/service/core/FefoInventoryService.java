package com.lezzat.b2b2c.frozenfood.service.core;

import com.lezzat.b2b2c.frozenfood.entity.Order;
import com.lezzat.b2b2c.frozenfood.entity.OrderItem;
import com.lezzat.b2b2c.frozenfood.entity.ProductBatch;
import com.lezzat.b2b2c.frozenfood.exception.InsufficientStockException;
import com.lezzat.b2b2c.frozenfood.repository.ProductBatchRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

@Service
public class FefoInventoryService {

    private static final ZoneId JAKARTA_ZONE = ZoneId.of("Asia/Jakarta");

    private final ProductBatchRepository productBatchRepository;
    private final Clock clock;

    @Autowired
    public FefoInventoryService(ProductBatchRepository productBatchRepository, Clock clock) {
        this.productBatchRepository = productBatchRepository;
        this.clock = clock != null ? clock : Clock.system(JAKARTA_ZONE);
    }

    public FefoInventoryService(ProductBatchRepository productBatchRepository) {
        this(productBatchRepository, Clock.system(JAKARTA_ZONE));
    }

    public record BatchAllocation(ProductBatch batch, int quantityDeducted) {}

    /**
     * Sumber kebenaran tunggal (Single Source of Truth) untuk pemotongan stok FEFO
     * dengan pessimistic lock (SELECT ... FOR UPDATE) dan filter kedaluwarsa (tanggalExp >= today).
     */
    @Transactional
    public List<BatchAllocation> deductStockFefoLocked(String productId, int quantityToDeduct) {
        if (productId == null || productId.isBlank()) {
            throw new IllegalArgumentException("ID produk wajib diisi untuk pemotongan stok.");
        }
        if (quantityToDeduct <= 0) {
            throw new IllegalArgumentException("Kuantitas pemotongan stok harus lebih dari 0.");
        }

        LocalDate today = LocalDate.now(clock);
        List<ProductBatch> availableBatches = productBatchRepository
                .findAvailableFefoForUpdate(productId, today);

        int totalAvailableStock = availableBatches.stream()
                .mapToInt(batch -> batch.getStokOnline() != null ? batch.getStokOnline() : 0)
                .sum();

        if (totalAvailableStock < quantityToDeduct) {
            throw new InsufficientStockException(
                    "Stok layak jual tidak mencukupi untuk produk " + productId
                            + ". Diminta: " + quantityToDeduct + ", tersedia: " + totalAvailableStock);
        }

        int remainingToDeduct = quantityToDeduct;
        List<BatchAllocation> allocations = new ArrayList<>();

        for (ProductBatch batch : availableBatches) {
            if (remainingToDeduct <= 0) {
                break;
            }
            int currentBatchStock = batch.getStokOnline() != null ? batch.getStokOnline() : 0;
            if (currentBatchStock <= 0) {
                continue;
            }
            int deductFromThisBatch = Math.min(currentBatchStock, remainingToDeduct);
            batch.setStokOnline(currentBatchStock - deductFromThisBatch);
            productBatchRepository.save(batch);

            allocations.add(new BatchAllocation(batch, deductFromThisBatch));
            remainingToDeduct -= deductFromThisBatch;
        }

        return allocations;
    }

    /**
     * Wrapper kompatibel bagi endpoint/pemanggil lama yang tidak membutuhkan rincian alokasi batch.
     */
    @Transactional
    public void deductStockFefo(String productId, Integer quantityToDeduct) {
        if (quantityToDeduct == null || quantityToDeduct <= 0) {
            throw new IllegalArgumentException("Kuantitas pemotongan stok harus lebih dari 0.");
        }
        deductStockFefoLocked(productId, quantityToDeduct);
    }

    /**
     * Mengembalikan stok online pada batch terkait pesanan yang dibatalkan / kedaluwarsa.
     * Mengunci batch dalam urutan idProdBatch ASC deterministik untuk mencegah deadlock,
     * serta menjaga invariant stokOnline <= stokAwal.
     */
    @Transactional
    public void restoreStockForOrder(Order order) {
        if (order == null || order.getItems() == null || order.getItems().isEmpty()) {
            return;
        }

        Map<String, Integer> qtyPerBatch = new TreeMap<>();
        for (OrderItem item : order.getItems()) {
            if (item == null || item.getProductBatch() == null || item.getProductBatch().getIdProdBatch() == null) {
                continue;
            }
            int qty = item.getQuantity() != null ? item.getQuantity() : 0;
            if (qty <= 0) {
                continue;
            }
            qtyPerBatch.merge(item.getProductBatch().getIdProdBatch(), qty, Math::addExact);
        }

        if (qtyPerBatch.isEmpty()) {
            return;
        }

        List<ProductBatch> lockedBatches = productBatchRepository
                .findByIdInForUpdate(new ArrayList<>(qtyPerBatch.keySet()));

        for (ProductBatch batch : lockedBatches) {
            int restoreQty = qtyPerBatch.getOrDefault(batch.getIdProdBatch(), 0);
            if (restoreQty <= 0) {
                continue;
            }
            int currentOnline = batch.getStokOnline() != null ? batch.getStokOnline() : 0;
            int restored = Math.addExact(currentOnline, restoreQty);
            int cap = batch.getStokAwal() != null ? batch.getStokAwal() : restored;
            batch.setStokOnline(Math.min(cap, restored));
            productBatchRepository.save(batch);
        }
    }
}
