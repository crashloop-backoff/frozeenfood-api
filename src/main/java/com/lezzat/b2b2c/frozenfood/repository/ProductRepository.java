package com.lezzat.b2b2c.frozenfood.repository;

import com.lezzat.b2b2c.frozenfood.entity.Product;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import java.util.List;
import java.util.Optional; // Tambahkan import ini untuk membungkus hasil pencarian

// === 1. Ubah UUID menjadi String di sini ===
public interface ProductRepository extends JpaRepository<Product, String> {
    
    @Override
    @EntityGraph(attributePaths = "productBatches")
    List<Product> findAll();

    @Override
    @EntityGraph(attributePaths = "productBatches")
    Optional<Product> findById(String id);

    // Mencari produk yang namanya cocok ATAU kategorinya cocok
    @EntityGraph(attributePaths = "productBatches")
    List<Product> findByNamaProdukContainingIgnoreCaseOrKategoriContainingIgnoreCase(String namaProduk, String kategori);
    
    // === MENCEGAH DUPLIKAT NAMA PRODUK ===
    boolean existsByNamaProdukIgnoreCase(String namaProduk);
    
    // === 2. TAMBAHKAN BARIS INI UNTUK MENCARI KODE PRODUK TERAKHIR ===
    Optional<Product> findTopByIdProdukStartingWithOrderByIdProdukDesc(String prefix);

    /** Data quality: produk aktif/belum dihapus dengan berat atau volume null atau <= 0. */
    @Query("""
            SELECT p FROM Product p
            WHERE p.deletedAt IS NULL
              AND (p.berat IS NULL OR p.berat <= 0 OR p.volume IS NULL OR p.volume <= 0)
            ORDER BY p.idProduk ASC
            """)
    List<Product> findProdukTanpaDimensi();
    
}