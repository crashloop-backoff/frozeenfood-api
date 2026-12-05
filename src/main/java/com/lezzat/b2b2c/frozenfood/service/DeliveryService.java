package com.lezzat.b2b2c.frozenfood.service;

import com.lezzat.b2b2c.frozenfood.dto.request.DeliveryEstimateRequest;
import com.lezzat.b2b2c.frozenfood.dto.request.DeliveryKonfirmasiRequest;
import com.lezzat.b2b2c.frozenfood.dto.request.DeliveryRequest;
import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryEstimateResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryResponse;
import com.lezzat.b2b2c.frozenfood.entity.Delivery;
import com.lezzat.b2b2c.frozenfood.entity.Order;
import com.lezzat.b2b2c.frozenfood.entity.Product;
import com.lezzat.b2b2c.frozenfood.exception.DuplicateDeliveryException;
import com.lezzat.b2b2c.frozenfood.exception.InvalidDeliveryStatusException;
import com.lezzat.b2b2c.frozenfood.repository.DeliveryRepository;
import com.lezzat.b2b2c.frozenfood.repository.OrderRepository;
import com.lezzat.b2b2c.frozenfood.repository.PaymentRepository;
import com.lezzat.b2b2c.frozenfood.repository.ProductRepository;
import com.lezzat.b2b2c.frozenfood.security.AccessControlHelper;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryPlanner;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryProperties;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryStatusMachine;
import com.lezzat.b2b2c.frozenfood.service.core.MuatanCalculator.ItemMuatan;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * DeliveryService hanya BACA Order (milik Moreno), tidak mengubahnya.
 * Ongkir disimpan di Delivery saja; integrasi ke total Order/nota = koordinasi
 * tim.
 * Waktu "pesan" untuk batas jam 15.00 memakai waktu pengiriman dibuat
 * (proxy; ganti ke Order.createdAt bila tipenya sudah dipastikan).
 */
@Service
@RequiredArgsConstructor
public class DeliveryService {

    private final DeliveryRepository deliveryRepository;
    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final ProductRepository productRepository;
    private final DeliveryPlanner planner;
    private final DeliveryProperties props;
    private final DeliverySlotService deliverySlotService;
    private final AccessControlHelper accessControlHelper;

    private ZonedDateTime sekarang() {
        return ZonedDateTime.now(ZoneId.of(props.getSchedule().getZone()));
    }

    /** Pratinjau: tidak menyimpan apa pun. */
    @Transactional(readOnly = true)
    public DeliveryEstimateResponse estimate(DeliveryEstimateRequest req, Authentication authentication) {
        List<ItemMuatan> items;
        if (req.idOrder() != null) {
            Order order = findOrder(req.idOrder());
            accessControlHelper.assertOrderOwnerOrAdmin(order, authentication);
            items = itemsDariOrder(order);
        } else {
            items = new ArrayList<>();
            if (req.items() != null) {
                for (DeliveryEstimateRequest.Item it : req.items()) {
                    Product p = productRepository.findById(it.idProduk())
                            .orElseThrow(() -> new EntityNotFoundException(
                                    "Produk dengan id " + it.idProduk() + " tidak ditemukan"));
                    items.add(new ItemMuatan(p.getNamaProduk(), p.getBerat(), p.getVolume(), it.quantity()));
                }
            }
        }
        return planner.rencanakan(req.latitudeTujuan(), req.longitudeTujuan(), items, sekarang());
    }

