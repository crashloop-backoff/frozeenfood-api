-- ========================================================================================
-- SEED DATA: 20 Produk Frozen Food dengan Variasi Tanggal Expired (FEFO Testing)
-- Mencakup:
--   1. 6 Produk Zona Clearance (Expired H+1 s/d H+7 -> Otomatis Diskon 50% + Expiry Alert)
--   2. 7 Produk Zona FEFO Deal (Expired H+9 s/d H+29 -> Otomatis Diskon 20% + Expiry Alert)
--   3. 7 Produk Zona Normal    (Expired H+40 s/d H+180 -> Harga Normal)
--   4. 4 Batch Cadangan (Multi-Batch FEFO) untuk menguji pemotongan stok lintas batch
--   5. 40 Aturan Tiering Price (Harga Grosir Bertingkat B2B/B2C)
-- ========================================================================================

BEGIN;

-- Bersihkan data produk/batch/alert/tiering sebelumnya jika belum terikat transaksi order
DELETE FROM expiry_alerts;
DELETE FROM tiering_prices;
DELETE FROM produk_batches WHERE id_prod_batch NOT IN (SELECT DISTINCT id_prod_batch FROM order_items);
DELETE FROM products WHERE id_produk NOT IN (SELECT DISTINCT id_produk FROM produk_batches);

