-- Gelombang 3: Pengamanan Pembayaran Midtrans (C-03)
-- Menambahkan kolom midtrans_order_id pada tabel payments agar sesi Snap & webhook/sync-status
-- selalu terikat ke ID order Midtrans unik yang dihasilkan oleh backend.

ALTER TABLE payments
    ADD COLUMN IF NOT EXISTS midtrans_order_id VARCHAR(120);

CREATE UNIQUE INDEX IF NOT EXISTS uq_payments_midtrans_order_id
    ON payments (midtrans_order_id)
    WHERE midtrans_order_id IS NOT NULL;
