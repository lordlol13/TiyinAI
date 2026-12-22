use crate::error::CoreError;
use p256::elliptic_curve::rand_core::{OsRng, RngCore};
use rusqlite::Connection;
use secrecy::{ExposeSecret, SecretSlice, SecretString};

/// Generates a fresh 32-byte key from the OS CSPRNG.
pub fn generate_ephemeral_db_key() -> [u8; 32] {
    let mut key = [0u8; 32];
    OsRng.fill_bytes(&mut key);
    key
}

/// Generates `len` cryptographically random bytes from the OS CSPRNG.
pub fn generate_ephemeral_bytes(len: usize) -> Vec<u8> {
    let mut bytes = vec![0u8; len];
    OsRng.fill_bytes(&mut bytes);
    bytes
}

const MIGRATION_V1_SQL: &str = include_str!("migrations/v1.sql");

const NUMBERED_MIGRATIONS: &[(u32, &str)] = &[
    (2, include_str!("migrations/v2.sql")),
    (3, include_str!("migrations/v3.sql")),
];

#[cfg(feature = "experimental")]
const SCHEMA_EXPERIMENTAL_SQL: &str = include_str!("schema_experimental.sql");

pub const CURRENT_SCHEMA_VERSION: u32 = 3;

const ENSURE_V1_INDEXES_SQL: &str = "
    CREATE INDEX IF NOT EXISTS idx_transactions_outflow_occurred
        ON transactions(direction, status, occurred_at);
    CREATE INDEX IF NOT EXISTS idx_transactions_occurred_desc
        ON transactions(occurred_at DESC);
    CREATE INDEX IF NOT EXISTS idx_transactions_card_occurred
        ON transactions(card_id, occurred_at DESC);
    CREATE INDEX IF NOT EXISTS idx_transactions_last4_occurred
        ON transactions(card_last4, occurred_at DESC);
    CREATE INDEX IF NOT EXISTS idx_pending_tx_status
        ON pending_transactions(status);
    CREATE INDEX IF NOT EXISTS idx_pending_tx_source_card
        ON pending_transactions(source_card_id);
    CREATE INDEX IF NOT EXISTS idx_pending_tx_recipient_contact
        ON pending_transactions(recipient_contact_id);
    CREATE INDEX IF NOT EXISTS idx_chat_items_status_remind
        ON chat_items(status, remind_at);
    CREATE INDEX IF NOT EXISTS idx_chat_items_trigger_lookup
        ON chat_items(trigger_kind, trigger_ref_id, status);
    CREATE INDEX IF NOT EXISTS idx_chat_items_pending_tx
        ON chat_items(pending_tx_id);
    CREATE INDEX IF NOT EXISTS idx_network_log_ts_id
        ON network_log(ts DESC, id DESC);
";

const ENSURE_SMART_HANDOFF_V1_SQL: &str = "
    CREATE INDEX IF NOT EXISTS idx_pending_tx_status_created
        ON pending_transactions(status, handoff_created_at_ms);
    CREATE INDEX IF NOT EXISTS idx_pending_tx_status_amount
        ON pending_transactions(status, amount_tiyin);
    CREATE TABLE IF NOT EXISTS reconciled_notifications (
        raw_hash TEXT PRIMARY KEY,
        bank TEXT NOT NULL,
        amount_uzs INTEGER NOT NULL,
        timestamp_ms INTEGER NOT NULL,
        pending_tx_id TEXT REFERENCES pending_transactions(id) ON DELETE SET NULL,
        transaction_id TEXT,
        reconciled_at_ms INTEGER NOT NULL
    );
    CREATE INDEX IF NOT EXISTS idx_reconciled_notifications_pending_tx
        ON reconciled_notifications(pending_tx_id);
";

fn apply_numbered_migrations(conn: &mut Connection) -> Result<(), CoreError> {
    let current: u32 = conn.query_row("PRAGMA user_version;", [], |r| r.get(0))?;
    if current > CURRENT_SCHEMA_VERSION {
        return Err(CoreError::StorageError {
            reason: format!(
                "База данных создана более новой версией приложения (схема {current} > {CURRENT_SCHEMA_VERSION})"
            ),
        });
    }
    for &(version, sql) in NUMBERED_MIGRATIONS {
        if version <= current {
            continue;
        }
        conn.pragma_update(None, "foreign_keys", "OFF")?;
        let res = (|| -> Result<(), CoreError> {
            let tx = conn.transaction()?;
            tx.execute_batch(sql)?;
            let fk_violations: Vec<String> = {
                let mut stmt = tx.prepare("PRAGMA foreign_key_check;")?;
                let rows = stmt
                    .query_map([], |r| r.get::<_, String>(0))?
                    .collect::<Result<Vec<_>, _>>()?;
                rows
            };
            if !fk_violations.is_empty() {
                return Err(CoreError::StorageError {
                    reason: format!(
                        "Foreign key check failed during v{version} migration: {fk_violations:?}"
                    ),
                });
            }
            tx.pragma_update(None, "user_version", version)?;
            tx.commit()?;
            Ok(())
        })();
        let _ = conn.pragma_update(None, "foreign_keys", "ON");
        res?;
    }
    Ok(())
}