-- ========================================================================================
-- 1. INSERT 20 MASTER PRODUK (5 Kategori: Nugget, Bakso, Sosis, Kentang, Dimsum)
-- ========================================================================================
INSERT INTO products (
    id_produk, nama_produk, deskripsi_produk, kategori,
    harga_eceran, harga_beli, keuntungan, berat, volume, gambar, is_active
) VALUES
    -- KATEGORI: NUGGET (NGT-001 s/d NGT-004)
    ('NGT-001', 'Nugget Ayam Crispy Premium 500g',
     'Nugget dada ayam pilihan dengan balutan tepung bubble crumb super renyah, praktis digoreng untuk lauk keluarga maupun usaha kuliner.',
     'Nugget', 42000.00, 30000.00, 12000.00, 500.00, 550.00, 'https://images.unsplash.com/photo-1562967914-608f82629710?auto=format&fit=crop&w=800&q=80', TRUE),

    ('NGT-002', 'Chicken Karaage Juicy Bite 500g',
     'Potongan daging paha ayam marinasi bumbu jahe dan bawang khas Jepang, renyah di luar dan juicy di dalam.',
     'Nugget', 46000.00, 33000.00, 13000.00, 500.00, 550.00, 'https://images.unsplash.com/photo-1626082927389-6cd097cdc6ec?auto=format&fit=crop&w=800&q=80', TRUE),

    ('NGT-003', 'Nugget Ayam Keju Melt 500g',
     'Nugget ayam lembut dengan isian keju cheddar lumer di bagian tengah, favorit anak-anak dan kafe.',
     'Nugget', 49000.00, 35500.00, 13500.00, 500.00, 550.00, 'https://images.unsplash.com/photo-1569058242253-92a9c755a0ec?auto=format&fit=crop&w=800&q=80', TRUE),

    ('NGT-004', 'Chicken Katsu Fillet Crispy 500g',
     'Fillet dada ayam utuh berlapis tepung panko Jepang, siap goreng untuk menu rice bowl, bento, dan katering.',
     'Nugget', 55000.00, 40000.00, 15000.00, 500.00, 600.00, 'https://images.unsplash.com/photo-1604908176997-125f25cc6f3d?auto=format&fit=crop&w=800&q=80', TRUE),

    -- KATEGORI: BAKSO (BKS-001 s/d BKS-004)
    ('BKS-001', 'Bakso Sapi Urat Spesial 500g',
     'Bakso daging sapi asli dengan tekstur urat yang mantap dan gurih kaldu sapi alami tanpa pengawet buatan.',
     'Bakso', 48000.00, 35000.00, 13000.00, 500.00, 500.00, 'https://images.unsplash.com/photo-1529042410759-befb1204b468?auto=format&fit=crop&w=800&q=80', TRUE),

    ('BKS-002', 'Bakso Ikan Tenggiri Kenyal 500g',
     'Bakso ikan tenggiri segar berkualitas ekspor, tekstur kenyal lembut dan tidak amis, cocok untuk sup dan steamboat.',
     'Bakso', 40000.00, 28000.00, 12000.00, 500.00, 500.00, 'https://images.unsplash.com/photo-1547592166-23ac45744acd?auto=format&fit=crop&w=800&q=80', TRUE),

    ('BKS-003', 'Bakso Sapi Keju Lumer 500g',
     'Perpaduan bakso daging sapi pilihan dengan potongan keju gurih yang meleleh saat disajikan hangat.',
     'Bakso', 50000.00, 36000.00, 14000.00, 500.00, 500.00, 'https://images.unsplash.com/photo-1515516969-d4008cc6241a?auto=format&fit=crop&w=800&q=80', TRUE),

    ('BKS-004', 'Bakso Udang Seafood Spesial 500g',
     'Bakso udang pilihan dengan cita rasa manis gurih khas seafood, pas untuk kuah tomyam, capcay, dan bakso goreng.',
     'Bakso', 53000.00, 38500.00, 14500.00, 500.00, 500.00, 'https://images.unsplash.com/photo-1565557623262-b51c2513a641?auto=format&fit=crop&w=800&q=80', TRUE),

    -- KATEGORI: SOSIS (SOS-001 s/d SOS-004)
    ('SOS-001', 'Sosis Sapi Bratwurst Jumbo 500g',
     'Sosis sapi Jerman ukuran jumbo dengan bumbu rempah autentik dan casing kolagen yang renyah saat dipanggang.',
     'Sosis', 52000.00, 38000.00, 14000.00, 500.00, 500.00, 'https://images.unsplash.com/photo-1585325701165-351af916e581?auto=format&fit=crop&w=800&q=80', TRUE),

    ('SOS-002', 'Sosis Ayam Frankfurter Cheese 500g',
     'Sosis ayam lembut dengan potongan keju melimpah, praktis untuk sarapan hotel, hotdog, dan camilan bakar.',
     'Sosis', 44000.00, 31000.00, 13000.00, 500.00, 500.00, 'https://images.unsplash.com/photo-1619740455993-9e612b1af08a?auto=format&fit=crop&w=800&q=80', TRUE),

    ('SOS-003', 'Sosis Sapi Lada Hitam Cocktail 500g',
     'Sosis sapi ukuran bite-size (cocktail) dengan aroma lada hitam panggang yang khas untuk hidangan prasmanan.',
     'Sosis', 54000.00, 39500.00, 14500.00, 500.00, 500.00, 'https://images.unsplash.com/photo-1544025162-d76694265947?auto=format&fit=crop&w=800&q=80', TRUE),

    ('SOS-004', 'Sosis Ayam Bakar Original 1Kg',
     'Kemasan hemat 1 Kg sosis ayam bakar siap panggang, sangat menguntungkan untuk mitra UMKM dan booth sosis bakar.',
     'Sosis', 65000.00, 47500.00, 17500.00, 1000.00, 1000.00, 'https://images.unsplash.com/photo-1555939594-58d7cb561ad1?auto=format&fit=crop&w=800&q=80', TRUE),

    -- KATEGORI: KENTANG (KTG-001 s/d KTG-004)
    ('KTG-001', 'Kentang Goreng Shoestring 1Kg',
     'Kentang goreng potongan tipis lurus ala restoran cepat saji, cepat matang dan tetap renyah lebih lama.',
     'Kentang', 38000.00, 27000.00, 11000.00, 1000.00, 1100.00, 'https://images.unsplash.com/photo-1576107232684-1279f3908594?auto=format&fit=crop&w=800&q=80', TRUE),

    ('KTG-002', 'Kentang Goreng Crinkle Cut 1Kg',
     'Kentang goreng potongan bergelombang yang renyah di luar dan lembut di dalam, cocok disajikan dengan saus keju.',
     'Kentang', 40000.00, 28500.00, 11500.00, 1000.00, 1100.00, 'https://images.unsplash.com/photo-1630384060421-cb20d0e0649d?auto=format&fit=crop&w=800&q=80', TRUE),

    ('KTG-003', 'Potato Wedges Herb & Spice 1Kg',
     'Potongan kentang tebal beserta kulitnya dengan balutan bumbu rempah oregano dan bawang putih.',
     'Kentang', 45000.00, 32000.00, 13000.00, 1000.00, 1100.00, 'https://images.unsplash.com/photo-1541592106381-b31e9677c0e5?auto=format&fit=crop&w=800&q=80', TRUE),

    ('KTG-004', 'Hashbrown Kentang Segitiga 500g',
     'Olahan kentang cacah bentuk segitiga emas yang garing dan gurih untuk menu sarapan kafe maupun rumahan.',
     'Kentang', 36000.00, 25500.00, 10500.00, 500.00, 550.00, 'https://images.unsplash.com/photo-1518013431117-eb1465fa5752?auto=format&fit=crop&w=800&q=80', TRUE),

    -- KATEGORI: DIMSUM (DMS-001 s/d DMS-004)
    ('DMS-001', 'Dimsum Ayam Udang Hakau 400g',
     'Dimsum premium perpaduan daging ayam dan udang utuh dalam balutan kulit tipis lembut, lengkap dengan saus sambal.',
     'Dimsum', 45000.00, 32000.00, 13000.00, 400.00, 450.00, 'https://images.unsplash.com/photo-1496116218417-1a781b1c416c?auto=format&fit=crop&w=800&q=80', TRUE),

    ('DMS-002', 'Siomay Ayam Jamur Premium 400g',
     'Siomay ayam padat berdaging dengan taburan jamur shiitake dan wortel segar, siap kukus 10 menit.',
     'Dimsum', 43000.00, 30500.00, 12500.00, 400.00, 450.00, 'https://images.unsplash.com/photo-1563245372-f21724e3856d?auto=format&fit=crop&w=800&q=80', TRUE),

    ('DMS-003', 'Lumpia Kulit Tahu Udang 400g',
     'Olahan udang dan ayam cincang yang dibungkus kulit tahu gurih, bisa dikukus maupun digoreng renyah.',
     'Dimsum', 47000.00, 34000.00, 13000.00, 400.00, 450.00, 'https://images.unsplash.com/photo-1534422298391-e4f8c172dddb?auto=format&fit=crop&w=800&q=80', TRUE),

    ('DMS-004', 'Gyoza Ayam Sayur Grill 400g',
     'Pangsit Jepang berisi daging ayam dan sayuran segar, nikmat dimasak pan-seared maupun direbus dalam kuah kaldu.',
     'Dimsum', 41000.00, 29000.00, 12000.00, 400.00, 450.00, 'https://images.unsplash.com/photo-1541696432-82c6da8ce7bf?auto=format&fit=crop&w=800&q=80', TRUE)
