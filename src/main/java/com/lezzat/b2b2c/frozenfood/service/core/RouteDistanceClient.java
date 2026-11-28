package com.lezzat.b2b2c.frozenfood.service.core;

import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryRouteResponse.GarisRute;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Klien jarak & rute jalan ASLI lewat OSRM (Ide 5: hybrid + Rute Kurir). Default NONAKTIF.
 * Gagal / lambat / respons aneh -> Optional.empty(), dan pemanggil otomatis memakai
 * fallback perkiraan Haversine x faktor jalan.
 */
@Component
public class RouteDistanceClient {

    private static final Logger log = LoggerFactory.getLogger(RouteDistanceClient.class);
    private static final Pattern DISTANCE = Pattern.compile("\"routes\"\\s*:\\s*\\[\\s*\\{.*?\"distance\"\\s*:\\s*([0-9]+(?:\\.[0-9]+)?)", Pattern.DOTALL);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final DeliveryProperties props;
    private final HttpClient http;

    public record TitikKoordinat(double latitude, double longitude) {
    }

    public record TripLeg(double distanceMeters, double durationSeconds) {
    }

    public record GeoJsonLineString(String type, List<List<Double>> coordinates) {
    }

    /** Hasil matriks jarak (km) dan durasi (menit) antar titik beserta sumbernya (RUTE_ASLI | PERKIRAAN). */
    public record TableHasil(
            double[][] jarakKm,
            double[][] durasiMenit,
            String sumberRute
    ) {
    }

    public record TripHasil(
            List<Integer> waypointIndices,
            List<TripLeg> legs,
            GeoJsonLineString geometry
    ) {
        /**
         * Mengembalikan daftar indeks titik input sesuai urutan kunjungan pada rute.
         * Contoh: waypoints[0].waypoint_index=0, waypoints[1].waypoint_index=2,
         * waypoints[2].waypoint_index=1 -> urutanInputIndex() = [0, 2, 1].
         */
        public List<Integer> urutanInputIndex() {
            int n = waypointIndices.size();
            Integer[] ordered = new Integer[n];
            for (int inputIdx = 0; inputIdx < n; inputIdx++) {
                ordered[waypointIndices.get(inputIdx)] = inputIdx;
            }
            return List.of(ordered);
        }
    }