    @Transactional
    public DeliveryResponse createDelivery(DeliveryRequest request, Authentication authentication) {
        Order order = findOrder(request.idOrder());
        accessControlHelper.assertOrderOwnerOrAdmin(order, authentication);
        if (deliveryRepository.findByOrder_IdOrder(request.idOrder()).isPresent()) {
            throw new DuplicateDeliveryException("Order " + request.idOrder() + " sudah memiliki pengiriman");
        }
        assertOrderHasNoPayment(order.getIdOrder(),
                "Pengiriman tidak dapat dibuat karena pembayaran untuk pesanan ini sudah dibuat.");

        DeliverySlotService.SlotTervalidasi slot = deliverySlotService.validasiSlotCheckout(
                request.slotMulai(), request.slotSelesai());

        DeliveryEstimateResponse plan = planner.rencanakan(
                request.latitudeTujuan(), request.longitudeTujuan(), itemsDariOrder(order), sekarang());

        boolean pihakKetiga = plan.perluKonfirmasiAdmin();
        String metode = pihakKetiga ? "PIHAK_KETIGA" : (plan.jadwalHariIni() ? "SAMEDAY" : "TERJADWAL");
        String alasanMode = (plan.alasan() != null && !plan.alasan().isEmpty()) ? plan.alasan().get(0) : null;
        LocalDateTime now = LocalDateTime.now();

        Delivery delivery = Delivery.builder()
                .order(order)
                .alamatTujuan(request.alamatTujuan())
                .jarak(plan.jarakKm().floatValue())
                .metodeDeliv(metode)
                .statusDelivery(pihakKetiga ? DeliveryStatusMachine.MENUNGGU_KONFIRMASI_ADMIN
                        : DeliveryStatusMachine.MENUNGGU_PICKUP)
                .pelaksana(plan.pelaksana())
                .ongkir(pihakKetiga ? java.math.BigDecimal.ZERO.setScale(2) : plan.ongkir())
                .sumberJarak(plan.sumberJarak())
                .estimasiTiba(plan.estimasiTiba())
                .alasanKeputusan(String.join("; ", plan.alasan()))
                .alasanMode(alasanMode)
                .latitudeTujuan(request.latitudeTujuan())
                .longitudeTujuan(request.longitudeTujuan())
                .slotMulai(slot != null ? slot.slotMulai() : null)
                .slotSelesai(slot != null ? slot.slotSelesai() : null)
                .updatedAt(now)
                .build();
        Delivery saved = deliveryRepository.save(delivery);
        syncOrderOngkir(order, saved.getOngkir());
        return toResponse(saved);
    }

