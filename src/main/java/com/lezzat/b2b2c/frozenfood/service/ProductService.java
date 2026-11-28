package com.lezzat.b2b2c.frozenfood.service;

import com.lezzat.b2b2c.frozenfood.dto.request.ProductRequest;
import com.lezzat.b2b2c.frozenfood.dto.response.AdminProductResponse;
import com.lezzat.b2b2c.frozenfood.dto.response.ProductCatalogResponse;
import com.lezzat.b2b2c.frozenfood.entity.Product;
import com.lezzat.b2b2c.frozenfood.entity.ProductBatch;
import com.lezzat.b2b2c.frozenfood.entity.TieringPrice;
import com.lezzat.b2b2c.frozenfood.repository.ProductRepository;
import com.lezzat.b2b2c.frozenfood.repository.TieringPriceRepository;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class ProductService {

    private static final String UPLOAD_DIR = "uploads/products/";
    private static final ZoneId JAKARTA_ZONE = ZoneId.of("Asia/Jakarta");

    private final ProductRepository productRepository;
    private final TieringPriceRepository tieringPriceRepository;
    private final TieringPriceService tieringPriceService;
    private final Clock clock;

    @Autowired
    public ProductService(
            ProductRepository productRepository,
            TieringPriceRepository tieringPriceRepository,
            TieringPriceService tieringPriceService,
            Clock clock) {
        this.productRepository = productRepository;
        this.tieringPriceRepository = tieringPriceRepository;
        this.tieringPriceService = tieringPriceService;
        this.clock = clock != null ? clock : Clock.system(JAKARTA_ZONE);
    }

    public ProductService(
            ProductRepository productRepository,
            TieringPriceRepository tieringPriceRepository,
            TieringPriceService tieringPriceService) {
        this(productRepository, tieringPriceRepository, tieringPriceService, Clock.system(JAKARTA_ZONE));
    }

    @Transactional
    public ProductCatalogResponse createProduct(ProductRequest request) {
        
        // 1. Validasi nama produk ganda (Cegah Duplikat)
        if (productRepository.existsByNamaProdukIgnoreCase(request.getNamaProduk())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, 
                "Oops! Produk '" + request.getNamaProduk() + "' sepertinya sudah ada di daftar jualanmu nih. Mau edit produk yang sudah ada saja?");
        }

        // 2. Generate Custom ID Produk berdasarkan Kategori (Contoh: "NGT-001")
        String customId = generateProductId(request.getKategori());

        // 3. Mapping dari DTO ke Entity Product
        BigDecimal hargaEceran = request.getHargaEceran() != null ? request.getHargaEceran() : BigDecimal.ZERO;
        BigDecimal hargaBeli = request.getHargaBeli() != null ? request.getHargaBeli() : BigDecimal.ZERO;
        BigDecimal keuntungan = hargaEceran.subtract(hargaBeli);

        Product product = Product.builder()
                .idProduk(customId)
                .namaProduk(request.getNamaProduk())
                .deskripsiProduk(request.getDeskripsiProduk())
                .kategori(request.getKategori())
                .hargaEceran(request.getHargaEceran())
                .hargaBeli(hargaBeli)
                .hargaModal(request.getHargaModal())
                .keuntungan(keuntungan)
                .berat(request.getBerat())
                .volume(request.getVolume())
                .gambar(request.getGambar())
                .isActive(request.getIsActive() != null ? request.getIsActive() : true)
                .build();

        // 4. Simpan ke database
        Product savedProduct = productRepository.save(product);

        // 5. Convert ke Response DTO
        return mapToResponse(savedProduct);
    }

    @Transactional
    public AdminProductResponse createProductAdmin(ProductRequest request) {
        if (productRepository.existsByNamaProdukIgnoreCase(request.getNamaProduk())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Oops! Produk '" + request.getNamaProduk() + "' sepertinya sudah ada di daftar jualanmu nih. Mau edit produk yang sudah ada saja?");
        }
        String customId = generateProductId(request.getKategori());
        BigDecimal hargaEceran = request.getHargaEceran() != null ? request.getHargaEceran() : BigDecimal.ZERO;
        BigDecimal hargaBeli = request.getHargaBeli() != null ? request.getHargaBeli() : BigDecimal.ZERO;
        BigDecimal keuntungan = hargaEceran.subtract(hargaBeli);

        Product product = Product.builder()
                .idProduk(customId)
                .namaProduk(request.getNamaProduk())
                .deskripsiProduk(request.getDeskripsiProduk())
                .kategori(request.getKategori())
                .hargaEceran(request.getHargaEceran())
                .hargaBeli(hargaBeli)
                .hargaModal(request.getHargaModal())
                .keuntungan(keuntungan)
                .berat(request.getBerat())
                .volume(request.getVolume())
                .gambar(request.getGambar())
                .isActive(request.getIsActive() != null ? request.getIsActive() : true)
                .build();

        Product savedProduct = productRepository.save(product);
        return mapToAdminResponse(savedProduct);
    }

    @Transactional
    public ProductCatalogResponse updateProduct(String id, ProductRequest request) {
        Product updatedProduct = applyProductUpdate(id, request);
        return mapToResponse(updatedProduct);
    }

    @Transactional
    public AdminProductResponse updateProductAdmin(String id, ProductRequest request) {
        Product updatedProduct = applyProductUpdate(id, request);
        return mapToAdminResponse(updatedProduct);
    }

    private Product applyProductUpdate(String id, ProductRequest request) {
        Product product = productRepository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Produk tidak ditemukan dengan ID: " + id));

        BigDecimal hargaEceran = request.getHargaEceran() != null ? request.getHargaEceran() : BigDecimal.ZERO;
        BigDecimal hargaBeli = request.getHargaBeli() != null ? request.getHargaBeli() : BigDecimal.ZERO;
        BigDecimal keuntungan = hargaEceran.subtract(hargaBeli);

        product.setNamaProduk(request.getNamaProduk());
        product.setDeskripsiProduk(request.getDeskripsiProduk());
        product.setKategori(request.getKategori());
        product.setHargaEceran(request.getHargaEceran());
        product.setHargaBeli(hargaBeli);
        product.setHargaModal(request.getHargaModal());
        product.setKeuntungan(keuntungan);
        product.setBerat(request.getBerat());
        product.setVolume(request.getVolume());
        product.setGambar(request.getGambar());
        if (request.getIsActive() != null) {
            product.setIsActive(request.getIsActive());
        }

        return productRepository.save(product);
    }

    @Transactional(readOnly = true)
    public List<AdminProductResponse> getAllProductsAdmin() {
        return productRepository.findAll().stream()
                .map(this::mapToAdminResponse)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public AdminProductResponse getProductByIdAdmin(String id) {
        Product product = productRepository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Produk tidak ditemukan dengan ID: " + id));
        return mapToAdminResponse(product);
    }

    @Transactional(readOnly = true)
    public List<ProductCatalogResponse> getAllProducts() {
        return productRepository.findAll().stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<ProductCatalogResponse> searchProducts(String keyword) {
        return productRepository.findByNamaProdukContainingIgnoreCaseOrKategoriContainingIgnoreCase(keyword, keyword).stream()
                .map(this::mapToResponse)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public ProductCatalogResponse getProductById(String id) {
        Product product = productRepository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Produk tidak ditemukan dengan ID: " + id));
        return mapToResponse(product);
    }

    @Transactional
    public void deleteProduct(String id) {
        if (!productRepository.existsById(id)) {
            throw new EntityNotFoundException("Produk tidak ditemukan dengan ID: " + id);
        }
        productRepository.deleteById(id);
    }

    @Transactional
    public ProductCatalogResponse addTieringPrice(String idProduk, Integer minQty, Integer maxQty, BigDecimal hargaPerUnit) {
        if (minQty == null || minQty <= 0) {
            throw new IllegalArgumentException("Minimal kuantitas tiering harus lebih dari 0.");
        }
        if (maxQty != null && maxQty < minQty) {
            throw new IllegalArgumentException("Maksimal kuantitas tiering tidak boleh lebih kecil dari minimal kuantitas.");
        }
        if (hargaPerUnit == null || hargaPerUnit.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Harga per unit tiering tidak boleh negatif.");
        }

        Product product = productRepository.findById(idProduk)
                .orElseThrow(() -> new EntityNotFoundException("Produk tidak ditemukan dengan ID: " + idProduk));

        int newMin = minQty;
        int newMax = maxQty != null ? maxQty : Integer.MAX_VALUE;
        List<TieringPrice> existingTiers = tieringPriceRepository.findByProduct_IdProdukOrderByMinQtyAsc(idProduk);
        for (TieringPrice existing : existingTiers) {
            if (existing.getMinQty() == null) {
                continue;
            }
            int exMin = existing.getMinQty();
            int exMax = existing.getMaxQty() != null ? existing.getMaxQty() : Integer.MAX_VALUE;
            if (newMin <= exMax && newMax >= exMin) {
                String newRange = minQty + "-" + (maxQty != null ? maxQty : "∞");
                String exRange = exMin + "-" + (existing.getMaxQty() != null ? existing.getMaxQty() : "∞");
                throw new IllegalArgumentException(
                        "Rentang tiering (" + newRange + ") tumpang tindih dengan aturan yang sudah ada (" + exRange + ").");
            }
        }

        TieringPrice tiering = TieringPrice.builder()
                .product(product)
                .minQty(minQty)
                .maxQty(maxQty)
                .hargaPerUnit(hargaPerUnit)
                .build();
        tieringPriceRepository.save(tiering);
        return mapToResponse(product);
    }

    @Transactional
    public void deleteTieringPrice(UUID idTiering) {
        if (!tieringPriceRepository.existsById(idTiering)) {
            throw new EntityNotFoundException("TieringPrice tidak ditemukan dengan ID: " + idTiering);
        }
        tieringPriceRepository.deleteById(idTiering);
    }

    @Transactional
    public ProductCatalogResponse uploadProductImage(String idProduk, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("File gambar tidak boleh kosong.");
        }
        String contentType = file.getContentType();
        if (contentType == null || !contentType.startsWith("image/") || contentType.contains("svg")) {
            throw new IllegalArgumentException("File harus berupa gambar raster (JPG, PNG, atau WEBP).");
        }
        Product product = productRepository.findById(idProduk)
                .orElseThrow(() -> new EntityNotFoundException("Produk tidak ditemukan dengan ID: " + idProduk));
        try {
            Path uploadPath = Paths.get(UPLOAD_DIR);
            if (!Files.exists(uploadPath)) {
                Files.createDirectories(uploadPath);
            }
            String originalFilename = file.getOriginalFilename();
            String extension = (originalFilename != null && originalFilename.contains("."))
                    ? originalFilename.substring(originalFilename.lastIndexOf("."))
                    : ".jpg";
            String fileName = product.getIdProduk() + "_" + System.currentTimeMillis() + extension;
            Files.copy(file.getInputStream(), uploadPath.resolve(fileName), StandardCopyOption.REPLACE_EXISTING);
            product.setGambar("/" + UPLOAD_DIR + fileName);
            return mapToResponse(productRepository.save(product));
        } catch (IOException e) {
            throw new RuntimeException("Gagal menyimpan gambar produk: " + e.getMessage());
        }
    }

    // === HELPER 1: GENERATOR CUSTOM ID PRODUK (NGT-001, BKS-001, dst) ===
    private String generateProductId(String kategori) {
        String prefix;
        if (kategori == null || kategori.isBlank()) {
            prefix = "PRD";
        } else {
            String cleanKategori = kategori.trim().toLowerCase();
            if (cleanKategori.contains("nugget")) {
                prefix = "NGT";
            } else if (cleanKategori.contains("bakso")) {
                prefix = "BKS";
            } else if (cleanKategori.contains("sosis")) {
                prefix = "SOS";
            } else if (cleanKategori.contains("kentang")) {
                prefix = "KTG";
            } else if (cleanKategori.contains("dimsum")) {
                prefix = "DMS";
            } else if (cleanKategori.length() >= 3) {
                prefix = cleanKategori.substring(0, 3).toUpperCase();
            } else {
                prefix = "PRD";
            }
        }

        Optional<Product> lastProductOpt = productRepository.findTopByIdProdukStartingWithOrderByIdProdukDesc(prefix + "-");
        int nextNumber = 1;
        if (lastProductOpt.isPresent()) {
            String lastId = lastProductOpt.get().getIdProduk();
            String[] parts = lastId.split("-");
            if (parts.length > 1) {
                try {
                    nextNumber = Integer.parseInt(parts[1]) + 1;
                } catch (NumberFormatException ignored) {
                    nextNumber = 1;
                }
            }
        }

        return String.format("%s-%03d", prefix, nextNumber);
    }

    // === HELPER 2: KONVERSI ENTITY KE RESPONSE DTO ===
    private ProductCatalogResponse mapToResponse(Product product) {
        int totalAvailableStock = 0;
        int stokClearance = 0;
        LocalDate nearestExpDate = null;
        BigDecimal hargaClearance = null;
        BigDecimal diskonPersen = BigDecimal.ZERO;
        Long sisaHariExpired = null;
        String tipeDeal = null;
        String labelDeal = null;
        List<ProductCatalogResponse.BatchCatalogItem> batchCatalogItems = new java.util.ArrayList<>();

        LocalDate today = LocalDate.now(clock);
        if (product.getProductBatches() != null) {
            List<ProductBatch> activeBatches = product.getProductBatches().stream()
                    .filter(b -> b.getDeletedAt() == null)
                    .filter(b -> b.getStokOnline() != null && b.getStokOnline() > 0)
                    .filter(b -> b.getTanggalExp() != null && !b.getTanggalExp().isBefore(today))
                    .sorted(Comparator.comparing(ProductBatch::getTanggalExp)
                            .thenComparing(b -> b.getIdProdBatch() != null ? b.getIdProdBatch() : ""))
                    .toList();

            for (ProductBatch batch : activeBatches) {
                totalAvailableStock += batch.getStokOnline();
                TieringPriceService.BatchPriceEvaluation eval = tieringPriceService.evaluateBatchPrice(product, batch);

                batchCatalogItems.add(new ProductCatalogResponse.BatchCatalogItem(
                        batch.getIdProdBatch(),
                        batch.getStokOnline(),
                        batch.getTanggalExp(),
                        eval.sisaHariExpired(),
                        eval.hargaEfektif(),
                        eval.diskonPersen(),
                        eval.isDealBatch(),
                        eval.labelDeal()
                ));

                if (nearestExpDate == null) {
                    nearestExpDate = batch.getTanggalExp();
                    sisaHariExpired = eval.sisaHariExpired();
                }

                if (eval.isDealBatch()) {
                    stokClearance += batch.getStokOnline();
                    if (hargaClearance == null) {
                        hargaClearance = eval.hargaEfektif();
                        diskonPersen = eval.diskonPersen();
                        sisaHariExpired = eval.sisaHariExpired();
                        tipeDeal = eval.tipeDeal();
                        labelDeal = eval.labelDeal();
                        nearestExpDate = batch.getTanggalExp();
                    }
                }
            }
        }

        List<ProductCatalogResponse.TieringPriceItem> tieringItems = tieringPriceRepository
                .findByProduct_IdProdukOrderByMinQtyAsc(product.getIdProduk()).stream()
                .map(t -> new ProductCatalogResponse.TieringPriceItem(
                        t.getIdTiering(), t.getMinQty(), t.getMaxQty(), t.getHargaPerUnit()))
                .toList();

        return ProductCatalogResponse.builder()
                .idProduk(product.getIdProduk())
                .namaProduk(product.getNamaProduk())
                .deskripsiProduk(product.getDeskripsiProduk())
                .kategori(product.getKategori())
                .hargaEceran(product.getHargaEceran())
                .berat(product.getBerat())
                .volume(product.getVolume())
                .gambar(product.getGambar())
                .isActive(product.getIsActive())
                .totalStock(totalAvailableStock)
                .isClearance(stokClearance > 0 && hargaClearance != null)
                .stokClearance(stokClearance)
                .hargaClearance(hargaClearance)
                .hargaSetelahDiskon(hargaClearance)
                .diskonPersen(diskonPersen)
                .sisaHariExpired(sisaHariExpired)
                .tipeDeal(tipeDeal)
                .labelDeal(labelDeal)
                .nearestExpDate(nearestExpDate)
                .tieringPrices(tieringItems)
                .activeBatches(batchCatalogItems)
                .build();
    }

    private AdminProductResponse mapToAdminResponse(Product product) {
        ProductCatalogResponse catalog = mapToResponse(product);
        BigDecimal hargaEceran = product.getHargaEceran() != null ? product.getHargaEceran() : BigDecimal.ZERO;
        BigDecimal hargaBeli = product.getHargaBeli() != null ? product.getHargaBeli() : BigDecimal.ZERO;
        BigDecimal keuntungan = product.getKeuntungan() != null
                ? product.getKeuntungan()
                : hargaEceran.subtract(hargaBeli);

        return AdminProductResponse.builder()
                .idProduk(catalog.getIdProduk())
                .namaProduk(catalog.getNamaProduk())
                .deskripsiProduk(catalog.getDeskripsiProduk())
                .kategori(catalog.getKategori())
                .hargaEceran(catalog.getHargaEceran())
                .hargaBeli(hargaBeli)
                .hargaModal(product.getHargaModal())
                .keuntungan(keuntungan)
                .berat(catalog.getBerat())
                .volume(catalog.getVolume())
                .gambar(catalog.getGambar())
                .isActive(catalog.getIsActive())
                .totalStock(catalog.getTotalStock())
                .isClearance(catalog.getIsClearance())
                .stokClearance(catalog.getStokClearance())
                .hargaClearance(catalog.getHargaClearance())
                .hargaSetelahDiskon(catalog.getHargaSetelahDiskon())
                .diskonPersen(catalog.getDiskonPersen())
                .sisaHariExpired(catalog.getSisaHariExpired())
                .tipeDeal(catalog.getTipeDeal())
                .labelDeal(catalog.getLabelDeal())
                .nearestExpDate(catalog.getNearestExpDate())
                .tieringPrices(catalog.getTieringPrices())
                .activeBatches(catalog.getActiveBatches())
                .build();
    }
}