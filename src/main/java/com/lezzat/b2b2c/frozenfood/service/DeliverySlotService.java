package com.lezzat.b2b2c.frozenfood.service;

import com.lezzat.b2b2c.frozenfood.dto.response.DeliverySlotResponse;
import com.lezzat.b2b2c.frozenfood.entity.Delivery;
import com.lezzat.b2b2c.frozenfood.exception.InvalidDeliveryRouteException;
import com.lezzat.b2b2c.frozenfood.repository.DeliveryRepository;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryProperties;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryStatusMachine;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Manajemen jendela waktu (slot) pengiriman berbasis konfigurasi jam operasional
 * lezzat.delivery.schedule (tanpa menduplikasi konfigurasi jam buka/tutup).
 */
@Service
@RequiredArgsConstructor
public class DeliverySlotService {

    private static final DateTimeFormatter JAM_MENIT = DateTimeFormatter.ofPattern("HH:mm");

    private final DeliveryRepository deliveryRepository;
    private final DeliveryProperties props;
    private final Clock clock;

    public record SlotWindow(Instant slotMulai, Instant slotSelesai, String label) {
    }

    public record SlotTervalidasi(Instant slotMulai, Instant slotSelesai) {
    }

    /**
     * Daftar slot pengiriman untuk tanggal tertentu (WIB) beserta sisa kuota dan status ketersediaan.
     */
    @Transactional(readOnly = true)
    public List<DeliverySlotResponse> daftarSlot(LocalDate tanggal) {
        ZoneId zone = zoneId();
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        LocalDate targetTanggal = tanggal != null ? tanggal : LocalDate.ofInstant(now, zone);

        DeliveryProperties.Schedule schedule = props.getSchedule();
        DeliveryProperties.Motor motor = props.getMotor();
        DeliveryProperties.AutoBatch autoBatch = props.getAutoBatch();

        List<SlotWindow> windows = generateSlotsForDate(
                targetTanggal, schedule.getOpen(), schedule.getClose(),
                autoBatch.getSlotDurationHours(), zone);

        if (windows.isEmpty()) {
            return List.of();
        }

        Instant awalHari = targetTanggal.atStartOfDay(zone).toInstant();
        Instant akhirHari = targetTanggal.plusDays(1).atStartOfDay(zone).toInstant();
        List<Delivery> terpesan = deliveryRepository.findActiveWithSlotInRange(
                awalHari, akhirHari, DeliveryStatusMachine.DIBATALKAN);

        Map<String, Integer> terpakaiPerSlot = new HashMap<>();
        for (Delivery d : terpesan) {
            if (d.getSlotMulai() != null && d.getSlotSelesai() != null) {
                String key = slotKey(d.getSlotMulai(), d.getSlotSelesai());
                terpakaiPerSlot.merge(key, 1, Integer::sum);
            }
        }

        int kapasitas = Math.max(1, autoBatch.getSlotCapacity());
        int minLeadMinutes = Math.max(0, motor.getPrepMinutes()) + Math.max(0, autoBatch.getSlotLeadBufferMinutes());

        List<DeliverySlotResponse> hasil = new ArrayList<>(windows.size());
        for (SlotWindow w : windows) {
            int terpakai = terpakaiPerSlot.getOrDefault(slotKey(w.slotMulai(), w.slotSelesai()), 0);
            int sisaKuota = Math.max(0, kapasitas - terpakai);
            boolean waktuOk = slotMemenuhiBatasWaktu(w.slotMulai(), now, minLeadMinutes);
            boolean tersedia = waktuOk && sisaKuota > 0;
            String alasan = null;
            if (!waktuOk) {
                alasan = "Slot sudah lewat atau kurang dari " + minLeadMinutes + " menit dari sekarang";
            } else if (sisaKuota <= 0) {
                alasan = "Kuota slot pengiriman sudah penuh";
            }
            hasil.add(new DeliverySlotResponse(
                    w.slotMulai().atZone(zone).toOffsetDateTime(),
                    w.slotSelesai().atZone(zone).toOffsetDateTime(),
                    w.label(),
                    kapasitas,
                    terpakai,
                    sisaKuota,
                    tersedia,
                    alasan
            ));
        }
        return List.copyOf(hasil);
    }

