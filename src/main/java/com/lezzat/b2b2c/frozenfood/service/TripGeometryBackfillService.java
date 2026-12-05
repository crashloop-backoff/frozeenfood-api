package com.lezzat.b2b2c.frozenfood.service;

import com.lezzat.b2b2c.frozenfood.entity.Delivery;
import com.lezzat.b2b2c.frozenfood.entity.DeliveryTrip;
import com.lezzat.b2b2c.frozenfood.entity.TripStatus;
import com.lezzat.b2b2c.frozenfood.repository.DeliveryTripRepository;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryProperties;
import com.lezzat.b2b2c.frozenfood.service.core.RouteDistanceClient;
import com.lezzat.b2b2c.frozenfood.service.core.RouteDistanceClient.GeoJsonLineString;
import com.lezzat.b2b2c.frozenfood.service.core.RouteDistanceClient.TitikKoordinat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pengisian otomatis (backfill) geometri garis rute OSRM untuk trip lama yang belum memiliki
 * `garis_rute_json`.
 *
 * Aturan keamanan:
 * - Hanya mengisi trip dengan garisRute null, status bukan DIBATALKAN, >= 1 stop berkoordinat valid,
 *   dan `lezzat.delivery.routing.enabled=true`.
 * - Tidak pernah memanggil OSRM untuk trip yang sudah memiliki garis rute valid.
 * - Maksimal `lezzat.delivery.routing.backfill-max-per-request` (default 3) trip per permintaan.
 * - Tidak mencoba ulang trip yang gagal dalam 5 menit terakhir (penanda waktu di memori).
 * - Tidak pernah melempar exception ke pemanggil dan tidak mengubah jarak, durasi, ETA, maupun urutan stop.
 */
@Service
public class TripGeometryBackfillService {

    static final Duration COOLDOWN_GAGAL = Duration.ofMinutes(5);

    private static final Logger log = LoggerFactory.getLogger(TripGeometryBackfillService.class);

    private final DeliveryTripRepository deliveryTripRepository;
    private final RouteDistanceClient routeDistanceClient;
    private final DeliveryProperties props;
    private final Clock clock;
    private final ConcurrentHashMap<UUID, Instant> gagalTerakhirPerTrip = new ConcurrentHashMap<>();

    public TripGeometryBackfillService(
            DeliveryTripRepository deliveryTripRepository,
            RouteDistanceClient routeDistanceClient,
            DeliveryProperties props,
            Clock clock
    ) {
        this.deliveryTripRepository = deliveryTripRepository;
        this.routeDistanceClient = routeDistanceClient;
        this.props = props;
        this.clock = clock;
    }

    /**
     * Melakukan backfill geometri untuk satu trip bila memenuhi syarat.
     */
    @Transactional
    public void backfillJikaPerlu(DeliveryTrip trip, Collection<Delivery> stops) {
        if (trip == null || trip.getIdTrip() == null) {
            return;
        }
        List<Delivery> stopList = stops == null ? List.of() : List.copyOf(stops);
        backfillJikaPerlu(List.of(trip), Map.of(trip.getIdTrip(), stopList));
    }

    /**
     * Melakukan backfill geometri untuk daftar trip secara transaksional, dibatasi maksimal
     * `lezzat.delivery.routing.backfill-max-per-request` percobaan OSRM per permintaan.
     */
    @Transactional
    public void backfillJikaPerlu(List<DeliveryTrip> trips, Map<UUID, List<Delivery>> stopsByTrip) {
        if (trips == null || trips.isEmpty() || props == null || props.getRouting() == null) {
            return;
        }
        if (!props.getRouting().isEnabled()) {
            return;
        }
        int batasPerRequest = Math.max(0, props.getRouting().getBackfillMaxPerRequest());
        if (batasPerRequest == 0) {
            return;
        }

        Instant now = clock.instant();
        TitikKoordinat titikToko = new TitikKoordinat(
                props.getStore().getLatitude(), props.getStore().getLongitude());

        int jumlahPercobaan = 0;
        for (DeliveryTrip trip : trips) {
            if (jumlahPercobaan >= batasPerRequest) {
                break;
            }
            if (!layakUntukBackfill(trip, now)) {
                continue;
            }

            List<Delivery> stops = stopsByTrip == null
                    ? List.of()
                    : stopsByTrip.getOrDefault(trip.getIdTrip(), List.of());
            List<TitikKoordinat> titikTrip = bangunTitikPulangPergi(titikToko, stops);
            if (titikTrip.size() < 3) {
                continue;
            }

            jumlahPercobaan++;
            cobaIsiGarisRute(trip, titikTrip, now);
        }
    }

    private boolean layakUntukBackfill(DeliveryTrip trip, Instant now) {
        if (trip == null || trip.getIdTrip() == null) {
            return false;
        }
        if (trip.getStatus() == TripStatus.DIBATALKAN) {
            return false;
        }
        if (RouteDistanceClient.deserializeGarisRute(trip.getGarisRuteJson()) != null) {
            return false;
        }
        Instant gagalTerakhir = gagalTerakhirPerTrip.get(trip.getIdTrip());
        if (gagalTerakhir != null) {
            if (Duration.between(gagalTerakhir, now).compareTo(COOLDOWN_GAGAL) < 0) {
                return false;
            }
            gagalTerakhirPerTrip.remove(trip.getIdTrip(), gagalTerakhir);
        }
        return true;
    }

    private void cobaIsiGarisRute(DeliveryTrip trip, List<TitikKoordinat> titikTrip, Instant now) {
        UUID idTrip = trip.getIdTrip();
        try {
            GeoJsonLineString geom = routeDistanceClient.route(titikTrip);
            String serialized = RouteDistanceClient.serializeGeometry(geom);
            if (serialized == null) {
                gagalTerakhirPerTrip.put(idTrip, now);
                log.warn("Backfill garis rute trip {} gagal (geometri kosong), ditunda {} menit",
                        idTrip, COOLDOWN_GAGAL.toMinutes());
                return;
            }
            gagalTerakhirPerTrip.remove(idTrip);
            trip.setGarisRuteJson(serialized);
            deliveryTripRepository.save(trip);
            log.info("Backfill garis rute trip {} berhasil disimpan ({} koordinat)",
                    idTrip, geom.coordinates().size());
        } catch (Exception ex) {
            gagalTerakhirPerTrip.put(idTrip, now);
            log.warn("Backfill garis rute trip {} gagal ({}), ditunda {} menit",
                    idTrip, ex.toString(), COOLDOWN_GAGAL.toMinutes());
        }
    }

    private static List<TitikKoordinat> bangunTitikPulangPergi(
            TitikKoordinat titikToko,
            List<Delivery> stops
    ) {
        if (stops == null || stops.isEmpty()) {
            return List.of();
        }
        List<Delivery> terurut = new ArrayList<>(stops);
        terurut.sort(Comparator.comparing(
                Delivery::getUrutanStop, Comparator.nullsLast(Comparator.naturalOrder())));

        List<TitikKoordinat> titik = new ArrayList<>(terurut.size() + 2);
        titik.add(titikToko);
        for (Delivery d : terurut) {
            if (d != null && d.getLatitudeTujuan() != null && d.getLongitudeTujuan() != null
                    && Double.isFinite(d.getLatitudeTujuan()) && Double.isFinite(d.getLongitudeTujuan())) {
                titik.add(new TitikKoordinat(d.getLatitudeTujuan(), d.getLongitudeTujuan()));
            }
        }
        titik.add(titikToko);
        return titik;
    }
}
