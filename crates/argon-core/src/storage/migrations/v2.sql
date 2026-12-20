-- v2: idempotent transfer submission and fast lookup of captured-credit dedup keys.
-- Applied inside one transaction by storage::apply_numbered_migrations; user_version is set by the runner.

-- A client-generated key per user attempt: retrying the same attempt returns the same pending
-- transfer instead of creating a second one.
ALTER TABLE pending_transactions ADD COLUMN client_request_id TEXT;

CREATE UNIQUE INDEX IF NOT EXISTS idx_pending_tx_client_request_id
    ON pending_transactions(client_request_id)
    WHERE client_request_id IS NOT NULL;

-- Non-unique on purpose: existing ledgers may already contain repeated hashes from older builds,
-- and a UNIQUE index would make this migration fail on them. Uniqueness for captured credits is
-- enforced transactionally in tx_pipeline::record_incoming_transfer_dedup.
CREATE INDEX IF NOT EXISTS idx_transactions_raw_hash
    ON transactions(raw_hash)
    WHERE raw_hash IS NOT NULL;
