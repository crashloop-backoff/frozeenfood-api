package com.lezzat.b2b2c.frozenfood.controller;

import com.lezzat.b2b2c.frozenfood.entity.Product;
import com.lezzat.b2b2c.frozenfood.exception.GlobalExceptionHandler;
import com.lezzat.b2b2c.frozenfood.repository.ProductRepository;
import com.lezzat.b2b2c.frozenfood.service.AdminDataQualityService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.util.List;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AdminDataQualityControllerTest {

    private ProductRepository productRepository;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        productRepository = mock(ProductRepository.class);
        AdminDataQualityService service = new AdminDataQualityService(productRepository);
        mockMvc = MockMvcBuilders
                .standaloneSetup(new AdminDataQualityController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void getProdukTanpaDimensi_mengembalikanDaftarProdukDenganBeratAtauVolumeNullAtauNol() throws Exception {
        Product p1 = Product.builder()
                .idProduk("NGT-001")
                .namaProduk("Nugget Ayam 500g")
                .berat(new BigDecimal("500.00"))
                .volume(null)
                .build();
        Product p2 = Product.builder()
                .idProduk("SOS-002")
                .namaProduk("Sosis Sapi")
                .berat(BigDecimal.ZERO)
                .volume(BigDecimal.ZERO)
                .build();

        when(productRepository.findProdukTanpaDimensi()).thenReturn(List.of(p1, p2));

        mockMvc.perform(get("/api/admin/data-quality/produk-tanpa-dimensi"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].idProduk").value("NGT-001"))
                .andExpect(jsonPath("$[0].namaProduk").value("Nugget Ayam 500g"))
                .andExpect(jsonPath("$[0].berat").value(500.0))
                .andExpect(jsonPath("$[0].volume").value(nullValue()))
                .andExpect(jsonPath("$[1].idProduk").value("SOS-002"))
                .andExpect(jsonPath("$[1].berat").value(0))
                .andExpect(jsonPath("$[1].volume").value(0));
    }
}
