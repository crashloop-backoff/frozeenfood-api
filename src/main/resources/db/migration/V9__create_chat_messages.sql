-- ========================================================================================
-- MIGRATION FILE: V9__create_chat_messages.sql
-- Tujuan:
--   Menyediakan tabel penyimpanan permanen Live Chat Pelanggan <-> Admin (/api/chats/*).
--   Aman & idempoten untuk database eksisting.
-- ========================================================================================

CREATE TABLE IF NOT EXISTS chat_messages (
    id_message UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    id_customer UUID NOT NULL,
    sender_role VARCHAR(20) NOT NULL CHECK (sender_role IN ('CUSTOMER', 'ADMIN')),
    pesan TEXT NOT NULL,
    attached_product_json TEXT NULL,
    is_read BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_chat_customer FOREIGN KEY (id_customer) REFERENCES customers (id_user) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_chat_messages_customer_created
    ON chat_messages (id_customer, created_at ASC);

CREATE INDEX IF NOT EXISTS idx_chat_messages_unread
    ON chat_messages (id_customer, sender_role, is_read);
