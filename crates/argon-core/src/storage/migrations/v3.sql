-- v3: enforce non-negative/positive money invariants and valid direction/status enums via CHECK constraints.
-- Executed with PRAGMA foreign_keys = OFF before the transaction by storage::apply_numbered_migrations,
-- verified with PRAGMA foreign_key_check before commit, and foreign_keys = ON restored afterwards.

-- 1. cards: balance_tiyin >= 0
CREATE TABLE cards_new (
    id TEXT PRIMARY KEY,
    pan_masked TEXT NOT NULL,
    card_last4 TEXT NOT NULL,
    network TEXT NOT NULL,
    issuer_name TEXT,
    balance_tiyin INTEGER NOT NULL DEFAULT 0 CHECK (balance_tiyin >= 0),
    is_default INTEGER NOT NULL DEFAULT 0,
    created_at INTEGER NOT NULL
);

INSERT INTO cards_new (
    id, pan_masked, card_last4, network, issuer_name, balance_tiyin, is_default, created_at
)
SELECT
    id, pan_masked, card_last4, network, issuer_name, balance_tiyin, is_default, created_at
FROM cards;

DROP TABLE cards;
ALTER TABLE cards_new RENAME TO cards;

-- 2. transactions: amount_tiyin > 0, direction IN ('INFLOW', 'OUTFLOW'), status IN (...)
CREATE TABLE transactions_new (
    id TEXT PRIMARY KEY,
    card_id TEXT REFERENCES cards(id),
    card_last4 TEXT NOT NULL,
    direction TEXT NOT NULL CHECK (direction IN ('INFLOW', 'OUTFLOW')),
    amount_tiyin INTEGER NOT NULL CHECK (amount_tiyin > 0),
    currency TEXT NOT NULL DEFAULT 'UZS',
    category TEXT NOT NULL,
    merchant_or_recipient TEXT NOT NULL,
    source_channel TEXT NOT NULL DEFAULT 'APP',
    raw_hash TEXT,
    raw_source_masked TEXT,
    status TEXT NOT NULL CHECK (status IN ('COMPLETED', 'PENDING', 'FAILED', 'CANCELLED')),
    occurred_at INTEGER NOT NULL
);

INSERT INTO transactions_new (
    id, card_id, card_last4, direction, amount_tiyin, currency, category,
    merchant_or_recipient, source_channel, raw_hash, raw_source_masked, status, occurred_at
)
SELECT
    id, card_id, card_last4, direction, amount_tiyin, currency, category,
    merchant_or_recipient, source_channel, raw_hash, raw_source_masked, status, occurred_at
FROM transactions;

DROP TABLE transactions;
ALTER TABLE transactions_new RENAME TO transactions;

CREATE INDEX IF NOT EXISTS idx_transactions_dedup
    ON transactions(amount_tiyin, card_last4, occurred_at);

CREATE INDEX IF NOT EXISTS idx_transactions_outflow_occurred
    ON transactions(direction, status, occurred_at);

CREATE INDEX IF NOT EXISTS idx_transactions_occurred_desc
    ON transactions(occurred_at DESC);

CREATE INDEX IF NOT EXISTS idx_transactions_card_occurred
    ON transactions(card_id, occurred_at DESC);

CREATE INDEX IF NOT EXISTS idx_transactions_last4_occurred
    ON transactions(card_last4, occurred_at DESC);

CREATE INDEX IF NOT EXISTS idx_transactions_raw_hash
    ON transactions(raw_hash)
    WHERE raw_hash IS NOT NULL;

-- 3. pending_transactions: amount_tiyin > 0, status IN (...)
CREATE TABLE pending_transactions_new (
    id TEXT PRIMARY KEY,
    source_origin TEXT NOT NULL,
    source_card_id TEXT NOT NULL REFERENCES cards(id),
    recipient_contact_id TEXT REFERENCES contacts(id),
    recipient_display TEXT NOT NULL,
    recipient_token TEXT NOT NULL,
    amount_tiyin INTEGER NOT NULL CHECK (amount_tiyin > 0),
    currency TEXT NOT NULL DEFAULT 'UZS',
    requires_biometric INTEGER NOT NULL,
    payload_hash TEXT NOT NULL,
    status TEXT NOT NULL CHECK (status IN (
        'AWAITING_CONFIRMATION',
        'IN_FLIGHT',
        'EXECUTED',
        'PENDING_HANDOFF',
        'CONFIRMED',
        'CANCELLED',
        'EXPIRED',
        'FAILED'
    )),
    created_at INTEGER NOT NULL,
    expires_at INTEGER NOT NULL,
    target_bank TEXT NOT NULL DEFAULT '',
    handoff_created_at_ms INTEGER NOT NULL DEFAULT 0,
    client_request_id TEXT
);

INSERT INTO pending_transactions_new (
    id, source_origin, source_card_id, recipient_contact_id, recipient_display, recipient_token,
    amount_tiyin, currency, requires_biometric, payload_hash, status, created_at, expires_at,
    target_bank, handoff_created_at_ms, client_request_id
)
SELECT
    id, source_origin, source_card_id, recipient_contact_id, recipient_display, recipient_token,
    amount_tiyin, currency, requires_biometric, payload_hash, status, created_at, expires_at,
    target_bank, handoff_created_at_ms, client_request_id
FROM pending_transactions;

DROP TABLE pending_transactions;
ALTER TABLE pending_transactions_new RENAME TO pending_transactions;

CREATE INDEX IF NOT EXISTS idx_pending_tx_status
    ON pending_transactions(status);

CREATE INDEX IF NOT EXISTS idx_pending_tx_status_created
    ON pending_transactions(status, handoff_created_at_ms);

CREATE INDEX IF NOT EXISTS idx_pending_tx_status_amount
    ON pending_transactions(status, amount_tiyin);

CREATE INDEX IF NOT EXISTS idx_pending_tx_source_card
    ON pending_transactions(source_card_id);

CREATE INDEX IF NOT EXISTS idx_pending_tx_recipient_contact
    ON pending_transactions(recipient_contact_id);

CREATE UNIQUE INDEX IF NOT EXISTS idx_pending_tx_client_request_id
    ON pending_transactions(client_request_id)
    WHERE client_request_id IS NOT NULL;
