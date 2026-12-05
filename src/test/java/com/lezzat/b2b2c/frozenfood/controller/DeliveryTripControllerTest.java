package com.lezzat.b2b2c.frozenfood.controller;

import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryRouteResponse.GarisRute;
import com.lezzat.b2b2c.frozenfood.dto.response.DeliverySelesaiResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryTrackingResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.TripResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.TripStopResponse;
import com.lezzat.b2b2c.frozenfood.exception.GlobalExceptionHandler;
import com.lezzat.b2b2c.frozenfood.exception.InvalidTripTransitionException;
import com.lezzat.b2b2c.frozenfood.service.DeliveryService;
import com.lezzat.b2b2c.frozenfood.service.TripLifecycleService;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryRoutePlanner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DeliveryTripControllerTest {

    private static final ZoneOffset WIB = ZoneOffset.ofHours(7);

    private TripLifecycleService tripLifecycleService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        DeliveryService deliveryService = mock(DeliveryService.class);
        DeliveryRoutePlanner deliveryRoutePlanner = mock(DeliveryRoutePlanner.class);
        tripLifecycleService = mock(TripLifecycleService.class);

        // Pasang kedua controller sekaligus untuk memastikan tidak ada konflik mapping
        // antara GET /api/deliveries/trips dan GET /api/deliveries/{id}.
        mockMvc = MockMvcBuilders
                .standaloneSetup(
                        new DeliveryController(deliveryService, deliveryRoutePlanner),
                        new DeliveryTripController(tripLifecycleService)
                )
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void getTrips_mengembalikanDaftarTripDenganStops() throws Exception {
        UUID idTrip = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        UUID idDeliv = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
        UUID idOrder = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
        OffsetDateTime t10 = OffsetDateTime.of(2026, 11, 26, 10, 0, 0, 0, WIB);

        TripStopResponse stop = new TripStopResponse(
                idDeliv, idOrder, 1, "DALAM_PERJALANAN", "Jl. Malioboro 1",
                -7.79, 110.36, new BigDecimal("3.20"), 8,
                t10.plusMinutes(8), null, null, null, 0);
        GarisRute garisRute = new GarisRute("LineString", List.of(
                List.of(110.371033, -7.756318),
                List.of(110.360000, -7.790000),
                List.of(110.371033, -7.756318)
        ));
        TripResponse trip = new TripResponse(
                idTrip, 1, "BERJALAN", t10, t10.plusMinutes(30), t10, null,
                new BigDecimal("6.40"), 30, new BigDecimal("4.000"), new BigDecimal("10.000"),
                "RUTE_ASLI", null, null, garisRute, t10.minusMinutes(10), "admin@lezzat.com",
                t10.minusMinutes(5), List.of(stop), List.of());

        when(tripLifecycleService.daftarTrips("BERJALAN", LocalDate.of(2026, 11, 26)))
                .thenReturn(List.of(trip));

        mockMvc.perform(get("/api/deliveries/trips")
                        .param("status", "BERJALAN")
                        .param("tanggal", "2026-11-26"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].idTrip").value(idTrip.toString()))
                .andExpect(jsonPath("$[0].status").value("BERJALAN"))
                .andExpect(jsonPath("$[0].garisRute.type").value("LineString"))
                .andExpect(jsonPath("$[0].garisRute.coordinates[0][0]").value(110.371033))
                .andExpect(jsonPath("$[0].stops[0].urutanStop").value(1))
                .andExpect(jsonPath("$[0].stops[0].idDelivery").value(idDeliv.toString()));
    }

    @Test
    void postMulaiTrip_transisiTidakSahMengembalikan409() throws Exception {
        UUID idTrip = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        when(tripLifecycleService.mulaiTrip(idTrip))
                .thenThrow(new InvalidTripTransitionException(
                        "Perjalanan hanya dapat dimulai dari status DISETUJUI (status saat ini: RENCANA)"));

        mockMvc.perform(post("/api/deliveries/trips/{idTrip}/mulai", idTrip))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.message").value(containsString("DISETUJUI")));
    }

    @Test
    void postSelesaiDelivery_mengembalikanPeringatanSaatMelewatiRantaiDingin() throws Exception {
        UUID idTrip = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        UUID idDeliv = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
        OffsetDateTime t1040 = OffsetDateTime.of(2026, 11, 26, 10, 40, 0, 0, WIB);

        DeliverySelesaiResponse response = new DeliverySelesaiResponse(
                idDeliv,
                "TERKIRIM",
                t1040,
                idTrip,
                "BERJALAN",
                null,
                List.of(),
                List.of("Stop #2: perkiraan tiba melampaui batas rantai dingin (65 menit > 60 menit dari waktu berangkat).")
        );
        when(tripLifecycleService.selesaikanDelivery(idDeliv)).thenReturn(response);

        mockMvc.perform(post("/api/deliveries/{idDelivery}/selesai", idDeliv))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.statusDelivery").value("TERKIRIM"))
                .andExpect(jsonPath("$.statusTrip").value("BERJALAN"))
                .andExpect(jsonPath("$.peringatan[0]").value(containsString("rantai dingin")));
    }

    @Test
    void postBatalkanTrip_transisiTidakSahMengembalikan409() throws Exception {
        UUID idTrip = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        when(tripLifecycleService.batalkanTrip(idTrip))
                .thenThrow(new InvalidTripTransitionException(
                        "Perjalanan hanya dapat dibatalkan saat berstatus RENCANA atau DISETUJUI (status saat ini: BERJALAN)"));

        mockMvc.perform(post("/api/deliveries/trips/{idTrip}/batalkan", idTrip))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.message").value(containsString("BERJALAN")));
    }

    @Test
    void getTracking_pemilikBerhasilDanTidakMembocorkanDataSensitif() throws Exception {
        UUID idDeliv = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
        OffsetDateTime t10 = OffsetDateTime.of(2026, 11, 26, 10, 0, 0, 0, WIB);

        DeliveryTrackingResponse tracking = new DeliveryTrackingResponse(
                "DALAM_PERJALANAN",
                "MOTOR_TOKO",
                t10,
                t10.plusHours(1),
                t10.plusMinutes(25),
                2,
                1,
                null,
                "RUTE_ASLI"
        );
        when(tripLifecycleService.getTracking(eq(idDeliv), any())).thenReturn(tracking);

        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                "pelanggan@mail.com", null, List.of(new SimpleGrantedAuthority("ROLE_B2C")));

        mockMvc.perform(get("/api/deliveries/{idDelivery}/tracking", idDeliv).principal(auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.statusDelivery").value("DALAM_PERJALANAN"))
                .andExpect(jsonPath("$.jenisKurir").value("MOTOR_TOKO"))
                .andExpect(jsonPath("$.urutanStop").value(2))
                .andExpect(jsonPath("$.jumlahStopSebelumnya").value(1))
                .andExpect(jsonPath("$.sumberRute").value("RUTE_ASLI"))
                .andExpect(content().string(not(containsString("latitude"))))
                .andExpect(content().string(not(containsString("longitude"))))
                .andExpect(content().string(not(containsString("alamat"))))
                .andExpect(content().string(not(containsString("idOrder"))))
                .andExpect(content().string(not(containsString("namaPengantar"))));
    }

    @Test
    void getTracking_nonPemilikMengembalikan403() throws Exception {
        UUID idDeliv = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
        when(tripLifecycleService.getTracking(eq(idDeliv), any()))
                .thenThrow(new AccessDeniedException("Anda tidak memiliki akses untuk melihat pelacakan pengiriman ini"));

        UsernamePasswordAuthenticationToken nonPemilik = new UsernamePasswordAuthenticationToken(
                "oranglain@mail.com", null, List.of(new SimpleGrantedAuthority("ROLE_B2C")));

        mockMvc.perform(get("/api/deliveries/{idDelivery}/tracking", idDeliv).principal(nonPemilik))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.message").value(containsString("tidak memiliki akses")));
    }
}
