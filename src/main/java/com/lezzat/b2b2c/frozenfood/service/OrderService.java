package com.lezzat.b2b2c.frozenfood.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.lezzat.b2b2c.frozenfood.dto.request.OrderRequest;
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
import com.lezzat.b2b2c.frozenfood.service.core.FefoInventoryService;
import com.lezzat.b2b2c.frozenfood.service.core.OrderStatusMachine;

import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class OrderService {

    private final OrderRepository orderRepository;
    private final CustomerRepository customerRepository;
    private final ProductRepository productRepository;
    private final TieringPriceService tieringPriceService;
    private final FefoInventoryService fefoInventoryService;
    private final AccessControlHelper accessControlHelper;

    @Transactional
    public OrderResponse createOrder(OrderRequest request) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated() || authentication.getName() == null) {
            throw new AccessDeniedException("Anda harus masuk terlebih dahulu untuk membuat pesanan.");
        }

        if (accessControlHelper.isAdmin(authentication)) {
            throw new AccessDeniedException("Akun ADMIN tidak dapat melakukan checkout pesanan. Gunakan akun pelanggan B2C atau B2B.");
        }

        String email = authentication.getName();
        Customer customer = customerRepository.findByEmail(email)
                .orElseThrow(() -> new EntityNotFoundException("Customer dengan email " + email + " tidak ditemukan"));

        if (!Boolean.TRUE.equals(customer.getIsActive())) {
            throw new AccessDeniedException("Akun Anda sedang nonaktif dan tidak dapat membuat pesanan.");
        }

        String tipeOrder = customer.getTipeAkun() != null
                ? customer.getTipeAkun().trim().toUpperCase(Locale.ROOT)
                : "";
        if (!Set.of("B2C", "B2B").contains(tipeOrder)) {
            throw new AccessDeniedException("Akun bertipe " + customer.getTipeAkun() + " tidak diizinkan melakukan checkout pesanan.");
        }

        // Agregasi item duplikat & urutkan idProduk secara deterministik (TreeMap) agar lock FEFO bebas deadlock
        Map<String, Integer> aggregatedQtyByProduct = aggregateOrderItems(request);

        Order order = Order.builder()
                .customer(customer)
                .tipeOrder(tipeOrder)
                .status(OrderStatusMachine.MENUNGGU_PEMBAYARAN)
                .ongkir(BigDecimal.ZERO)
                .catatan(request.getCatatan())
                .items(new ArrayList<>())
                .totalTagihan(BigDecimal.ZERO)
                .build();

        BigDecimal grandTotal = BigDecimal.ZERO;

        for (Map.Entry<String, Integer> entry : aggregatedQtyByProduct.entrySet()) {
            String productId = entry.getKey();
            int totalQty = entry.getValue();

            Product product = productRepository.findById(productId)
                    .orElseThrow(() -> new EntityNotFoundException("Produk dengan ID " + productId + " tidak ditemukan"));
            if (!Boolean.TRUE.equals(product.getIsActive())) {
                throw new IllegalArgumentException("Produk '" + product.getNamaProduk() + "' sedang tidak aktif dan tidak dapat dipesan.");
            }

            TieringPriceService.B2BCheckoutResult checkoutResult = tieringPriceService.executeFefoBlendedPricing(
                    customer,
                    product,
                    totalQty
            );

            for (TieringPriceService.BatchDeduction deduction : checkoutResult.deductedBatches()) {
                BigDecimal hargaSatuanBatch = deduction.rawUnitPrice();
                BigDecimal subtotalItem = deduction.rawSubtotal();

                OrderItem orderItem = OrderItem.builder()
                        .order(order)
                        .productBatch(deduction.batch())
                        .quantity(deduction.quantityDeducted())
                        .hargaSatuanSnapshot(hargaSatuanBatch)
                        .hargaModalSatuan(OrderItem.resolveHargaModalSatuan(deduction.batch()))
                        .subtotalItem(subtotalItem)
                        .build();

                order.getItems().add(orderItem);
                grandTotal = grandTotal.add(subtotalItem);
            }
        }

        order.setTotalTagihan(grandTotal.add(order.getOngkir()));
        Order savedOrder = orderRepository.save(order);
        return toResponse(savedOrder);
    }

    @Transactional(readOnly = true)
    public List<OrderResponse> getMyOrders() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        String email = authentication.getName();

        Customer customer = customerRepository.findByEmail(email)
                .orElseThrow(() -> new EntityNotFoundException("Customer dengan email " + email + " tidak ditemukan"));

        return orderRepository.findByCustomerIdUserWithItems(customer.getIdUser())
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public OrderResponse getOrderById(UUID idOrder, Authentication authentication) {
        Order order = orderRepository.findByIdWithItems(idOrder)
                .orElseThrow(() -> new EntityNotFoundException("Order dengan ID " + idOrder + " tidak ditemukan"));
        accessControlHelper.assertOrderOwnerOrAdmin(order, authentication);
        return toResponse(order);
    }

    @Transactional(readOnly = true)
    public List<OrderResponse> getAllOrders(String tipeOrder, String status) {
        return orderRepository.findAllWithItems().stream()
                .filter(o -> tipeOrder == null || tipeOrder.isBlank() || tipeOrder.equalsIgnoreCase(o.getTipeOrder()))
                .filter(o -> status == null || status.isBlank() || status.equalsIgnoreCase(o.getStatus()))
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public OrderResponse updateOrderStatus(UUID idOrder, String status) {
        String targetStatus = OrderStatusMachine.normalisasi(status);

        Order order = orderRepository.findByIdForUpdate(idOrder)
                .orElseThrow(() -> new EntityNotFoundException("Order dengan ID " + idOrder + " tidak ditemukan"));

        boolean changed = OrderStatusMachine.validasiTransisi(order.getStatus(), targetStatus);
        if (!changed) {
            return toResponse(order);
        }

        order.setStatus(targetStatus);
        Order saved = orderRepository.save(order);

        if (OrderStatusMachine.DIBATALKAN.equals(targetStatus)) {
            fefoInventoryService.restoreStockForOrder(saved);
        }

        return toResponse(saved);
    }

    private Map<String, Integer> aggregateOrderItems(OrderRequest request) {
        if (request == null || request.getItems() == null || request.getItems().isEmpty()) {
            throw new IllegalArgumentException("Daftar pesanan tidak boleh kosong.");
        }
        Map<String, Integer> aggregated = new TreeMap<>();
        for (OrderRequest.ItemRequest itemReq : request.getItems()) {
            if (itemReq == null || itemReq.getIdProduk() == null || itemReq.getIdProduk().isBlank()) {
                throw new IllegalArgumentException("ID Produk tidak boleh kosong.");
            }
            if (itemReq.getQuantity() < 1) {
                throw new IllegalArgumentException("Kuantitas minimal 1.");
            }
            String normalizedId = itemReq.getIdProduk().trim();
            try {
                aggregated.merge(normalizedId, itemReq.getQuantity(), Math::addExact);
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
