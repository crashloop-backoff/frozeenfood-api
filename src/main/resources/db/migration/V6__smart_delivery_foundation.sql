
-- ========================================================================================
-- MIGRATION FILE: V6__smart_delivery_foundation.sql
-- Tujuan: Fondasi siklus pengiriman Smart Delivery (delivery_trips, kolom trip & slot pada
--         deliveries, serta tabel historis eta_log).
-- Catatan: Idempoten dan aman untuk data eksisting.
--          Kolom deliveries.estimasi_tiba sudah ditambahkan pada V3__smart_delivery_columns.sql
--          bertipe TIMESTAMP (jam dinding WIB) dan dipakai oleh DeliveryService/NotaPdfService,
--          sehingga tipe kolom tersebut dipertahankan demi kompatibilitas.
-- ========================================================================================

-- 1. Tabel delivery_trips
CREATE TABLE IF NOT EXISTS delivery_trips (
    id_trip UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    nomor_kurir INTEGER NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'RENCANA' CHECK (
        status IN ('RENCANA', 'DISETUJUI', 'BERJALAN', 'SELESAI', 'DIBATALKAN')
    ),
    berangkat_perkiraan TIMESTAMPTZ,
    pulang_perkiraan TIMESTAMPTZ,
    berangkat_aktual TIMESTAMPTZ,
    selesai_aktual TIMESTAMPTZ,
    total_jarak_km NUMERIC(8, 2),
    total_menit INTEGER,
    beban_kg NUMERIC(8, 3),
    beban_liter NUMERIC(8, 3),
    sumber_rute VARCHAR(20),
    km_baseline_individual NUMERIC(8, 2),
    km_baseline_urutan_masuk NUMERIC(8, 2),
    garis_rute_json TEXT NULL,
    dibuat_pada TIMESTAMPTZ DEFAULT NOW(),
    disetujui_oleh VARCHAR(100) NULL,
    disetujui_pada TIMESTAMPTZ NULL
);

CREATE INDEX IF NOT EXISTS idx_delivery_trips_status ON delivery_trips (status);
CREATE INDEX IF NOT EXISTS idx_delivery_trips_berangkat_perkiraan ON delivery_trips (berangkat_perkiraan);
CREATE INDEX IF NOT EXISTS idx_delivery_trips_dibuat_pada ON delivery_trips (dibuat_pada);

-- 2. Tambahan kolom pada tabel deliveries (semua nullable atau punya default agar aman untuk data lama)
ALTER TABLE deliveries ADD COLUMN IF NOT EXISTS id_trip UUID;
ALTER TABLE deliveries ADD COLUMN IF NOT EXISTS urutan_stop INTEGER;
ALTER TABLE deliveries ADD COLUMN IF NOT EXISTS estimasi_tiba TIMESTAMP;
ALTER TABLE deliveries ADD COLUMN IF NOT EXISTS aktual_tiba TIMESTAMPTZ;
ALTER TABLE deliveries ADD COLUMN IF NOT EXISTS slot_mulai TIMESTAMPTZ;
ALTER TABLE deliveries ADD COLUMN IF NOT EXISTS slot_selesai TIMESTAMPTZ;
ALTER TABLE deliveries ADD COLUMN IF NOT EXISTS prioritas INTEGER NOT NULL DEFAULT 0;
ALTER TABLE deliveries ADD COLUMN IF NOT EXISTS menit_estimasi_ruas INTEGER;
ALTER TABLE deliveries ADD COLUMN IF NOT EXISTS jarak_ruas_km NUMERIC(8, 2);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'fk_deliveries_trip'
    ) THEN
        ALTER TABLE deliveries
            ADD CONSTRAINT fk_deliveries_trip
            FOREIGN KEY (id_trip) REFERENCES delivery_trips (id_trip)
            ON DELETE SET NULL;
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_deliveries_id_trip ON deliveries (id_trip);
CREATE INDEX IF NOT EXISTS idx_deliveries_slot_mulai ON deliveries (slot_mulai);

-- 3. Tabel eta_log (pencatatan estimasi vs aktual per ruas pengiriman)
CREATE TABLE IF NOT EXISTS eta_log (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    id_delivery UUID,
    id_trip UUID,
    jam_berangkat SMALLINT CHECK (jam_berangkat >= 0 AND jam_berangkat <= 23),
    hari_minggu SMALLINT CHECK (hari_minggu >= 1 AND hari_minggu <= 7),
    jarak_km NUMERIC(8, 2),
    estimasi_menit INTEGER,
    aktual_menit INTEGER,
    sumber_rute VARCHAR(20),
    dicatat_pada TIMESTAMPTZ DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_eta_log_id_trip ON eta_log (id_trip);
CREATE INDEX IF NOT EXISTS idx_eta_log_id_delivery ON eta_log (id_delivery);
