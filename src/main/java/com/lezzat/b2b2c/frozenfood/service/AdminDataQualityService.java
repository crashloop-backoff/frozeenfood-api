package com.lezzat.b2b2c.frozenfood.service;

import com.lezzat.b2b2c.frozenfood.dto.response.ProdukTanpaDimensiResponse;
import com.lezzat.b2b2c.frozenfood.repository.ProductRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class AdminDataQualityService {

    private final ProductRepository productRepository;

    @Transactional(readOnly = true)
    public List<ProdukTanpaDimensiResponse> getProdukTanpaDimensi() {
        return productRepository.findProdukTanpaDimensi().stream()
                .map(p -> new ProdukTanpaDimensiResponse(
                        p.getIdProduk(),
                        p.getNamaProduk(),
                        p.getBerat(),
                        p.getVolume()
                ))
                .toList();
    }
}
