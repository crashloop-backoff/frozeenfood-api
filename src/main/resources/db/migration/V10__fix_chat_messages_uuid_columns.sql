-- ========================================================================================
-- MIGRATION FILE: V10__fix_chat_messages_uuid_columns.sql
-- Tujuan:
--   Menyelaraskan tabel chat_messages apabila sebelumnya sudah pernah dibuat dengan
--   tipe kolom VARCHAR (id_customer / id_message) atau kolom legacy NOT NULL sebelum V9.
--   Aman & idempoten pada database baru maupun database dev eksisting.
-- ========================================================================================

DO $$
DECLARE
    v_id_customer_type TEXT;
    v_id_message_type  TEXT;
    v_col_name         TEXT;
BEGIN
    -- 1. Pastikan kolom id_customer bertipe UUID (menghindari error: operator does not exist: uuid = character varying)
    SELECT data_type INTO v_id_customer_type
    FROM information_schema.columns
    WHERE table_schema = current_schema()
      AND table_name = 'chat_messages'
      AND column_name = 'id_customer';

    IF v_id_customer_type IS NOT NULL AND v_id_customer_type <> 'uuid' THEN
        -- Hapus baris non-UUID atau yatim yang tidak cocok dengan customers.id_user
        DELETE FROM chat_messages
        WHERE id_customer IS NULL
           OR id_customer::text !~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
           OR id_customer::text NOT IN (SELECT id_user::text FROM customers);

        ALTER TABLE chat_messages
            ALTER COLUMN id_customer DROP DEFAULT,
            ALTER COLUMN id_customer TYPE UUID USING id_customer::uuid,
            ALTER COLUMN id_customer SET NOT NULL;
    END IF;

    -- 2. Pastikan kolom id_message bertipe UUID dengan default gen_random_uuid()
    SELECT data_type INTO v_id_message_type
    FROM information_schema.columns
    WHERE table_schema = current_schema()
      AND table_name = 'chat_messages'
      AND column_name = 'id_message';

    IF v_id_message_type IS NOT NULL AND v_id_message_type <> 'uuid' THEN
        UPDATE chat_messages
        SET id_message = gen_random_uuid()::text
        WHERE id_message IS NULL
           OR id_message::text !~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$';

        ALTER TABLE chat_messages
            ALTER COLUMN id_message DROP DEFAULT,
            ALTER COLUMN id_message TYPE UUID USING id_message::uuid,
            ALTER COLUMN id_message SET DEFAULT gen_random_uuid(),
            ALTER COLUMN id_message SET NOT NULL;
    END IF;

    -- 3. Longgarkan NOT NULL pada kolom legacy tambahan (selain PK) agar INSERT entity ChatMessage tidak gagal
    FOR v_col_name IN
        SELECT c.column_name
        FROM information_schema.columns c
        WHERE c.table_schema = current_schema()
          AND c.table_name = 'chat_messages'
          AND c.is_nullable = 'NO'
          AND c.column_name NOT IN (
              'id_message',
              'id_customer',
              'sender_role',
              'pesan',
              'attached_product_json',
              'is_read',
              'created_at'
          )
          AND c.column_name NOT IN (
              SELECT a.attname
              FROM pg_index i
              JOIN pg_attribute a
                ON a.attrelid = i.indrelid
               AND a.attnum = ANY(i.indkey)
              WHERE i.indrelid = 'chat_messages'::regclass
                AND i.indisprimary
          )
    LOOP
        EXECUTE format('ALTER TABLE chat_messages ALTER COLUMN %I DROP NOT NULL', v_col_name);
    END LOOP;

    -- 4. Pastikan foreign key fk_chat_customer terpasang
    IF NOT EXISTS (
        SELECT 1
        FROM pg_constraint
        WHERE conname = 'fk_chat_customer'
          AND conrelid = 'chat_messages'::regclass
    ) THEN
        DELETE FROM chat_messages
        WHERE id_customer NOT IN (SELECT id_user FROM customers);

        ALTER TABLE chat_messages
            ADD CONSTRAINT fk_chat_customer
            FOREIGN KEY (id_customer) REFERENCES customers (id_user) ON DELETE CASCADE;
    END IF;
END $$;

ALTER TABLE chat_messages
    ADD COLUMN IF NOT EXISTS attached_product_json TEXT NULL;

CREATE INDEX IF NOT EXISTS idx_chat_messages_customer_created
    ON chat_messages (id_customer, created_at ASC);

CREATE INDEX IF NOT EXISTS idx_chat_messages_unread
    ON chat_messages (id_customer, sender_role, is_read);
