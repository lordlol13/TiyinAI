use argon_core::storage::{EncryptedStorage, CURRENT_SCHEMA_VERSION};
use uuid::Uuid;

#[test]
fn v2_populated_database_migrates_cleanly_to_v3_and_enforces_check_constraints() {
    let path = std::env::temp_dir().join(format!("argon_v3_ok_{}.db", Uuid::new_v4()));
    let path_str = path.to_str().unwrap().to_string();
    let key = b"0123456789abcdef0123456789abcdef";

    {
        let storage = EncryptedStorage::open(&path_str, key).unwrap();
        // Simulate a populated v2 database (without v3 CHECK constraints)
        storage
            .conn()
            .execute_batch(
                "PRAGMA foreign_keys = OFF;
                 DROP TABLE pending_transactions;
                 DROP TABLE transactions;
                 DROP TABLE cards;
                 CREATE TABLE cards (
                     id TEXT PRIMARY KEY,
                     pan_masked TEXT NOT NULL,
                     card_last4 TEXT NOT NULL,
                     network TEXT NOT NULL,
                     issuer_name TEXT,
                     balance_tiyin INTEGER NOT NULL DEFAULT 0,
                     is_default INTEGER NOT NULL DEFAULT 0,
                     created_at INTEGER NOT NULL
                 );
                 CREATE TABLE transactions (
                     id TEXT PRIMARY KEY,
                     card_id TEXT REFERENCES cards(id),
                     card_last4 TEXT NOT NULL,
                     direction TEXT NOT NULL,
                     amount_tiyin INTEGER NOT NULL,
                     currency TEXT NOT NULL DEFAULT 'UZS',
                     category TEXT NOT NULL,
                     merchant_or_recipient TEXT NOT NULL,
                     source_channel TEXT NOT NULL DEFAULT 'APP',
                     raw_hash TEXT,
                     raw_source_masked TEXT,
                     status TEXT NOT NULL,
                     occurred_at INTEGER NOT NULL
                 );
                 CREATE TABLE pending_transactions (
                     id TEXT PRIMARY KEY,
                     source_origin TEXT NOT NULL,
                     source_card_id TEXT NOT NULL REFERENCES cards(id),
                     recipient_contact_id TEXT REFERENCES contacts(id),
                     recipient_display TEXT NOT NULL,
                     recipient_token TEXT NOT NULL,
                     amount_tiyin INTEGER NOT NULL,
                     currency TEXT NOT NULL DEFAULT 'UZS',
                     requires_biometric INTEGER NOT NULL,
                     payload_hash TEXT NOT NULL,
                     status TEXT NOT NULL,
                     created_at INTEGER NOT NULL,
                     expires_at INTEGER NOT NULL,
                     target_bank TEXT NOT NULL DEFAULT '',
                     handoff_created_at_ms INTEGER NOT NULL DEFAULT 0,
                     client_request_id TEXT
                 );
                 INSERT INTO cards (id, pan_masked, card_last4, network, balance_tiyin, is_default, created_at)
                 VALUES ('c1', '8600 **** **** 0001', '0001', 'UZCARD', 500000, 1, 1730000000);
                 INSERT INTO transactions (id, card_id, card_last4, direction, amount_tiyin, category, merchant_or_recipient, status, occurred_at)
                 VALUES ('tx1', 'c1', '0001', 'OUTFLOW', 100000, 'FOOD', 'Cafe', 'COMPLETED', 1730000001);
                 INSERT INTO pending_transactions (id, source_origin, source_card_id, recipient_display, recipient_token, amount_tiyin, requires_biometric, payload_hash, status, created_at, expires_at, client_request_id)
                 VALUES ('ptx1', 'TEXT', 'c1', 'Papa', 'tok', 50000, 0, 'h1', 'AWAITING_CONFIRMATION', 1730000002, 1730000302, 'req-1');
                 PRAGMA user_version = 2;
                 PRAGMA foreign_keys = ON;",
            )
            .unwrap();
    }

    let storage = EncryptedStorage::open(&path_str, key).unwrap();
    assert_eq!(storage.user_version().unwrap(), CURRENT_SCHEMA_VERSION);
    assert_eq!(CURRENT_SCHEMA_VERSION, 3);

    // Existing rows survived
    let balance: i64 = storage
        .conn()
        .query_row("SELECT balance_tiyin FROM cards WHERE id = 'c1'", [], |r| r.get(0))
        .unwrap();
    assert_eq!(balance, 500_000);

    // CHECK constraints reject invalid inserts
    assert!(
        storage
            .conn()
            .execute(
                "INSERT INTO cards (id, pan_masked, card_last4, network, balance_tiyin, is_default, created_at)
                 VALUES ('c_bad', '8600 **** **** 0002', '0002', 'UZCARD', -1, 0, 1730000000)",
                [],
            )
            .is_err()
    );
    assert!(
        storage
            .conn()
            .execute(
                "INSERT INTO transactions (id, card_id, card_last4, direction, amount_tiyin, category, merchant_or_recipient, status, occurred_at)
                 VALUES ('tx_bad_amt', 'c1', '0001', 'OUTFLOW', 0, 'FOOD', 'Cafe', 'COMPLETED', 1730000001)",
                [],
            )
            .is_err()
    );
    assert!(
        storage
            .conn()
            .execute(
                "INSERT INTO transactions (id, card_id, card_last4, direction, amount_tiyin, category, merchant_or_recipient, status, occurred_at)
                 VALUES ('tx_bad_dir', 'c1', '0001', 'SIDEWAYS', 100, 'FOOD', 'Cafe', 'COMPLETED', 1730000001)",
                [],
            )
            .is_err()
    );
    assert!(
        storage
            .conn()
            .execute(
                "INSERT INTO pending_transactions (id, source_origin, source_card_id, recipient_display, recipient_token, amount_tiyin, requires_biometric, payload_hash, status, created_at, expires_at)
                 VALUES ('ptx_bad_status', 'TEXT', 'c1', 'Papa', 'tok', 100, 0, 'h2', 'BOGUS_STATUS', 1730000002, 1730000302)",
                [],
            )
            .is_err()
    );

    for suffix in ["", "-wal", "-shm"] {
        let _ = std::fs::remove_file(format!("{path_str}{suffix}"));
    }
}