    public RouteDistanceClient(DeliveryProperties props) {
        this.props = props;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(props.getRouting().getTimeoutMs()))
                .build();
    }

    public Optional<BigDecimal> jarakKm(double asalLat, double asalLon, double tujuLat, double tujuLon) {
        if (!props.getRouting().isEnabled()) {
            return Optional.empty();
        }
        try {
            String baseUrl = normalizedBaseUrl();
            String url = String.format(Locale.ROOT, "%s/route/v1/driving/%f,%f;%f,%f?overview=false",
                    baseUrl, asalLon, asalLat, tujuLon, tujuLat);
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .header("User-Agent", props.getRouting().getUserAgent())
                    .timeout(Duration.ofMillis(props.getRouting().getTimeoutMs()))
                    .GET().build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                log.warn("OSRM balas status {}, pakai perkiraan", res.statusCode());
                return Optional.empty();
            }
            return parseJarakKm(res.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception e) {
            log.warn("OSRM gagal ({}), pakai perkiraan", e.toString());
            return Optional.empty();
        }
    }

    /**
     * Memanggil OSRM Trip API untuk mengurutkan titik pengantaran pulang-pergi (roundtrip).
     * Titik pertama (index 0) wajib berupa koordinat toko; urutan koordinat ke OSRM = lng,lat.
     */
    public Optional<TripHasil> trip(List<TitikKoordinat> titik) {
        if (!props.getRouting().isEnabled() || titik == null || titik.size() < 2) {
            return Optional.empty();
        }
        try {
            String coords = titik.stream()
                    .map(t -> String.format(Locale.ROOT, "%f,%f", t.longitude(), t.latitude()))
                    .collect(Collectors.joining(";"));
            String url = normalizedBaseUrl()
                    + "/trip/v1/driving/" + coords
                    + "?source=first&roundtrip=true&geometries=geojson&overview=full&steps=false";
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .header("User-Agent", props.getRouting().getUserAgent())
                    .timeout(Duration.ofMillis(props.getRouting().getTimeoutMs()))
                    .GET().build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                log.warn("OSRM trip balas status {}, pakai fallback", res.statusCode());
                return Optional.empty();
            }
            return parseTrip(res.body())
                    .filter(hasil -> hasil.waypointIndices().size() == titik.size());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception e) {
            log.warn("OSRM trip gagal ({}), pakai fallback", e.toString());
            return Optional.empty();
        }
    }

    /**
     * Memanggil OSRM Table API untuk memperoleh matriks jarak (km) dan durasi (menit) antar titik.
     * Titik pertama (indeks 0) adalah toko/gudang. Jumlah titik dibatasi maksimal
     * (lezzat.delivery.auto-batch.max-deliveries + 1) agar menghormati batas OSRM demo publik.
     * Bila routing nonaktif atau OSRM gagal, otomatis fallback ke matriks Haversine x road-distance-factor
     * dengan sumberRute = "PERKIRAAN".
     */
    public TableHasil table(List<TitikKoordinat> titik) {
        if (titik == null || titik.isEmpty()) {
            return new TableHasil(new double[0][0], new double[0][0], "PERKIRAAN");
        }
        int maxTitik = Math.max(1, props.getAutoBatch().getMaxDeliveries()) + 1;
        if (titik.size() > maxTitik) {
            throw new IllegalArgumentException(
                    "Jumlah titik (" + titik.size() + ") melebihi batas maksimal pemanggilan matriks ("
                            + maxTitik + ", termasuk titik toko)");
        }
        if (titik.size() == 1) {
            return new TableHasil(new double[][]{{0.0}}, new double[][]{{0.0}}, "PERKIRAAN");
        }
        if (props.getRouting().isEnabled()) {
            try {
                String coords = titik.stream()
                        .map(t -> String.format(Locale.ROOT, "%f,%f", t.longitude(), t.latitude()))
                        .collect(Collectors.joining(";"));
                String url = normalizedBaseUrl()
                        + "/table/v1/driving/" + coords
                        + "?annotations=distance,duration";
                HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                        .header("User-Agent", props.getRouting().getUserAgent())
                        .timeout(Duration.ofMillis(props.getRouting().getTimeoutMs()))
                        .GET().build();
                HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
                if (res.statusCode() == 200) {
                    Optional<TableHasil> parsed = parseTable(res.body(), titik.size());
                    if (parsed.isPresent()) {
                        return parsed.get();
                    }
                    log.warn("Respons OSRM table tidak valid, pakai fallback Haversine");
                } else {
                    log.warn("OSRM table balas status {}, pakai fallback Haversine", res.statusCode());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                log.warn("OSRM table gagal ({}), pakai fallback Haversine", e.toString());
            }
        }
        return fallbackTableHaversine(titik, props.getRoadDistanceFactor(), props.getMotor().getAvgSpeedKmh());
    }

    /**
     * Memanggil OSRM Route API untuk memperoleh geometri garis jalan (GeoJSON LineString)
     * mengikuti urutan titik yang sudah ditentukan (mis. toko -> stop berurutan -> toko).
     * Bila routing nonaktif, titik kurang dari 2, atau OSRM gagal/timeout/respons tidak valid,
     * mengembalikan null tanpa melempar exception dan mencatat log WARN.
     */
    public GeoJsonLineString route(List<TitikKoordinat> titik) {
        if (!props.getRouting().isEnabled()) {
            log.info("OSRM route dilewati: lezzat.delivery.routing.enabled=false");
            return null;
        }
        if (titik == null || titik.size() < 2) {
            log.warn("OSRM route dilewati: jumlah titik kurang dari 2 (jumlah={})",
                    titik == null ? 0 : titik.size());
            return null;
        }
        for (TitikKoordinat t : titik) {
            if (t == null || !Double.isFinite(t.latitude()) || !Double.isFinite(t.longitude())) {
                log.warn("OSRM route dibatalkan: terdapat koordinat tidak valid");
                return null;
            }
        }
        String coords = titik.stream()
                .map(t -> String.format(Locale.ROOT, "%f,%f", t.longitude(), t.latitude()))
                .collect(Collectors.joining(";"));
        String url = normalizedBaseUrl()
                + "/route/v1/driving/" + coords
                + "?overview=full&geometries=geojson&steps=false";
        String safeUrl = sanitizeUrlForLog(url);
        long mulaiNs = System.nanoTime();
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .header("User-Agent", props.getRouting().getUserAgent())
                    .timeout(Duration.ofMillis(props.getRouting().getTimeoutMs()))
                    .GET().build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            long durasiMs = (System.nanoTime() - mulaiNs) / 1_000_000L;
            if (res.statusCode() != 200) {
                log.warn("OSRM route gagal: url={}, status={}, alasan=HTTP non-200, durasiMs={}",
                        safeUrl, res.statusCode(), durasiMs);
                return null;
            }
            GeoJsonLineString geom = parseRouteGeometry(res.body());
            if (geom == null) {
                log.warn("OSRM route gagal: url={}, status=200, alasan=respons tidak memuat geometri LineString valid, durasiMs={}",
                        safeUrl, durasiMs);
                return null;
            }
            log.info("OSRM route berhasil: url={}, status=200, jumlahTitik={}, koordinatGeometri={}, durasiMs={}",
                    safeUrl, titik.size(), geom.coordinates().size(), durasiMs);
            return geom;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            long durasiMs = (System.nanoTime() - mulaiNs) / 1_000_000L;
            log.warn("OSRM route gagal: url={}, alasan=interrupted, durasiMs={}", safeUrl, durasiMs);
            return null;
        } catch (Exception e) {
            long durasiMs = (System.nanoTime() - mulaiNs) / 1_000_000L;
            log.warn("OSRM route gagal: url={}, alasan={}, durasiMs={}", safeUrl, e.toString(), durasiMs);
            return null;
        }
    }

    private static String sanitizeUrlForLog(String rawUrl) {
        try {
            URI uri = URI.create(rawUrl);
            String hostPart = uri.getHost() == null ? "" : uri.getHost()
                    + (uri.getPort() > 0 ? ":" + uri.getPort() : "");
            String scheme = uri.getScheme() == null ? "" : uri.getScheme() + "://";
            String path = uri.getRawPath() == null ? "" : uri.getRawPath();
            String query = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
            return scheme + hostPart + path + query;
        } catch (Exception ignored) {
            return "<invalid-url>";
        }
    }

    /** Dipisah supaya bisa diuji dengan respons JSON OSRM route statis tanpa jaringan. */
    static GeoJsonLineString parseRouteGeometry(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonNode root = OBJECT_MAPPER.readTree(json);
            if (root == null || !root.isObject()) {
                return null;
            }
            JsonNode codeNode = root.get("code");
            if (codeNode == null || !"Ok".equals(codeNode.asString())) {
                log.warn("OSRM route code bukan Ok: {}", codeNode == null ? "null" : codeNode.asString());
                return null;
            }
            JsonNode routesNode = root.get("routes");
            if (routesNode == null || !routesNode.isArray() || routesNode.isEmpty()) {
                return null;
            }
            JsonNode route0 = routesNode.get(0);
            JsonNode geomNode = route0 == null ? null : route0.get("geometry");
            return parseGeoJsonLineString(geomNode);
        } catch (Exception e) {
            log.warn("Gagal parse respons OSRM route: {}", e.toString());
            return null;
        }
    }

    /** Serialisasi GeoJsonLineString ke JSON untuk disimpan di delivery_trips.garis_rute_json. */
    public static String serializeGeometry(GeoJsonLineString geometry) {
        if (geometry == null || !"LineString".equals(geometry.type())
                || geometry.coordinates() == null || geometry.coordinates().size() < 2) {
            return null;
        }
        try {
            return OBJECT_MAPPER.writeValueAsString(geometry);
        } catch (Exception e) {
            log.warn("Gagal serialisasi garis rute ke JSON: {}", e.toString());
            return null;
        }
    }

    /** Deserialisasi delivery_trips.garis_rute_json menjadi objek GarisRute (atau null bila kosong/rusak). */
    public static GarisRute deserializeGarisRute(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonNode node = OBJECT_MAPPER.readTree(json);
            GeoJsonLineString geom = parseGeoJsonLineString(node);
            return geom == null ? null : new GarisRute(geom.type(), geom.coordinates());
        } catch (Exception e) {
            log.warn("Gagal deserialisasi garis_rute_json: {}", e.toString());
            return null;
        }
    }

    private static GeoJsonLineString parseGeoJsonLineString(JsonNode geomNode) {
        if (geomNode == null || !geomNode.isObject()) {
            return null;
        }
        JsonNode typeNode = geomNode.get("type");
        JsonNode coordsNode = geomNode.get("coordinates");
        if (typeNode == null || !"LineString".equals(typeNode.asString())
                || coordsNode == null || !coordsNode.isArray() || coordsNode.size() < 2) {
            return null;
        }
        List<List<Double>> coordinates = new ArrayList<>(coordsNode.size());
        for (JsonNode point : coordsNode) {
            if (point == null || !point.isArray() || point.size() < 2
                    || !point.get(0).isNumber() || !point.get(1).isNumber()) {
                return null;
            }
            double lng = point.get(0).doubleValue();
            double lat = point.get(1).doubleValue();
            if (!Double.isFinite(lng) || !Double.isFinite(lat)) {
                return null;
            }
            coordinates.add(List.of(lng, lat));
        }
        return new GeoJsonLineString("LineString", List.copyOf(coordinates));
    }

    /** Matriks jarak (km) & durasi (menit) perkiraan Haversine x road-distance-factor (murni, tanpa jaringan). */
    public static TableHasil fallbackTableHaversine(
            List<TitikKoordinat> titik,
            double roadDistanceFactor,
            double avgSpeedKmh
    ) {
        int n = titik == null ? 0 : titik.size();
        double[][] jarakKm = new double[n][n];
        double[][] durasiMenit = new double[n][n];
        double kecepatan = avgSpeedKmh > 0 ? avgSpeedKmh : 25.0;
        for (int i = 0; i < n; i++) {
            TitikKoordinat a = titik.get(i);
            for (int j = 0; j < n; j++) {
                if (i == j) {
                    jarakKm[i][j] = 0.0;
                    durasiMenit[i][j] = 0.0;
                } else {
                    TitikKoordinat b = titik.get(j);
                    double km = SmartDeliveryService.haversineKm(
                            a.latitude(), a.longitude(), b.latitude(), b.longitude()) * roadDistanceFactor;
                    jarakKm[i][j] = km;
                    durasiMenit[i][j] = (km * 60.0) / kecepatan;
                }
            }
        }
        return new TableHasil(jarakKm, durasiMenit, "PERKIRAAN");
    }

    /** Dipisah supaya bisa diuji dengan respons JSON OSRM table statis tanpa jaringan. */
    static Optional<TableHasil> parseTable(String json, int expectedSize) {
        if (json == null || json.isBlank() || expectedSize < 2) {
            return Optional.empty();
        }
        try {
            JsonNode root = OBJECT_MAPPER.readTree(json);
            if (root == null || !root.isObject()) {
                return Optional.empty();
            }
            JsonNode codeNode = root.get("code");
            if (codeNode == null || !"Ok".equals(codeNode.asString())) {
                return Optional.empty();
            }
            JsonNode distNode = root.get("distances");
            JsonNode durNode = root.get("durations");
            if (distNode == null || !distNode.isArray() || distNode.size() != expectedSize
                    || durNode == null || !durNode.isArray() || durNode.size() != expectedSize) {
                return Optional.empty();
            }
            double[][] jarakKm = new double[expectedSize][expectedSize];
            double[][] durasiMenit = new double[expectedSize][expectedSize];
            for (int i = 0; i < expectedSize; i++) {
                JsonNode distRow = distNode.get(i);
                JsonNode durRow = durNode.get(i);
                if (distRow == null || !distRow.isArray() || distRow.size() != expectedSize
                        || durRow == null || !durRow.isArray() || durRow.size() != expectedSize) {
                    return Optional.empty();
                }
                for (int j = 0; j < expectedSize; j++) {
                    JsonNode dCell = distRow.get(j);
                    JsonNode tCell = durRow.get(j);
                    if (dCell == null || !dCell.isNumber() || tCell == null || !tCell.isNumber()) {
                        return Optional.empty();
                    }
                    double meters = dCell.doubleValue();
                    double seconds = tCell.doubleValue();
                    if (meters < 0 || seconds < 0 || !Double.isFinite(meters) || !Double.isFinite(seconds)) {
                        return Optional.empty();
                    }
                    jarakKm[i][j] = meters / 1000.0;
                    durasiMenit[i][j] = seconds / 60.0;
                }
            }
            return Optional.of(new TableHasil(jarakKm, durasiMenit, "RUTE_ASLI"));
        } catch (Exception e) {
            log.warn("Gagal parse respons OSRM table: {}", e.toString());
            return Optional.empty();
        }
    }

    private String normalizedBaseUrl() {
        String base = props.getRouting().getBaseUrl();
        return base == null ? "" : base.trim().replaceAll("/+$", "");
    }

    /** Dipisah supaya bisa diuji tanpa jaringan. OSRM memberi jarak dalam meter. */
    static Optional<BigDecimal> parseJarakKm(String json) {
        if (json == null) {
            return Optional.empty();
        }
        Matcher m = DISTANCE.matcher(json);
        if (!m.find()) {
            return Optional.empty();
        }
        return Optional.of(new BigDecimal(m.group(1))
                .divide(BigDecimal.valueOf(1000), 2, RoundingMode.HALF_UP));
    }

    /** Dipisah supaya bisa diuji dengan respons JSON OSRM statis tanpa jaringan. */
    static Optional<TripHasil> parseTrip(String json) {
        if (json == null || json.isBlank()) {
            return Optional.empty();
        }
        try {
            JsonNode root = OBJECT_MAPPER.readTree(json);
            if (root == null || !root.isObject()) {
                return Optional.empty();
            }
            JsonNode codeNode = root.get("code");
            if (codeNode != null && !"Ok".equals(codeNode.asString())) {
                log.warn("OSRM trip code bukan Ok: {}", codeNode.asString());
                return Optional.empty();
            }

            JsonNode waypointsNode = root.get("waypoints");
            if (waypointsNode == null || !waypointsNode.isArray() || waypointsNode.size() < 2) {
                return Optional.empty();
            }
            int n = waypointsNode.size();
            List<Integer> waypointIndices = new ArrayList<>(n);
            boolean[] seen = new boolean[n];
            for (int i = 0; i < n; i++) {
                JsonNode wp = waypointsNode.get(i);
                JsonNode idxNode = wp == null ? null : wp.get("waypoint_index");
                if (idxNode == null || !idxNode.isIntegralNumber()) {
                    return Optional.empty();
                }
                int idx = idxNode.intValue();
                if (idx < 0 || idx >= n || seen[idx]) {
                    return Optional.empty();
                }
                seen[idx] = true;
                waypointIndices.add(idx);
            }
            if (waypointIndices.get(0) != 0) {
                return Optional.empty();
            }

            JsonNode tripsNode = root.get("trips");
            if (tripsNode == null || !tripsNode.isArray() || tripsNode.isEmpty()) {
                return Optional.empty();
            }
            JsonNode trip0 = tripsNode.get(0);
            JsonNode legsNode = trip0 == null ? null : trip0.get("legs");
            if (legsNode == null || !legsNode.isArray() || legsNode.size() != n) {
                return Optional.empty();
            }
            List<TripLeg> legs = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                JsonNode leg = legsNode.get(i);
                JsonNode distNode = leg == null ? null : leg.get("distance");
                JsonNode durNode = leg == null ? null : leg.get("duration");
                if (distNode == null || !distNode.isNumber() || durNode == null || !durNode.isNumber()) {
                    return Optional.empty();
                }
                double dist = distNode.doubleValue();
                double dur = durNode.doubleValue();
                if (dist < 0 || dur < 0 || !Double.isFinite(dist) || !Double.isFinite(dur)) {
                    return Optional.empty();
                }
                legs.add(new TripLeg(dist, dur));
            }

            JsonNode geomNode = trip0.get("geometry");
            if (geomNode == null || !geomNode.isObject()) {
                return Optional.empty();
            }
            JsonNode typeNode = geomNode.get("type");
            JsonNode coordsNode = geomNode.get("coordinates");
            if (typeNode == null || !"LineString".equals(typeNode.asString())
                    || coordsNode == null || !coordsNode.isArray()) {
                return Optional.empty();
            }
            List<List<Double>> coordinates = new ArrayList<>(coordsNode.size());
            for (JsonNode point : coordsNode) {
                if (point == null || !point.isArray() || point.size() < 2
                        || !point.get(0).isNumber() || !point.get(1).isNumber()) {
                    return Optional.empty();
                }
                coordinates.add(List.of(point.get(0).doubleValue(), point.get(1).doubleValue()));
            }
            GeoJsonLineString geometry = new GeoJsonLineString("LineString", List.copyOf(coordinates));

            return Optional.of(new TripHasil(List.copyOf(waypointIndices), List.copyOf(legs), geometry));
        } catch (Exception e) {
            log.warn("Gagal parse respons OSRM trip: {}", e.toString());
            return Optional.empty();
        }
    }
}