ON CONFLICT (id_produk) DO UPDATE SET
    nama_produk = EXCLUDED.nama_produk,
    deskripsi_produk = EXCLUDED.deskripsi_produk,
    kategori = EXCLUDED.kategori,
    harga_eceran = EXCLUDED.harga_eceran,
    harga_beli = EXCLUDED.harga_beli,
    keuntungan = EXCLUDED.keuntungan,
    berat = EXCLUDED.berat,
    volume = EXCLUDED.volume,
    gambar = EXCLUDED.gambar,
    is_active = EXCLUDED.is_active;

-- ========================================================================================
-- 2. INSERT BATCH PRODUK (20 Tanggal Expired Utama yang Berbeda + 4 Batch Cadangan FEFO)
-- ========================================================================================
WITH raw_batches (id_produk, stok_awal, stok_online, exp_offset_days, harga_override, diskon) AS (
    VALUES
        -- ZONA 1: CLEARANCE SALE H-7 (Sisa 1 s/d 7 hari -> Diskon Otomatis 50%)
        ('NGT-001', 20, 15,   1, NULL::numeric, 50.00), -- H+1
        ('BKS-001', 25, 20,   2, NULL::numeric, 50.00), -- H+2
        ('SOS-001', 20, 18,   3, NULL::numeric, 50.00), -- H+3
        ('KTG-001', 30, 25,   4, NULL::numeric, 50.00), -- H+4
        ('DMS-001', 15, 12,   5, NULL::numeric, 50.00), -- H+5
        ('NGT-002', 25, 22,   7, NULL::numeric, 50.00), -- H+7

        -- ZONA 2: FEFO DEAL H-30 (Sisa 8 s/d 30 hari -> Diskon Otomatis 20%)
        ('BKS-002', 35, 30,   9, NULL::numeric, 20.00), -- H+9
        ('SOS-002', 30, 28,  12, NULL::numeric, 20.00), -- H+12
        ('KTG-002', 40, 35,  15, NULL::numeric, 20.00), -- H+15
        ('DMS-002', 30, 24,  18, NULL::numeric, 20.00), -- H+18
        ('NGT-003', 35, 32,  21, NULL::numeric, 20.00), -- H+21
        ('BKS-003', 30, 26,  25, NULL::numeric, 20.00), -- H+25
        ('SOS-003', 35, 30,  29, NULL::numeric, 20.00), -- H+29

        -- ZONA 3: STOK NORMAL / MASA SIMPAN PANJANG (> 30 hari -> Harga Normal)
        ('KTG-003', 50, 50,  40, NULL::numeric,  0.00), -- H+40
        ('DMS-003', 45, 45,  55, NULL::numeric,  0.00), -- H+55
        ('NGT-004', 60, 60,  70, NULL::numeric,  0.00), -- H+70
        ('BKS-004', 40, 40,  85, NULL::numeric,  0.00), -- H+85
        ('SOS-004', 55, 55, 120, NULL::numeric,  0.00), -- H+120
        ('KTG-004', 48, 48, 150, NULL::numeric,  0.00), -- H+150
        ('DMS-004', 52, 52, 180, NULL::numeric,  0.00), -- H+180

        -- BATCH CADANGAN (MULTI-BATCH FEFO) untuk menguji pengambilan stok lintas batch
        ('NGT-001', 40, 40,  95, NULL::numeric,  0.00), -- Batch ke-2 NGT-001 (Normal H+95)
        ('BKS-001', 50, 50, 110, NULL::numeric,  0.00), -- Batch ke-2 BKS-001 (Normal H+110)
        ('DMS-001', 35, 35, 130, NULL::numeric,  0.00), -- Batch ke-2 DMS-001 (Normal H+130)
        ('SOS-002', 45, 45, 140, NULL::numeric,  0.00)  -- Batch ke-2 SOS-002 (Normal H+140)
)
INSERT INTO produk_batches (
    id_prod_batch, id_produk, stok_awal, stok_online, tanggal_exp, harga_override, diskon
)
SELECT
    'B-' || replace(id_produk, '-', '') || '-' || to_char((CURRENT_DATE + (exp_offset_days || ' days')::interval)::date, 'YYMMDD'),
    id_produk,
    stok_awal,
    stok_online,
    (CURRENT_DATE + (exp_offset_days || ' days')::interval)::date,
    harga_override,
    diskon
