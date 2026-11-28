package com.lezzat.b2b2c.frozenfood.controller;

import com.lezzat.b2b2c.frozenfood.dto.response.AlasanTidakDigabungResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.AutoBatchResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryRouteResponse.GarisRute;
import com.lezzat.b2b2c.frozenfood.dto.response.DeliverySlotResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.RingkasanAutoBatchResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.SetujuiSemuaResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.SimulasiBatasRantaiDinginResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.TidakTerjadwalResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.TripResponse;
import com.lezzat.b2b2c.frozenfood.exception.GlobalExceptionHandler;
import com.lezzat.b2b2c.frozenfood.exception.InvalidDeliveryRouteException;
import com.lezzat.b2b2c.frozenfood.exception.InvalidTripTransitionException;
import com.lezzat.b2b2c.frozenfood.service.AutoBatchService;
import com.lezzat.b2b2c.frozenfood.service.DeliveryService;
import com.lezzat.b2b2c.frozenfood.service.DeliverySlotService;
import com.lezzat.b2b2c.frozenfood.service.TripLifecycleService;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryRoutePlanner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DeliveryAutoBatchControllerTest {

    private static final ZoneOffset WIB = ZoneOffset.ofHours(7);

    private AutoBatchService autoBatchService;
    private DeliverySlotService deliverySlotService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        autoBatchService = mock(AutoBatchService.class);
        deliverySlotService = mock(DeliverySlotService.class);

        // Pasang seluruh controller /api/deliveries bersamaan untuk memverifikasi nol konflik mapping
        mockMvc = MockMvcBuilders
                .standaloneSetup(
                        new DeliveryController(mock(DeliveryService.class), mock(DeliveryRoutePlanner.class)),
                        new DeliveryTripController(mock(TripLifecycleService.class)),
                        new DeliveryAutoBatchController(autoBatchService, deliverySlotService)
                )
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void postRencanaOtomatis_mengembalikanKontrakJsonLengkap() throws Exception {
        UUID idTrip = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        UUID idSkip = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");
        OffsetDateTime t10 = OffsetDateTime.of(2026, 11, 26, 10, 0, 0, 0, WIB);

        GarisRute garisRute = new GarisRute("LineString", List.of(
                List.of(110.371033, -7.756318),
                List.of(110.365000, -7.792500),
                List.of(110.371033, -7.756318)
        ));
        TripResponse trip = new TripResponse(
                idTrip, 1, "RENCANA", t10, t10.plusMinutes(40), null, null,
                new BigDecimal("12.00"), 40, new BigDecimal("6.000"), new BigDecimal("12.000"),
                "RUTE_ASLI", new BigDecimal("24.00"), new BigDecimal("15.00"), garisRute,
                t10.minusMinutes(20), null, null, List.of(), List.of());

        UUID idTripB = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
        AlasanTidakDigabungResponse alasan = new AlasanTidakDigabungResponse(
                idTrip, idTripB, "SLOT_BEDA_WAKTU",
                "Order #12345678 slot mulai 17.00, trip lain berangkat 14.26; digabung berarti tiba 15.12, 108 menit sebelum slot");
        AutoBatchResponse response = new AutoBatchResponse(
                List.of(trip),
                List.of(new TidakTerjadwalResponse(idSkip, null, "KAPASITAS_TERLAMPAUI", "Melebihi batas motor")),
                List.of(),
                new RingkasanAutoBatchResponse(
                        1, 3, new BigDecimal("12.00"), new BigDecimal("24.00"),
                        new BigDecimal("15.00"), new BigDecimal("50.00")),
                List.of(alasan)
        );
        when(autoBatchService.rencanakanOtomatis()).thenReturn(response);

        mockMvc.perform(post("/api/deliveries/rencana-otomatis"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trips[0].status").value("RENCANA"))
                .andExpect(jsonPath("$.trips[0].garisRute.type").value("LineString"))
                .andExpect(jsonPath("$.trips[0].garisRute.coordinates[0][0]").value(110.371033))
                .andExpect(jsonPath("$.tidakTerjadwal[0].alasan").value("KAPASITAS_TERLAMPAUI"))
                .andExpect(jsonPath("$.ringkasan.jumlahTrip").value(1))
                .andExpect(jsonPath("$.ringkasan.jumlahPengiriman").value(3))
                .andExpect(jsonPath("$.ringkasan.persenHemat").value(50.0))
                .andExpect(jsonPath("$.alasanTidakDigabung[0].idTripA").value(idTrip.toString()))
                .andExpect(jsonPath("$.alasanTidakDigabung[0].idTripB").value(idTripB.toString()))
                .andExpect(jsonPath("$.alasanTidakDigabung[0].kode").value("SLOT_BEDA_WAKTU"))
                .andExpect(jsonPath("$.alasanTidakDigabung[0].pesan").value(containsString("108 menit")));
    }

    @Test
    void postSetujuiTrip_validDanInvalid409() throws Exception {
        UUID idTrip = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        OffsetDateTime t10 = OffsetDateTime.of(2026, 11, 26, 10, 0, 0, 0, WIB);
        UsernamePasswordAuthenticationToken admin = new UsernamePasswordAuthenticationToken(
                "admin@lezzat.com", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));

        TripResponse approved = new TripResponse(
                idTrip, 1, "DISETUJUI", t10, t10.plusMinutes(30), null, null,
                new BigDecimal("8.00"), 30, new BigDecimal("4.000"), new BigDecimal("8.000"),
                "RUTE_ASLI", new BigDecimal("12.00"), new BigDecimal("9.00"), null,
                t10.minusMinutes(10), "admin@lezzat.com", t10, List.of(), List.of());

        when(autoBatchService.setujuiTrip(eq(idTrip), any())).thenReturn(approved);

        mockMvc.perform(post("/api/deliveries/trips/{idTrip}/setujui", idTrip).principal(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DISETUJUI"))
                .andExpect(jsonPath("$.disetujuiOleh").value("admin@lezzat.com"));

        UUID idTripInvalid = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee");
        when(autoBatchService.setujuiTrip(eq(idTripInvalid), any()))
                .thenThrow(new InvalidTripTransitionException("Pengiriman sudah dibatalkan"));

        mockMvc.perform(post("/api/deliveries/trips/{idTrip}/setujui", idTripInvalid).principal(admin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.message").value(containsString("dibatalkan")));
    }

    @Test
    void postSetujuiSemua_mengembalikanRingkasanPersetujuan() throws Exception {
        UsernamePasswordAuthenticationToken admin = new UsernamePasswordAuthenticationToken(
                "admin@lezzat.com", null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));

        when(autoBatchService.setujuiSemuaRencana(any()))
                .thenReturn(new SetujuiSemuaResponse(2, List.of(), List.of()));

        mockMvc.perform(post("/api/deliveries/rencana-otomatis/setujui-semua").principal(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jumlahDisetujui").value(2));
    }

    @Test
    void getSlot_mengembalikanDaftarSlotDanTidakBentrokDenganGetById() throws Exception {
        OffsetDateTime mulai13 = OffsetDateTime.of(2026, 11, 26, 13, 0, 0, 0, WIB);
        OffsetDateTime selesai15 = OffsetDateTime.of(2026, 11, 26, 15, 0, 0, 0, WIB);

        when(deliverySlotService.daftarSlot(LocalDate.of(2026, 11, 26))).thenReturn(List.of(
                new DeliverySlotResponse(mulai13, selesai15, "13:00 - 15:00 WIB", 8, 2, 6, true, null)
        ));

        mockMvc.perform(get("/api/deliveries/slot").param("tanggal", "2026-11-26"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].label").value("13:00 - 15:00 WIB"))
                .andExpect(jsonPath("$[0].sisaKuota").value(6))
                .andExpect(jsonPath("$[0].tersedia").value(true));
    }

    @Test
    void getSimulasiBatasRantaiDingin_mengembalikanKontrakJsonDanMenolak400SaatInvalid() throws Exception {
        when(autoBatchService.simulasiBatasRantaiDingin("60,90,120")).thenReturn(List.of(
                new SimulasiBatasRantaiDinginResponse(60, 2, new BigDecimal("54.20"), 48, 0),
                new SimulasiBatasRantaiDinginResponse(90, 1, new BigDecimal("35.80"), 74, 0),
                new SimulasiBatasRantaiDinginResponse(120, 1, new BigDecimal("35.80"), 74, 0)
        ));

        mockMvc.perform(get("/api/deliveries/rencana-otomatis/simulasi").param("batasMenit", "60,90,120"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].batasMenit").value(60))
                .andExpect(jsonPath("$[0].jumlahTrip").value(2))
                .andExpect(jsonPath("$[0].totalKm").value(54.2))
                .andExpect(jsonPath("$[0].paparanMaksMenit").value(48))
                .andExpect(jsonPath("$[0].jumlahTidakTerjadwal").value(0))
                .andExpect(jsonPath("$[1].jumlahTrip").value(1))
                .andExpect(jsonPath("$[1].totalKm").value(35.8));

        when(autoBatchService.simulasiBatasRantaiDingin("10,60"))
                .thenThrow(new InvalidDeliveryRouteException("Nilai batasMenit 10 di luar rentang 30-240"));

        mockMvc.perform(get("/api/deliveries/rencana-otomatis/simulasi").param("batasMenit", "10,60"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value(containsString("30-240")));
    }
}
