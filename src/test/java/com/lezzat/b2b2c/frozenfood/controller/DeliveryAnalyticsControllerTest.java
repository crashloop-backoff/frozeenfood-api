package com.lezzat.b2b2c.frozenfood.controller;

import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryMetricsResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryMetricsResponse.KalibrasiRingkas;
import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryMetricsResponse.MetrikRencana;
import com.lezzat.b2b2c.frozenfood.dto.response.DeliveryMetricsResponse.Periode;
import com.lezzat.b2b2c.frozenfood.dto.response.EtaCalibrationResponse;
import com.lezzat.b2b2c.frozenfood.exception.GlobalExceptionHandler;
import com.lezzat.b2b2c.frozenfood.exception.InvalidDeliveryRouteException;
import com.lezzat.b2b2c.frozenfood.service.AutoBatchService;
import com.lezzat.b2b2c.frozenfood.service.DeliveryMetricsService;
import com.lezzat.b2b2c.frozenfood.service.DeliveryService;
import com.lezzat.b2b2c.frozenfood.service.DeliverySlotService;
import com.lezzat.b2b2c.frozenfood.service.EtaCalibrationService;
import com.lezzat.b2b2c.frozenfood.service.TripLifecycleService;
import com.lezzat.b2b2c.frozenfood.service.core.DeliveryRoutePlanner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DeliveryAnalyticsControllerTest {

    private static final ZoneOffset WIB = ZoneOffset.ofHours(7);

    private EtaCalibrationService etaCalibrationService;
    private DeliveryMetricsService deliveryMetricsService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        etaCalibrationService = mock(EtaCalibrationService.class);
        deliveryMetricsService = mock(DeliveryMetricsService.class);

        // Pasang seluruh controller /api/deliveries bersamaan untuk memverifikasi nol konflik mapping
        mockMvc = MockMvcBuilders
                .standaloneSetup(
                        new DeliveryController(mock(DeliveryService.class), mock(DeliveryRoutePlanner.class)),
                        new DeliveryTripController(mock(TripLifecycleService.class)),
                        new DeliveryAutoBatchController(mock(AutoBatchService.class), mock(DeliverySlotService.class)),
                        new DeliveryAnalyticsController(etaCalibrationService, deliveryMetricsService)
                )
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void getDanPostKalibrasi_mengembalikanDaftarBucket() throws Exception {
        OffsetDateTime now = OffsetDateTime.of(2026, 11, 26, 14, 0, 0, 0, WIB);
        List<EtaCalibrationResponse> list = List.of(
                new EtaCalibrationResponse("PAGI", new BigDecimal("1.150"), 7, now),
                new EtaCalibrationResponse("SIANG", new BigDecimal("1.000"), 2, now),
                new EtaCalibrationResponse("SORE", new BigDecimal("1.300"), 10, now),
                new EtaCalibrationResponse("MALAM", new BigDecimal("1.000"), 0, now)
        );
        when(etaCalibrationService.daftarKalibrasi()).thenReturn(list);
        when(etaCalibrationService.hitungUlangSemua()).thenReturn(list);

        mockMvc.perform(get("/api/deliveries/kalibrasi"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(4))
                .andExpect(jsonPath("$[0].bucket").value("PAGI"))
                .andExpect(jsonPath("$[0].faktor").value(1.15))
                .andExpect(jsonPath("$[0].jumlahSampel").value(7));

        mockMvc.perform(post("/api/deliveries/kalibrasi/hitung-ulang"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[2].bucket").value("SORE"))
                .andExpect(jsonPath("$[2].faktor").value(1.3));
    }

    @Test
    void getMetrik_mengembalikanKontrakJsonDanValidasiRentangTanggal() throws Exception {
        LocalDate dari = LocalDate.of(2026, 11, 1);
        LocalDate sampai = LocalDate.of(2026, 11, 26);

        DeliveryMetricsResponse res = new DeliveryMetricsResponse(
                new Periode(dari, sampai),
                0, 0,
                new BigDecimal("0.00"), new BigDecimal("0.00"), new BigDecimal("0.00"),
                null, null, new BigDecimal("0.00"), null, 0, new BigDecimal("0.00"),
                List.of(new KalibrasiRingkas("PAGI", new BigDecimal("1.000"), 0)),
                List.of(),
                new MetrikRencana(1, 2, new BigDecimal("8.00"), new BigDecimal("16.00"),
                        new BigDecimal("10.00"), new BigDecimal("50.00"), new BigDecimal("20.00"))
        );
        when(deliveryMetricsService.getMetrik(dari, sampai)).thenReturn(res);

        mockMvc.perform(get("/api/deliveries/metrik")
                        .param("dari", "2026-11-01")
                        .param("sampai", "2026-11-26"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jumlahTrip").value(0))
                .andExpect(jsonPath("$.persenHematVsIndividual").value(nullValue()))
                .andExpect(jsonPath("$.tepatWaktuPersen").value(nullValue()))
                .andExpect(jsonPath("$.rencana.jumlahTrip").value(1))
                .andExpect(jsonPath("$.rencana.persenHematVsIndividual").value(50.0))
                .andExpect(jsonPath("$.kalibrasi[0].bucket").value("PAGI"));

        when(deliveryMetricsService.getMetrik(sampai, dari))
                .thenThrow(new InvalidDeliveryRouteException("Parameter 'dari' tidak boleh lebih lambat dari 'sampai'"));

        mockMvc.perform(get("/api/deliveries/metrik")
                        .param("dari", "2026-11-26")
                        .param("sampai", "2026-11-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }
}
