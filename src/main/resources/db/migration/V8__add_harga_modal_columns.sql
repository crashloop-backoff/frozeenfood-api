-- ========================================================================================
-- MIGRATION FILE: V8__add_harga_modal_columns.sql
-- Tujuan:
--   1. Menambahkan kolom harga_modal (NULL = belum diisi) pada tabel products.
--   2. Menambahkan kolom harga_modal (override per batch, NULL = ikut produk) pada produk_batches.
--   3. Menambahkan kolom harga_modal_satuan (snapshot modal saat transaksi) pada order_items.
-- Aman & idempoten untuk data eksisting; tidak mengubah migrasi lama maupun kolom eksisting.
-- ========================================================================================

ALTER TABLE products
    ADD COLUMN IF NOT EXISTS harga_modal NUMERIC(14, 2) NULL
        CHECK (harga_modal IS NULL OR harga_modal >= 0);

ALTER TABLE produk_batches
    ADD COLUMN IF NOT EXISTS harga_modal NUMERIC(14, 2) NULL
        CHECK (harga_modal IS NULL OR harga_modal >= 0);

ALTER TABLE order_items
    ADD COLUMN IF NOT EXISTS harga_modal_satuan NUMERIC(14, 2) NULL
        CHECK (harga_modal_satuan IS NULL OR harga_modal_satuan >= 0);
