package com.lezzat.b2b2c.frozenfood.service;

import com.lezzat.b2b2c.frozenfood.dto.request.OrderB2CRequest;
import com.lezzat.b2b2c.frozenfood.dto.request.OrderItemRequest;
import com.lezzat.b2b2c.frozenfood.dto.response.OrderItemResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.OrderResponse;
import com.lezzat.b2b2c.frozenfood.entity.Customer;
import com.lezzat.b2b2c.frozenfood.entity.Order;
import com.lezzat.b2b2c.frozenfood.entity.OrderItem;
import com.lezzat.b2b2c.frozenfood.entity.Product;
import com.lezzat.b2b2c.frozenfood.entity.ProductBatch;
import com.lezzat.b2b2c.frozenfood.repository.CustomerRepository;
import com.lezzat.b2b2c.frozenfood.repository.OrderRepository;
import com.lezzat.b2b2c.frozenfood.repository.ProductRepository;
import com.lezzat.b2b2c.frozenfood.security.AccessControlHelper;
import com.lezzat.b2b2c.frozenfood.service.core.OrderStatusMachine;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * UC-09: Buat Pesanan Satuan (checkout B2C/eceran).
 * Menggunakan satu sumber kebenaran pemotongan stok FEFO terpadu (TieringPriceService -> FefoInventoryService)
 * dengan PESSIMISTIC_WRITE dan pengurutan idProduk deterministik agar bebas race condition dan deadlock.
 */
@Service
@RequiredArgsConstructor
public class OrderB2CService {

    private static final String TIPE_B2C = "B2C";

    private final OrderRepository orderRepository;
    private final CustomerRepository customerRepository;
    private final ProductRepository productRepository;
    private final TieringPriceService tieringPriceService;
    private final AccessControlHelper accessControlHelper;

    @Transactional
    public OrderResponse createRetailOrder(OrderB2CRequest request, Authentication authentication) {
        Authentication effectiveAuth = authentication != null
                ? authentication
                : SecurityContextHolder.getContext().getAuthentication();
        if (effectiveAuth == null || !effectiveAuth.isAuthenticated() || effectiveAuth.getName() == null) {
            throw new AccessDeniedException("Anda harus masuk terlebih dahulu untuk membuat pesanan.");
        }
        if (accessControlHelper.isAdmin(effectiveAuth)) {
            throw new AccessDeniedException(
                    "Akun ADMIN tidak dapat melakukan checkout pesanan. Gunakan akun pelanggan B2C atau B2B.");
        }

        String email = effectiveAuth.getName();
        Customer customer = customerRepository.findByEmail(email)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Customer dengan email " + email + " tidak ditemukan"));

        if (!Boolean.TRUE.equals(customer.getIsActive())) {
            throw new AccessDeniedException("Akun Anda sedang nonaktif dan tidak dapat membuat pesanan.");
        }

        String normalizedAkun = customer.getTipeAkun() != null
                ? customer.getTipeAkun().trim().toUpperCase(Locale.ROOT)
                : "";
        if (!Set.of("B2C", "B2B").contains(normalizedAkun)) {
            throw new AccessDeniedException(
                    "Akun bertipe " + customer.getTipeAkun() + " tidak diizinkan melakukan checkout pesanan.");
        }

        // Agregasi item duplikat & urutkan idProduk deterministik (TreeMap) sebelum melakukan locking FEFO
        Map<String, Integer> aggregatedQtyByProduct = aggregateOrderItems(request);

        List<OrderItem> orderItems = new ArrayList<>();
        BigDecimal totalTagihan = BigDecimal.ZERO;

        Order order = Order.builder()
                .customer(customer)
                .tipeOrder(TIPE_B2C)
                .status(OrderStatusMachine.MENUNGGU_PEMBAYARAN)
                .ongkir(BigDecimal.ZERO)
                .catatan(request.catatan())
                .build();

        for (Map.Entry<String, Integer> entry : aggregatedQtyByProduct.entrySet()) {
            String productId = entry.getKey();
            int totalQty = entry.getValue();

            Product product = productRepository.findById(productId)
                    .orElseThrow(() -> new EntityNotFoundException(
                            "Produk dengan id " + productId + " tidak ditemukan"));

            if (!Boolean.TRUE.equals(product.getIsActive())) {
                throw new IllegalArgumentException(
                        "Produk '" + product.getNamaProduk() + "' sedang tidak aktif dan tidak dapat dipesan.");
            }

            TieringPriceService.B2BCheckoutResult checkoutResult = tieringPriceService
                    .executeFefoBlendedPricing(customer, product, totalQty);

            for (TieringPriceService.BatchDeduction deduction : checkoutResult.deductedBatches()) {
                OrderItem item = OrderItem.builder()
                        .order(order)
                        .productBatch(deduction.batch())
                        .quantity(deduction.quantityDeducted())
                        .hargaSatuanSnapshot(deduction.rawUnitPrice())
                        .hargaModalSatuan(OrderItem.resolveHargaModalSatuan(deduction.batch()))
                        .subtotalItem(deduction.rawSubtotal())
                        .build();

                orderItems.add(item);
                totalTagihan = totalTagihan.add(deduction.rawSubtotal());
            }
        }

        order.setItems(orderItems);
        order.setTotalTagihan(totalTagihan);

        Order saved = orderRepository.save(order);
        return toResponse(saved);
    }