fn ensure_v1_smart_handoff_schema(conn: &Connection) -> Result<(), CoreError> {
    let mut stmt = conn.prepare("PRAGMA table_info(pending_transactions)")?;
    let cols: Vec<String> = stmt
        .query_map([], |r| r.get::<_, String>(1))?
        .collect::<Result<Vec<_>, _>>()?;
    drop(stmt);

    if !cols.iter().any(|c| c == "target_bank") {
        conn.execute(
            "ALTER TABLE pending_transactions ADD COLUMN target_bank TEXT NOT NULL DEFAULT ''",
            [],
        )?;
    }
    if !cols.iter().any(|c| c == "handoff_created_at_ms") {
        conn.execute(
            "ALTER TABLE pending_transactions ADD COLUMN handoff_created_at_ms INTEGER NOT NULL DEFAULT 0",
            [],
        )?;
    }

    let has_handoff_indexes: bool = conn.query_row(
        "SELECT (SELECT EXISTS(SELECT 1 FROM sqlite_master WHERE type = 'index' AND name = 'idx_reconciled_notifications_pending_tx'))
                AND (SELECT EXISTS(SELECT 1 FROM sqlite_master WHERE type = 'index' AND name = 'idx_pending_tx_status_amount'))",
        [],
        |r| r.get::<_, i64>(0).map(|v| v != 0),
    )?;
    if !has_handoff_indexes {
        conn.execute_batch(ENSURE_SMART_HANDOFF_V1_SQL)?;
    }
    Ok(())
}

pub struct EncryptedStorage {
    conn: Connection,
}

impl EncryptedStorage {
    pub fn open_secret(db_path: &str, key: SecretSlice<u8>) -> Result<Self, CoreError> {
        Self::open(db_path, key.expose_secret())
    }

    pub fn open(db_path: &str, key_bytes: &[u8]) -> Result<Self, CoreError> {
        if key_bytes.len() != 32 {
            return Err(CoreError::InvalidEncryptionKey);
        }

        let mut conn = Connection::open(db_path)?;

        let hex_key = SecretString::from(hex::encode(key_bytes));
        let pragma_stmt = SecretString::from(format!("PRAGMA key = \"x'{}'\";", hex_key.expose_secret()));
        drop(hex_key);

        conn.execute_batch(pragma_stmt.expose_secret())?;
        drop(pragma_stmt);

        conn.query_row("SELECT count(*) FROM sqlite_master;", [], |_| Ok(()))
            .map_err(|_| CoreError::InvalidEncryptionKey)?;

        conn.execute_batch(
            "PRAGMA busy_timeout = 5000;
             PRAGMA journal_mode = WAL;
             PRAGMA synchronous = NORMAL;
             PRAGMA temp_store = MEMORY;
             PRAGMA cache_size = -2000;
             PRAGMA foreign_keys = ON;
             PRAGMA secure_delete = ON;",
        )?;

        let current_version: u32 =
            conn.query_row("PRAGMA user_version;", [], |r| r.get(0))?;

        if current_version < 1 {
            conn.execute_batch(MIGRATION_V1_SQL)?;
        } else {
            let has_all_v1_indexes: bool = conn.query_row(
                "SELECT EXISTS(SELECT 1 FROM sqlite_master WHERE type = 'index' AND name = 'idx_network_log_ts_id')",
                [],
                |r| r.get::<_, i64>(0).map(|v| v != 0),
            )?;
            if !has_all_v1_indexes {
                conn.execute_batch(ENSURE_V1_INDEXES_SQL)?;
            }
            ensure_v1_smart_handoff_schema(&conn)?;
        }

        apply_numbered_migrations(&mut conn)?;

        #[cfg(feature = "experimental")]
        {
            conn.execute_batch(SCHEMA_EXPERIMENTAL_SQL)?;
        }

        crate::analytics::register_search_functions(&conn)?;
        crate::tx_pipeline::recover_stuck_in_flight_txs(&mut conn)?;

        Ok(Self { conn })
    }

    pub fn user_version(&self) -> Result<u32, CoreError> {
        let v: u32 = self
            .conn
            .query_row("PRAGMA user_version;", [], |r| r.get(0))?;
        Ok(v)
    }

    pub fn conn(&self) -> &Connection {
        &self.conn
    }

    pub fn conn_mut(&mut self) -> &mut Connection {
        &mut self.conn
    }
}