#[test]
fn v3_migration_aborts_cleanly_and_preserves_v2_when_existing_row_violates_check() {
    let path = std::env::temp_dir().join(format!("argon_v3_bad_{}.db", Uuid::new_v4()));
    let path_str = path.to_str().unwrap().to_string();
    let key = b"0123456789abcdef0123456789abcdef";

    {
        let storage = EncryptedStorage::open(&path_str, key).unwrap();
        storage
            .conn()
            .execute_batch(
                "PRAGMA foreign_keys = OFF;
                 DROP TABLE pending_transactions;
                 DROP TABLE transactions;
                 DROP TABLE cards;
                 CREATE TABLE cards (
                     id TEXT PRIMARY KEY,
                     pan_masked TEXT NOT NULL,
                     card_last4 TEXT NOT NULL,
                     network TEXT NOT NULL,
                     issuer_name TEXT,
                     balance_tiyin INTEGER NOT NULL DEFAULT 0,
                     is_default INTEGER NOT NULL DEFAULT 0,
                     created_at INTEGER NOT NULL
                 );
                 CREATE TABLE transactions (
                     id TEXT PRIMARY KEY,
                     card_id TEXT REFERENCES cards(id),
                     card_last4 TEXT NOT NULL,
                     direction TEXT NOT NULL,
                     amount_tiyin INTEGER NOT NULL,
                     currency TEXT NOT NULL DEFAULT 'UZS',
                     category TEXT NOT NULL,
                     merchant_or_recipient TEXT NOT NULL,
                     source_channel TEXT NOT NULL DEFAULT 'APP',
                     raw_hash TEXT,
                     raw_source_masked TEXT,
                     status TEXT NOT NULL,
                     occurred_at INTEGER NOT NULL
                 );
                 CREATE TABLE pending_transactions (
                     id TEXT PRIMARY KEY,
                     source_origin TEXT NOT NULL,
                     source_card_id TEXT NOT NULL REFERENCES cards(id),
                     recipient_contact_id TEXT REFERENCES contacts(id),
                     recipient_display TEXT NOT NULL,
                     recipient_token TEXT NOT NULL,
                     amount_tiyin INTEGER NOT NULL,
                     currency TEXT NOT NULL DEFAULT 'UZS',
                     requires_biometric INTEGER NOT NULL,
                     payload_hash TEXT NOT NULL,
                     status TEXT NOT NULL,
                     created_at INTEGER NOT NULL,
                     expires_at INTEGER NOT NULL,
                     target_bank TEXT NOT NULL DEFAULT '',
                     handoff_created_at_ms INTEGER NOT NULL DEFAULT 0,
                     client_request_id TEXT
                 );
                 INSERT INTO cards (id, pan_masked, card_last4, network, balance_tiyin, is_default, created_at)
                 VALUES ('c1', '8600 **** **** 0001', '0001', 'UZCARD', 500000, 1, 1730000000);
                 INSERT INTO transactions (id, card_id, card_last4, direction, amount_tiyin, category, merchant_or_recipient, status, occurred_at)
                 VALUES ('tx_zero', 'c1', '0001', 'OUTFLOW', 0, 'FOOD', 'LegacyZero', 'COMPLETED', 1730000001);
                 PRAGMA user_version = 2;
                 PRAGMA foreign_keys = ON;",
            )
            .unwrap();
    }

    // Opening must fail cleanly without dropping data or bumping user_version
    let err = EncryptedStorage::open(&path_str, key);
    assert!(err.is_err(), "Expected v3 migration to abort on amount_tiyin = 0");

    // Verify with raw SQLCipher connection that user_version is still 2 and row is preserved
    let raw = rusqlite::Connection::open(&path_str).unwrap();
    let hex_key: String = key.iter().map(|b| format!("{b:02x}")).collect();
    raw.pragma_update(None, "key", format!("x'{hex_key}'")).unwrap();
    let version: u32 = raw.query_row("PRAGMA user_version;", [], |r| r.get(0)).unwrap();
    assert_eq!(version, 2);
    let merchant: String = raw
        .query_row("SELECT merchant_or_recipient FROM transactions WHERE id = 'tx_zero'", [], |r| r.get(0))
        .unwrap();
    assert_eq!(merchant, "LegacyZero");

    for suffix in ["", "-wal", "-shm"] {
        let _ = std::fs::remove_file(format!("{path_str}{suffix}"));
    }
}
