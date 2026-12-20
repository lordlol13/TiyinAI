ALTER TABLE pending_transactions ADD COLUMN client_request_id TEXT;

CREATE UNIQUE INDEX IF NOT EXISTS idx_pending_tx_client_request_id
    ON pending_transactions(client_request_id)
    WHERE client_request_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_transactions_raw_hash
    ON transactions(raw_hash)
    WHERE raw_hash IS NOT NULL;
