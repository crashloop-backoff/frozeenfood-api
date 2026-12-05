-- ========================================================================================
-- SKRIP DEMO / PENGUJIAN: Pengisian Awal Harga Modal Produk (ASUMSI 70% dari Harga Eceran)
-- ========================================================================================
-- PERINGATAN PENTING:
--   1. JANGAN dijalankan otomatis oleh aplikasi atau migrasi Flyway!
--   2. Nilai 70% dari harga_eceran HANYALAH ASUMSI UNTUK DEMO/PENGUJIAN agar laporan laba
--      kotor memiliki data contoh. Untuk operasional nyata, WAJIB mengganti harga_modal
--      setiap produk (dan batch bila berbeda) dengan harga modal pembelian sebenarnya
--      melalui menu Admin -> Produk & Batch FEFO.
--   3. Skrip ini HANYA mengisi baris products yang kolom harga_modal-nya masih NULL,
--      sehingga harga modal yang sudah diisi manual oleh admin TIDAK akan tertimpa.
--
-- CARA PAKAI (psql / pgAdmin):
--   - Jalankan blok transaksi di bawah, periksa hasil SELECT sebelum & sesudah.
--   - Untuk simulasi tanpa menyimpan permanen, ganti COMMIT; menjadi ROLLBACK;.
-- ========================================================================================

BEGIN;

-- Pemeriksaan sebelum pengisian (produk yang harga_modal masih NULL)
SELECT
    id_produk,
    nama_produk,
    harga_eceran,
    harga_modal AS harga_modal_sebelum,
    ROUND(harga_eceran * 0.70, 2) AS estimasi_demo_70_persen
FROM products
WHERE harga_modal IS NULL
ORDER BY id_produk;

-- Isi harga_modal = 70% dari harga_eceran HANYA untuk produk yang masih NULL
-- (ASUMSI DEMO — ganti dengan modal pembelian sebenarnya di produksi!)
UPDATE products
SET harga_modal = ROUND(harga_eceran * 0.70, 2)
WHERE harga_modal IS NULL
  AND harga_eceran IS NOT NULL
  AND harga_eceran >= 0;

-- Pemeriksaan sesudah pengisian
SELECT
    id_produk,
    nama_produk,
    harga_eceran,
    harga_modal AS harga_modal_sesudah,
    ROUND(harga_eceran - harga_modal, 2) AS estimasi_laba_unit
FROM products
ORDER BY id_produk;

COMMIT;
