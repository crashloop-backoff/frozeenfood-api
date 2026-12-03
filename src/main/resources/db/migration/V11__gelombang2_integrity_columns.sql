-- Gelombang 2: Integritas FEFO, Optimistic Lock, Expiry Alert Level, & Standarisasi Berat (gram)

ALTER TABLE produk_batches
    ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0;

ALTER TABLE produk_batches
    ADD COLUMN IF NOT EXISTS manual_pricing BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE expiry_alerts
    ADD COLUMN IF NOT EXISTS alert_level VARCHAR(20);

ALTER TABLE expiry_alerts
    ALTER COLUMN pesan TYPE TEXT;

UPDATE expiry_alerts
SET alert_level = CASE
    WHEN UPPER(pesan) LIKE 'EXPIRED%' THEN 'EXPIRED'
    WHEN UPPER(pesan) LIKE 'CLEARANCE%' THEN 'CLEARANCE'
    ELSE 'NEAR_EXPIRY'
END
WHERE alert_level IS NULL;

ALTER TABLE expiry_alerts
    ALTER COLUMN alert_level SET DEFAULT 'NEAR_EXPIRY';

CREATE INDEX IF NOT EXISTS idx_expiry_alerts_batch_level
    ON expiry_alerts (id_prod_batch, alert_level);

-- Standarisasi satuan berat produk ke GRAM (migrasi data lama yang terlanjur tersimpan dalam kg <= 50)
UPDATE products
SET berat = ROUND(berat * 1000, 2)
WHERE berat > 0 AND berat <= 50;
