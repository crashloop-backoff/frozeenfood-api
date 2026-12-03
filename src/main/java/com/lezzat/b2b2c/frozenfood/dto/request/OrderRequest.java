package com.lezzat.b2b2c.frozenfood.dto.request;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonAlias;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class OrderRequest {

    @NotEmpty(message = "Daftar pesanan tidak boleh kosong")
    private List<@NotNull(message = "Item pesanan tidak boleh null") @Valid ItemRequest> items;

    private String catatan;

    @Data
    public static class ItemRequest {

        @NotBlank(message = "ID Produk tidak boleh kosong")
        @JsonAlias({"productId", "id_produk"})
        private String idProduk;

        @Min(value = 1, message = "Kuantitas minimal 1")
        private int quantity;
    }
}