    private Map<String, Integer> aggregateOrderItems(OrderB2CRequest request) {
        if (request == null || request.items() == null || request.items().isEmpty()) {
            throw new IllegalArgumentException("Minimal 1 item di keranjang.");
        }
        Map<String, Integer> aggregated = new TreeMap<>();
        for (OrderItemRequest itemReq : request.items()) {
            if (itemReq == null || itemReq.idProduk() == null || itemReq.idProduk().isBlank()) {
                throw new IllegalArgumentException("idProduk wajib diisi.");
            }
            if (itemReq.quantity() == null || itemReq.quantity() < 1) {
                throw new IllegalArgumentException("quantity minimal 1.");
            }
            String normalizedId = itemReq.idProduk().trim();
            try {
                aggregated.merge(normalizedId, itemReq.quantity(), Math::addExact);
            } catch (ArithmeticException ex) {
                throw new IllegalArgumentException("Total kuantitas untuk produk " + normalizedId + " melebihi batas maksimum.");
            }
        }
        return aggregated;
    }

    private OrderResponse toResponse(Order order) {
        List<OrderItem> items = order.getItems() != null ? order.getItems() : List.of();
        List<OrderItemResponse> itemResponses = items.stream()
                .map(item -> {
                    ProductBatch batch = item.getProductBatch();
                    Product product = batch != null ? batch.getProduct() : null;
                    BigDecimal hargaAsli = product != null ? product.getHargaEceran() : null;
                    BigDecimal hargaSnapshot = item.getHargaSatuanSnapshot();
                    BigDecimal diskonPct = BigDecimal.ZERO;
                    if (hargaAsli != null && hargaAsli.compareTo(BigDecimal.ZERO) > 0
                            && hargaSnapshot != null && hargaSnapshot.compareTo(hargaAsli) < 0) {
                        diskonPct = hargaAsli.subtract(hargaSnapshot)
                                .multiply(BigDecimal.valueOf(100))
                                .divide(hargaAsli, 0, RoundingMode.HALF_UP);
                    }
                    String ketPromo = resolveKeteranganPromo(product, batch, hargaAsli, hargaSnapshot, diskonPct);
                    return new OrderItemResponse(
                            item.getIdOrderItem(),
                            product != null ? product.getIdProduk() : null,
                            product != null ? product.getNamaProduk() : "Produk Arsip",
                            batch != null ? batch.getIdProdBatch() : null,
                            item.getQuantity(),
                            hargaAsli,
                            hargaSnapshot,
                            diskonPct,
                            ketPromo,
                            item.getSubtotalItem());
                })
                .toList();

        return new OrderResponse(
                order.getIdOrder(),
                order.getCustomer() != null ? order.getCustomer().getIdUser() : null,
                order.getTipeOrder(),
                order.getStatus(),
                order.getOngkir(),
                order.getTotalTagihan(),
                order.getCatatan(),
                itemResponses,
                order.getCreatedAt());
    }

    private String resolveKeteranganPromo(
            Product product,
            ProductBatch batch,
            BigDecimal hargaAsli,
            BigDecimal hargaSnapshot,
            BigDecimal diskonPct) {
        if (hargaAsli == null || hargaSnapshot == null || hargaSnapshot.compareTo(hargaAsli) >= 0) {
            return "Harga Normal";
        }
        if (product != null && batch != null) {
            TieringPriceService.BatchPriceEvaluation batchEval = tieringPriceService.evaluateBatchPrice(product, batch);
            if (batchEval.isDealBatch() && hargaSnapshot.compareTo(batchEval.hargaEfektif()) == 0
                    && batchEval.labelDeal() != null) {
                return batchEval.labelDeal();
            }
        }
        return "Harga Grosir / Diskon (-" + diskonPct.stripTrailingZeros().toPlainString() + "%)";
    }
}
