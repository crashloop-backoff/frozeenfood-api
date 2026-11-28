-- ========================================================================================
-- SKRIP DEMO / PENGUJIAN: Reset Pengiriman Uji untuk Rencana Otomatis Ulang
-- ========================================================================================
-- PERINGATAN:
--   Skrip ini HANYA untuk data uji/demo (JANGAN dijalankan pada database produksi!).
--   Tujuan: membuka kembali baris `deliveries` tertentu agar dapat dipilih ulang oleh
--   perencana otomatis (POST /api/deliveries/rencana-otomatis), serta membersihkan
--   `delivery_trips` dan `eta_log` yang terkait dengan pengiriman uji tersebut.
--
-- YANG TIDAK DISENTUH:
--   - Tabel `orders` dan status pesanan
--   - Tabel `payments` dan status pembayaran
--   - Koordinat tujuan (`latitude_tujuan`, `longitude_tujuan`), alamat, ongkir, & slot
--
-- CARA PAKAI (psql / pgAdmin):
--   1. Sesuaikan daftar UUID pada klausa `WHERE id_deliv IN (...)` di bawah.
--   2. Jalankan seluruh blok transaksi. Periksa output SELECT sebelum dan sesudah.
--   3. Jika ingin mencoba tanpa menyimpan permanen, ganti `COMMIT;` menjadi `ROLLBACK;`.
-- ========================================================================================

BEGIN;

-- 1. Tangkap daftar delivery target dan id_trip terkait SEBELUM kolom id_trip dikosongkan.
--    UBAH daftar UUID di klausa IN berikut sesuai data pengiriman uji/demo Anda:
CREATE TEMP TABLE _demo_target_deliveries ON COMMIT DROP AS
SELECT id_deliv, id_trip
FROM deliveries
WHERE id_deliv IN (
    '0700aa24-162b-433c-aaa9-5797af11ceca'::uuid,
    '7f3fe4eb-cb05-489e-a110-97d3fede26cb'::uuid,
    'ed91a354-d3c2-457a-8176-560d870b6ec1'::uuid,
    '50d1b26a-fb03-4c62-a633-9c297967d936'::uuid
);

-- ----------------------------------------------------------------------------------------
-- PEMERIKSAAN SEBELUM RESET
-- ----------------------------------------------------------------------------------------
SELECT
    id_deliv,
    pelaksana,
    status_delivery,
    id_trip,
    urutan_stop,
    estimasi_tiba,
    aktual_tiba,
    menit_estimasi_ruas,
    jarak_ruas_km,
    latitude_tujuan,
    longitude_tujuan
FROM deliveries
WHERE id_deliv IN (SELECT id_deliv FROM _demo_target_deliveries)
ORDER BY id_trip NULLS LAST, urutan_stop NULLS LAST;

SELECT
    id_trip,
    nomor_kurir,
    status,
    sumber_rute,
    (garis_rute_json IS NOT NULL) AS ada_garis_rute,
    dibuat_pada
FROM delivery_trips
WHERE id_trip IN (
    SELECT DISTINCT id_trip FROM _demo_target_deliveries WHERE id_trip IS NOT NULL
)
ORDER BY dibuat_pada DESC;

SELECT COUNT(*) AS jumlah_eta_log_terkait_sebelum
FROM eta_log
WHERE id_delivery IN (SELECT id_deliv FROM _demo_target_deliveries)
   OR id_trip IN (
       SELECT DISTINCT id_trip FROM _demo_target_deliveries WHERE id_trip IS NOT NULL
   );

-- ----------------------------------------------------------------------------------------
-- 2. Hapus catatan eta_log yang terkait dengan delivery / trip uji tersebut
-- ----------------------------------------------------------------------------------------
DELETE FROM eta_log
WHERE id_delivery IN (SELECT id_deliv FROM _demo_target_deliveries)
   OR id_trip IN (
       SELECT DISTINCT id_trip FROM _demo_target_deliveries WHERE id_trip IS NOT NULL
   );

-- ----------------------------------------------------------------------------------------
-- 3. Buka kembali delivery uji sebagai kandidat rencana (MENUNGGU_PICKUP, lepaskan trip)
--    Kolom pesanan/pembayaran tidak disentuh.
-- ----------------------------------------------------------------------------------------
UPDATE deliveries
SET status_delivery     = 'MENUNGGU_PICKUP',
    id_trip             = NULL,
    urutan_stop         = NULL,
    estimasi_tiba       = NULL,
    aktual_tiba         = NULL,
    menit_estimasi_ruas = NULL,
    jarak_ruas_km       = NULL,
    updated_at          = NOW()
WHERE id_deliv IN (SELECT id_deliv FROM _demo_target_deliveries);

-- ----------------------------------------------------------------------------------------
-- 4. Hapus trip yang terkait delivery uji (hanya bila tidak lagi memiliki stop lain)
-- ----------------------------------------------------------------------------------------
DELETE FROM delivery_trips
WHERE id_trip IN (
    SELECT DISTINCT id_trip FROM _demo_target_deliveries WHERE id_trip IS NOT NULL
)
  AND NOT EXISTS (
      SELECT 1
      FROM deliveries d
      WHERE d.id_trip = delivery_trips.id_trip
  );

-- ----------------------------------------------------------------------------------------
-- PEMERIKSAAN SESUDAH RESET
-- ----------------------------------------------------------------------------------------
SELECT
    id_deliv,
    pelaksana,
    status_delivery,
    id_trip,
    urutan_stop,
    estimasi_tiba,
    aktual_tiba,
    menit_estimasi_ruas,
    jarak_ruas_km,
    latitude_tujuan,
    longitude_tujuan
FROM deliveries
WHERE id_deliv IN (SELECT id_deliv FROM _demo_target_deliveries)
ORDER BY id_deliv;

SELECT COUNT(*) AS jumlah_trip_terkait_sesudah
FROM delivery_trips
WHERE id_trip IN (
    SELECT DISTINCT id_trip FROM _demo_target_deliveries WHERE id_trip IS NOT NULL
);

SELECT COUNT(*) AS jumlah_eta_log_terkait_sesudah
FROM eta_log
WHERE id_delivery IN (SELECT id_deliv FROM _demo_target_deliveries)
   OR id_trip IN (
       SELECT DISTINCT id_trip FROM _demo_target_deliveries WHERE id_trip IS NOT NULL
   );

COMMIT;