    /**
     * Memvalidasi slot opsional pada alur checkout pembuatan delivery.
     * Bila keduanya null, mengembalikan null (perilaku lama: kirim secepatnya).
     */
    @Transactional(readOnly = true)
    public SlotTervalidasi validasiSlotCheckout(OffsetDateTime slotMulaiReq, OffsetDateTime slotSelesaiReq) {
        if (slotMulaiReq == null && slotSelesaiReq == null) {
            return null;
        }
        if (slotMulaiReq == null || slotSelesaiReq == null) {
            throw new InvalidDeliveryRouteException("slotMulai dan slotSelesai harus diisi bersamaan");
        }

        ZoneId zone = zoneId();
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant mulai = slotMulaiReq.toInstant().truncatedTo(ChronoUnit.SECONDS);
        Instant selesai = slotSelesaiReq.toInstant().truncatedTo(ChronoUnit.SECONDS);

        if (!selesai.isAfter(mulai)) {
            throw new InvalidDeliveryRouteException("slotSelesai harus lebih lambat dari slotMulai");
        }

        DeliveryProperties.Schedule schedule = props.getSchedule();
        DeliveryProperties.Motor motor = props.getMotor();
        DeliveryProperties.AutoBatch autoBatch = props.getAutoBatch();

        LocalDate tanggalSlot = LocalDate.ofInstant(mulai, zone);
        List<SlotWindow> slotsSah = generateSlotsForDate(
                tanggalSlot, schedule.getOpen(), schedule.getClose(),
                autoBatch.getSlotDurationHours(), zone);

        boolean cocokSlotSah = slotsSah.stream()
                .anyMatch(w -> w.slotMulai().equals(mulai) && w.slotSelesai().equals(selesai));
        if (!cocokSlotSah) {
            throw new InvalidDeliveryRouteException(
                    "Slot pengiriman tidak valid atau di luar jam operasional toko ("
                            + schedule.getOpen().format(JAM_MENIT) + " - "
                            + schedule.getClose().format(JAM_MENIT) + " WIB)");
        }

        int minLeadMinutes = Math.max(0, motor.getPrepMinutes()) + Math.max(0, autoBatch.getSlotLeadBufferMinutes());
        if (!slotMemenuhiBatasWaktu(mulai, now, minLeadMinutes)) {
            throw new InvalidDeliveryRouteException(
                    "Slot pengiriman sudah lewat atau kurang dari " + minLeadMinutes + " menit dari sekarang");
        }

        int kapasitas = Math.max(1, autoBatch.getSlotCapacity());
        long terpakai = deliveryRepository.countActiveBySlot(mulai, selesai, DeliveryStatusMachine.DIBATALKAN);
        if (terpakai >= kapasitas) {
            throw new InvalidDeliveryRouteException("Kuota slot pengiriman yang dipilih sudah penuh");
        }

        return new SlotTervalidasi(mulai, selesai);
    }

    /** Fungsi murni: menghasilkan daftar jendela slot operasional untuk satu tanggal. */
    public static List<SlotWindow> generateSlotsForDate(
            LocalDate tanggal,
            LocalTime open,
            LocalTime close,
            int durationHours,
            ZoneId zone
    ) {
        if (tanggal == null || open == null || close == null || !open.isBefore(close)) {
            return List.of();
        }
        int stepJam = Math.max(1, durationHours);
        List<SlotWindow> windows = new ArrayList<>();
        LocalTime cursor = open;
        while (true) {
            LocalTime akhir = cursor.plusHours(stepJam);
            // Cegah wrap tengah malam atau melewati jam tutup
            if (!akhir.isAfter(cursor) || akhir.isAfter(close)) {
                break;
            }
            Instant mulaiInst = tanggal.atTime(cursor).atZone(zone).toInstant();
            Instant akhirInst = tanggal.atTime(akhir).atZone(zone).toInstant();
            String label = cursor.format(JAM_MENIT) + " - " + akhir.format(JAM_MENIT) + " WIB";
            windows.add(new SlotWindow(mulaiInst, akhirInst, label));
            cursor = akhir;
        }
        return List.copyOf(windows);
    }

    /** Fungsi murni: slot tersedia dari sisi waktu bila slotMulai >= now + (prepMinutes + 30 menit). */
    public static boolean slotMemenuhiBatasWaktu(Instant slotMulai, Instant now, int minLeadMinutes) {
        if (slotMulai == null || now == null) {
            return false;
        }
        Instant batasMinimal = now.plus(Duration.ofMinutes(Math.max(0, minLeadMinutes)));
        return !slotMulai.isBefore(batasMinimal);
    }

    private ZoneId zoneId() {
        String zone = (props != null && props.getSchedule() != null && props.getSchedule().getZone() != null)
                ? props.getSchedule().getZone()
                : "Asia/Jakarta";
        return ZoneId.of(zone);
    }

    private static String slotKey(Instant mulai, Instant selesai) {
        return mulai.truncatedTo(ChronoUnit.SECONDS).toString() + "|" + selesai.truncatedTo(ChronoUnit.SECONDS);
    }
}