FROM raw_batches
ON CONFLICT (id_prod_batch) DO UPDATE SET
    stok_awal = EXCLUDED.stok_awal,
    stok_online = EXCLUDED.stok_online,
    tanggal_exp = EXCLUDED.tanggal_exp,
    harga_override = EXCLUDED.harga_override,
    diskon = EXCLUDED.diskon,
    deleted_at = NULL;

-- ========================================================================================
-- 3. INSERT EXPIRY ALERTS (Untuk Seluruh Batch yang Kedaluwarsa <= 30 Hari)
-- ========================================================================================
INSERT INTO expiry_alerts (id_prod_batch, pesan, is_resolved, created_at, updated_at)
SELECT
    pb.id_prod_batch,
    CASE
        WHEN pb.tanggal_exp <= (CURRENT_DATE + INTERVAL '7 days')::date THEN
            'CLEARANCE 50%: Produk ' || p.nama_produk || ' (Batch: ' || pb.id_prod_batch || ') kedaluwarsa pada ' || pb.tanggal_exp::text
        ELSE
            'DARURAT (FEFO DEAL 20%): Produk ' || p.nama_produk || ' (Batch: ' || pb.id_prod_batch || ') kedaluwarsa pada ' || pb.tanggal_exp::text
    END,
    FALSE,
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP
FROM produk_batches pb
JOIN products p ON p.id_produk = pb.id_produk
WHERE pb.tanggal_exp <= (CURRENT_DATE + INTERVAL '30 days')::date
  AND pb.stok_online > 0
  AND pb.deleted_at IS NULL;

-- ========================================================================================
-- 4. INSERT TIERING PRICES (Aturan Harga Grosir Bertingkat untuk ke-20 Produk)
-- ========================================================================================
-- Tier 1: Pembelian 10 - 49 pcs (Diskon Grosir ~10% dari Harga Eceran)
INSERT INTO tiering_prices (id_produk, min_qty, max_qty, harga_per_unit)
SELECT
    id_produk,
    10,
    49,
    ROUND(harga_eceran * 0.90, -2)
FROM products;

-- Tier 2: Pembelian 50 - 500 pcs (Diskon Grosir ~18% dari Harga Eceran)
INSERT INTO tiering_prices (id_produk, min_qty, max_qty, harga_per_unit)
SELECT
    id_produk,
    50,
    500,
    ROUND(harga_eceran * 0.82, -2)
FROM products;

COMMIT;