    @Transactional(readOnly = true)
    public List<DeliveryResponse> getAllDeliveries(String statusDelivery) {
        return deliveryRepository.findAll().stream()
                .filter(d -> statusDelivery == null || statusDelivery.isBlank()
                        || statusDelivery.equalsIgnoreCase(d.getStatusDelivery()))
                .sorted((a, b) -> {
                    if (a.getCreatedAt() == null && b.getCreatedAt() == null)
                        return 0;
                    if (a.getCreatedAt() == null)
                        return 1;
                    if (b.getCreatedAt() == null)
                        return -1;
                    return b.getCreatedAt().compareTo(a.getCreatedAt());
                })
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public DeliveryResponse getById(UUID idDelivery, Authentication authentication) {
        Delivery delivery = findOrThrow(idDelivery);
        accessControlHelper.assertOrderOwnerOrAdmin(delivery.getOrder(), authentication);
        return toResponse(delivery);
    }

    @Transactional(readOnly = true)
    public DeliveryResponse getByOrderId(UUID idOrder, Authentication authentication) {
        Order order = findOrder(idOrder);
        accessControlHelper.assertOrderOwnerOrAdmin(order, authentication);
        return toResponse(deliveryRepository.findByOrder_IdOrder(idOrder)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Delivery untuk order " + idOrder + " tidak ditemukan")));
    }

    @Transactional
    public DeliveryResponse updateStatus(UUID idDelivery, String statusBaru) {
        Delivery d = findOrThrow(idDelivery);
        String target = DeliveryStatusMachine.normalisasi(statusBaru);
        DeliveryStatusMachine.validasiTransisi(d.getStatusDelivery(), target);
        if (DeliveryStatusMachine.MENUNGGU_KONFIRMASI_ADMIN.equals(d.getStatusDelivery())
                && DeliveryStatusMachine.MENUNGGU_PICKUP.equals(target)) {
            throw new InvalidDeliveryStatusException(
                    "Pengiriman pihak ketiga harus dikonfirmasi lewat PATCH /api/deliveries/{id}/konfirmasi-admin "
                            + "(isi ongkir dan nama pengantar)");
        }
        d.setStatusDelivery(target);
        d.setUpdatedAt(LocalDateTime.now());
        if (d.getOrder() != null) {
            Order order = d.getOrder();
            if ("TERKIRIM".equals(target)) {
                order.setStatus("SELESAI");
                orderRepository.save(order);
            } else if ("DALAM_PERJALANAN".equals(target)) {
                if ("DIBAYAR".equalsIgnoreCase(order.getStatus())
                        || "LUNAS".equalsIgnoreCase(order.getStatus())
                        || "DIPROSES".equalsIgnoreCase(order.getStatus())) {
                    order.setStatus("DIKIRIM");
                    orderRepository.save(order);
                }
            } else if ("DISIAPKAN".equals(target)) {
                if ("DIBAYAR".equalsIgnoreCase(order.getStatus()) || "LUNAS".equalsIgnoreCase(order.getStatus())) {
                    order.setStatus("DIPROSES");
                    orderRepository.save(order);
                }
            }
        }
        return toResponse(d);
    }

    /**
     * Owner/admin: isi ongkir pihak ketiga manual, lalu lanjut ke MENUNGGU_PICKUP.
     */
    @Transactional
    public DeliveryResponse konfirmasiAdmin(UUID idDelivery, DeliveryKonfirmasiRequest req) {
        Delivery d = findOrThrow(idDelivery);
        if (!DeliveryStatusMachine.MENUNGGU_KONFIRMASI_ADMIN.equals(d.getStatusDelivery())) {
            throw new InvalidDeliveryStatusException(
                    "Konfirmasi admin hanya untuk pengiriman berstatus MENUNGGU_KONFIRMASI_ADMIN (saat ini: "
                            + d.getStatusDelivery() + ")");
        }
        Order order = d.getOrder();
        if (order != null && order.getIdOrder() != null) {
            order = orderRepository.findByIdForUpdate(order.getIdOrder()).orElse(order);
            assertOrderHasNoPayment(order.getIdOrder(),
                    "Ongkos kirim tidak dapat diubah karena pembayaran untuk pesanan ini sudah dibuat atau sudah lunas.");
        }
        d.setOngkir(req.ongkir().setScale(2, java.math.RoundingMode.HALF_UP));
        d.setNamaPengantar(req.namaPengantar().trim());
        d.setStatusDelivery(DeliveryStatusMachine.MENUNGGU_PICKUP);
        d.setUpdatedAt(LocalDateTime.now());
        if (order != null) {
            syncOrderOngkir(order, d.getOngkir());
        }
        return toResponse(d);
    }

    private void assertOrderHasNoPayment(UUID idOrder, String message) {
        if (paymentRepository != null && !paymentRepository.findByOrder_IdOrder(idOrder).isEmpty()) {
            throw new IllegalStateException(message);
        }
    }

    @Transactional
    public DeliveryResponse setPengantar(UUID idDelivery, String nama) {
        Delivery d = findOrThrow(idDelivery);
        if (DeliveryStatusMachine.statusAkhir(d.getStatusDelivery())) {
            throw new InvalidDeliveryStatusException(
                    "Pengiriman berstatus " + d.getStatusDelivery() + " tidak dapat diubah lagi");
        }
        d.setNamaPengantar(nama.trim());
        d.setUpdatedAt(LocalDateTime.now());
        return toResponse(d);
    }

    private List<ItemMuatan> itemsDariOrder(Order order) {
        List<ItemMuatan> items = new ArrayList<>();
        order.getItems().forEach(it -> {
            Product p = it.getProductBatch().getProduct();
            items.add(new ItemMuatan(p.getNamaProduk(), p.getBerat(), p.getVolume(), it.getQuantity()));
        });
        return items;
    }

    private void syncOrderOngkir(Order order, java.math.BigDecimal ongkir) {
        java.math.BigDecimal subtotal = order.getItems().stream()
                .map(it -> it.getSubtotalItem() != null ? it.getSubtotalItem() : java.math.BigDecimal.ZERO)
                .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
        order.setOngkir(ongkir);
        order.setTotalTagihan(subtotal.add(ongkir));
        orderRepository.save(order);
    }

    private Order findOrder(UUID id) {
        return orderRepository.findById(id).orElseThrow(
                () -> new EntityNotFoundException("Order dengan id " + id + " tidak ditemukan"));
    }

    private Delivery findOrThrow(UUID id) {
        return deliveryRepository.findById(id).orElseThrow(
                () -> new EntityNotFoundException("Delivery dengan id " + id + " tidak ditemukan"));
    }

    private DeliveryResponse toResponse(Delivery d) {
        return new DeliveryResponse(d.getIdDelivery(), d.getOrder().getIdOrder(), d.getAlamatTujuan(),
                d.getJarak(), d.getMetodeDeliv(), d.getStatusDelivery(), d.getCreatedAt(), d.getUpdatedAt(),
                d.getPelaksana(), d.getOngkir(), d.getSumberJarak(), d.getEstimasiTiba(),
                d.getNamaPengantar(), d.getAlasanKeputusan(),
                d.getLatitudeTujuan(), d.getLongitudeTujuan(), d.getAlasanMode());
    }
}
