-- ========================================================================================
-- MIGRATION FILE: V7__eta_calibration.sql
-- Tujuan:
--   1. Tabel eta_calibration untuk kalibrasi faktor ETA per bucket jam (PAGI/SIANG/SORE/MALAM).
--   2. Kolom alasan_mode pada tabel deliveries untuk menyimpan penjelasan keputusan moda.
--   3. Indeks dicatat_pada pada eta_log untuk query jendela kalibrasi dan metrik.
-- Idempoten dan aman untuk data eksisting.
-- ========================================================================================

CREATE TABLE IF NOT EXISTS eta_calibration (
    bucket VARCHAR(20) PRIMARY KEY CHECK (bucket IN ('PAGI', 'SIANG', 'SORE', 'MALAM')),
    faktor NUMERIC(5, 3) NOT NULL DEFAULT 1.000,
    jumlah_sampel INTEGER NOT NULL DEFAULT 0,
    diperbarui_pada TIMESTAMPTZ
);

INSERT INTO eta_calibration (bucket, faktor, jumlah_sampel, diperbarui_pada)
VALUES
    ('PAGI', 1.000, 0, NULL),
    ('SIANG', 1.000, 0, NULL),
    ('SORE', 1.000, 0, NULL),
    ('MALAM', 1.000, 0, NULL)
ON CONFLICT (bucket) DO NOTHING;

ALTER TABLE deliveries ADD COLUMN IF NOT EXISTS alasan_mode TEXT;

CREATE INDEX IF NOT EXISTS idx_eta_log_dicatat_pada ON eta_log (dicatat_pada);
