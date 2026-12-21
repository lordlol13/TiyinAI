#![allow(linker_messages)]

use argon_core::ai_engine::{parse_command_tier0_ru, propose_command_cascade_ru};
use argon_core::config::AppConfigs;
use argon_core::ecdsa_p256::derive_spki_and_sign_for_test;
use argon_core::error::CoreError;
use argon_core::storage::{EncryptedStorage, CURRENT_SCHEMA_VERSION};
use argon_core::types::{AuthProof, CommandProposal, IngestOutcome, TxOrigin};
use argon_core::ArgonCore;
use uuid::Uuid;

fn test_configs_json() -> (String, String, String) {
    (
        include_str!("../../../config/card_bins.json").to_string(),
        include_str!("../../../config/notification_rules.json").to_string(),
        include_str!("../../../config/engine_limits.json").to_string(),
    )
}

fn test_configs() -> AppConfigs {
    let (bins, rules, limits) = test_configs_json();
    AppConfigs::from_json_strs(&bins, &rules, &limits).unwrap()
}

fn open_core(db_path: &str) -> ArgonCore {
    let (bins, rules, limits) = test_configs_json();
    ArgonCore::new(
        db_path.to_string(),
        b"0123456789abcdef0123456789abcdef".to_vec(),
        bins,
        rules,
        limits,
    )
    .expect("ArgonCore init")
}

fn count_pending_rows(db_path: &str) -> i64 {
    let storage = EncryptedStorage::open(db_path, b"0123456789abcdef0123456789abcdef").unwrap();
    storage
        .conn()
        .query_row("SELECT COUNT(*) FROM pending_transactions", [], |r| r.get(0))
        .unwrap()
}

fn temp_db_path(label: &str) -> std::path::PathBuf {
    std::env::temp_dir().join(format!("argon_audit_{label}_{}.db", Uuid::new_v4()))
}

fn cleanup_db(path: &std::path::Path) {
    let _ = std::fs::remove_file(path);
    let _ = std::fs::remove_file(format!("{}-wal", path.display()));
    let _ = std::fs::remove_file(format!("{}-shm", path.display()));
}

#[test]
fn voice_limit_boundary_99999_100000_100001_and_fractional_tiyin() {
    let core = open_core(":memory:");
    let now_ts = 1_735_000_000i64;
    let card = core
        .add_user_card("4187 8000 0000 4911".to_string(), 100_000_000, true, now_ts)
        .unwrap();
    core.add_contact_with_aliases(
        "Папа".to_string(),
        "8600 4900 0000 0000".to_string(),
        "8600490000000000".to_string(),
        vec!["папа".to_string()],
        now_ts,
    )
    .unwrap();

    let std_secret: [u8; 32] = [0x11; 32];
    let bio_secret: [u8; 32] = [0x22; 32];
    let (std_spki, _) = derive_spki_and_sign_for_test(&std_secret, b"std");
    let (bio_spki, _) = derive_spki_and_sign_for_test(&bio_secret, b"bio");
    core.register_confirmation_public_key(std_spki).unwrap();
    core.register_biometric_confirmation_pubkey_hex(hex::encode(bio_spki))
        .unwrap();

    let p99 = core
        .create_transfer_proposal(
            card.id.clone(),
            "папе".to_string(),
            9_999_900,
            "Переведи папе 99999 сум".to_string(),
            TxOrigin::Voice,
            now_ts + 1,
        )
        .unwrap();
    assert!(!p99.requires_biometric);
    let (_, sig99) = derive_spki_and_sign_for_test(&std_secret, p99.payload_hash.as_bytes());
    core.confirm_and_execute_tx(
        p99.id,
        AuthProof::BiometricOrButtonConfirmed {
            signed_payload_hash: p99.payload_hash,
            keystore_signature_hex: hex::encode(sig99),
        },
        now_ts + 2,
    )
    .unwrap();

    let p100 = core
        .create_transfer_proposal(
            card.id.clone(),
            "папе".to_string(),
            10_000_000,
            "Переведи папе 100000 сум".to_string(),
            TxOrigin::Voice,
            now_ts + 3,
        )
        .unwrap();
    assert!(!p100.requires_biometric);
    let (_, sig100) = derive_spki_and_sign_for_test(&std_secret, p100.payload_hash.as_bytes());
    core.confirm_and_execute_tx(
        p100.id,
        AuthProof::BiometricOrButtonConfirmed {
            signed_payload_hash: p100.payload_hash,
            keystore_signature_hex: hex::encode(sig100),
        },
        now_ts + 4,
    )
    .unwrap();

    for (idx, (amt, text)) in [
        (10_000_100i64, "Переведи папе 100001 сум"),
        (10_000_001i64, "Переведи папе 100000.01 сум"),
    ]
    .into_iter()
    .enumerate()
    {
        let p = core
            .create_transfer_proposal(
                card.id.clone(),
                "папе".to_string(),
                amt,
                text.to_string(),
                TxOrigin::Voice,
                now_ts + 10 + idx as i64,
            )
            .unwrap();
        assert!(p.requires_biometric, "Expected biometric for {amt} tiyin");

        let (_, std_sig) = derive_spki_and_sign_for_test(&std_secret, p.payload_hash.as_bytes());
        assert!(matches!(
            core.confirm_and_execute_tx(
                p.id.clone(),
                AuthProof::BiometricOrButtonConfirmed {
                    signed_payload_hash: p.payload_hash.clone(),
                    keystore_signature_hex: hex::encode(std_sig),
                },
                now_ts + 20 + idx as i64,
            ),
            Err(CoreError::BiometricRequired)
        ));

        let (_, bio_sig) = derive_spki_and_sign_for_test(&bio_secret, p.payload_hash.as_bytes());
        core.confirm_and_execute_tx(
            p.id,
            AuthProof::BiometricOrButtonConfirmed {
                signed_payload_hash: p.payload_hash,
                keystore_signature_hex: hex::encode(bio_sig),
            },
            now_ts + 30 + idx as i64,
        )
        .unwrap();
    }

    assert_eq!(
        core.get_total_balance_tiyin().unwrap(),
        100_000_000 - (9_999_900 + 10_000_000 + 10_000_100 + 10_000_001)
    );
}

#[test]
fn double_tap_cancel_insufficient_funds_and_tamper_protection() {
    let core = open_core(":memory:");
    let now_ts = 1_735_000_000i64;
    let card = core
        .add_user_card("4187 8000 0000 4911".to_string(), 15_000_000, true, now_ts)
        .unwrap();
    core.add_contact_with_aliases(
        "Мама".to_string(),
        "9860 3500 0000 0009".to_string(),
        "9860350012340009".to_string(),
        vec!["мама".to_string()],
        now_ts,
    )
    .unwrap();

    let bio_secret: [u8; 32] = [0x33; 32];
    let (bio_spki, _) = derive_spki_and_sign_for_test(&bio_secret, b"bio");
    core.register_biometric_confirmation_pubkey_hex(hex::encode(bio_spki))
        .unwrap();

    let p = core
        .create_transfer_proposal(
            card.id.clone(),
            "маме".to_string(),
            5_000_000,
            "Переведи маме 50000 сум".to_string(),
            TxOrigin::Text,
            now_ts + 1,
        )
        .unwrap();
    let (_, sig) = derive_spki_and_sign_for_test(&bio_secret, p.payload_hash.as_bytes());
    let proof = AuthProof::BiometricOrButtonConfirmed {
        signed_payload_hash: p.payload_hash.clone(),
        keystore_signature_hex: hex::encode(sig),
    };
    core.confirm_and_execute_tx(p.id.clone(), proof.clone(), now_ts + 2)
        .unwrap();
    assert!(matches!(
        core.confirm_and_execute_tx(p.id, proof, now_ts + 3),
        Err(CoreError::PendingTxInvalidStatus { .. })
    ));
    assert_eq!(core.get_total_balance_tiyin().unwrap(), 10_000_000);

    let pc = core
        .create_transfer_proposal(
            card.id.clone(),
            "маме".to_string(),
            2_000_000,
            "Переведи маме 20000 сум".to_string(),
            TxOrigin::Text,
            now_ts + 4,
        )
        .unwrap();
    core.cancel_pending_tx(pc.id.clone()).unwrap();
    let (_, sig_c) = derive_spki_and_sign_for_test(&bio_secret, pc.payload_hash.as_bytes());
    assert!(matches!(
        core.confirm_and_execute_tx(
            pc.id,
            AuthProof::BiometricOrButtonConfirmed {
                signed_payload_hash: pc.payload_hash,
                keystore_signature_hex: hex::encode(sig_c),
            },
            now_ts + 5,
        ),
        Err(CoreError::PendingTxInvalidStatus { .. })
    ));
    assert_eq!(core.get_total_balance_tiyin().unwrap(), 10_000_000);

    let pi = core
        .create_transfer_proposal(
            card.id.clone(),
            "маме".to_string(),
            20_000_000,
            "Переведи маме 200000 сум".to_string(),
            TxOrigin::Text,
            now_ts + 6,
        )
        .unwrap();
    let (_, sig_i) = derive_spki_and_sign_for_test(&bio_secret, pi.payload_hash.as_bytes());
    assert!(matches!(
        core.confirm_and_execute_tx(
            pi.id,
            AuthProof::BiometricOrButtonConfirmed {
                signed_payload_hash: pi.payload_hash,
                keystore_signature_hex: hex::encode(sig_i),
            },
            now_ts + 7,
        ),
        Err(CoreError::InsufficientFunds)
    ));
    assert_eq!(core.get_total_balance_tiyin().unwrap(), 10_000_000);

    let pt = core
        .create_transfer_proposal(
            card.id,
            "маме".to_string(),
            1_000_000,
            "Переведи маме 10000 сум".to_string(),
            TxOrigin::Text,
            now_ts + 8,
        )
        .unwrap();
    let fake_hash = "deadbeef".repeat(8);
    let (_, sig_t) = derive_spki_and_sign_for_test(&bio_secret, fake_hash.as_bytes());
    assert!(matches!(
        core.confirm_and_execute_tx(
            pt.id,
            AuthProof::BiometricOrButtonConfirmed {
                signed_payload_hash: fake_hash,
                keystore_signature_hex: hex::encode(sig_t),
            },
            now_ts + 9,
        ),
        Err(CoreError::PayloadHashMismatch)
    ));
    assert_eq!(core.get_total_balance_tiyin().unwrap(), 10_000_000);
}

#[test]
fn in_flight_crash_recovery_and_notification_dedup_across_reopen() {
    let db_path = temp_db_path("recovery");
    let db_str = db_path.to_str().unwrap().to_string();
    let now_ts = 1_735_000_000i64;

    let card_id;
    let ptx_id;
    {
        let core = open_core(&db_str);
        let card = core
            .add_user_card("4187 8000 0000 4911".to_string(), 50_000_000, true, now_ts)
            .unwrap();
        card_id = card.id.clone();
        core.add_contact_with_aliases(
            "Брат".to_string(),
            "8600 4900 0000 0000".to_string(),
            "8600490000000000".to_string(),
            vec!["брат".to_string()],
            now_ts,
        )
        .unwrap();

        let ptx = core
            .create_transfer_proposal(
                card.id,
                "брату".to_string(),
                10_000_000,
                "Переведи брату 100000 сум".to_string(),
                TxOrigin::Text,
                now_ts + 1,
            )
            .unwrap();
        ptx_id = ptx.id;

        let outcome = core
            .ingest_notification_with_title(
                "uz.kapitalbank.android".to_string(),
                Some("UZCARD".to_string()),
                "Pokupka: Karta *4911, 50 000.00 UZS, KORZINKA, ostatok 450 000 UZS".to_string(),
                now_ts + 2,
            )
            .unwrap();
        assert!(matches!(outcome, IngestOutcome::RecordedExpense { .. }));
    }

    {
        let storage = EncryptedStorage::open(&db_str, b"0123456789abcdef0123456789abcdef").unwrap();
        storage
            .conn()
            .execute(
                "UPDATE cards SET balance_tiyin = balance_tiyin - 10000000 WHERE id = ?1",
                [&card_id],
            )
            .unwrap();
        storage
            .conn()
            .execute(
                "UPDATE pending_transactions SET status = 'IN_FLIGHT' WHERE id = ?1",
                [&ptx_id],
            )
            .unwrap();
    }

    {
        let core = open_core(&db_str);
        let recovered = core.get_pending_tx(ptx_id).unwrap();
        assert_ne!(recovered.status, "IN_FLIGHT");
        assert_eq!(core.get_total_balance_tiyin().unwrap(), 50_000_000);
        let txs_before = core.get_wallet_snapshot().unwrap().transactions.len();
        assert_eq!(txs_before, 1);

        let dup = core
            .ingest_notification_with_title(
                "uz.kapitalbank.android".to_string(),
                Some("UZCARD".to_string()),
                "Pokupka: Karta *4911, 50 000.00 UZS, KORZINKA, ostatok 450 000 UZS".to_string(),
                now_ts + 2,
            )
            .unwrap();
        assert!(matches!(dup, IngestOutcome::DuplicateIgnored));
        assert_eq!(core.get_total_balance_tiyin().unwrap(), 50_000_000);
        let txs_after = core.get_wallet_snapshot().unwrap().transactions.len();
        assert_eq!(txs_after, 1);
    }

    cleanup_db(&db_path);
}

#[test]
fn failed_migration_transaction_rolls_back_atomically_on_disposable_db() {
    let db_path = temp_db_path("mig_rollback");
    let db_str = db_path.to_str().unwrap().to_string();
    let key = b"0123456789abcdef0123456789abcdef";

    {
        let mut storage = EncryptedStorage::open(&db_str, key).unwrap();
        storage
            .conn()
            .execute(
                "INSERT INTO cards (id, pan_masked, card_last4, network, balance_tiyin, is_default, created_at)
                 VALUES ('c_keep', '8600 **** **** 1234', '1234', 'UZCARD', 777000, 1, 1735000000)",
                [],
            )
            .unwrap();

        let tx_res: Result<(), rusqlite::Error> = (|| {
            let tx = storage.conn_mut().transaction()?;
            tx.execute_batch(
                "CREATE TABLE mig_temp_should_vanish (id INTEGER PRIMARY KEY);
                 PRAGMA user_version = 99;
                 THIS IS INVALID SQL;",
            )?;
            tx.commit()?;
            Ok(())
        })();
        assert!(tx_res.is_err());
    }

    let storage = EncryptedStorage::open(&db_str, key).unwrap();
    assert_eq!(storage.user_version().unwrap(), CURRENT_SCHEMA_VERSION);
    let balance: i64 = storage
        .conn()
        .query_row("SELECT balance_tiyin FROM cards WHERE id = 'c_keep'", [], |r| {
            r.get(0)
        })
        .unwrap();
    assert_eq!(balance, 777_000);
    let temp_exists: bool = storage
        .conn()
        .query_row(
            "SELECT EXISTS(SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'mig_temp_should_vanish')",
            [],
            |r| r.get::<_, i64>(0).map(|v| v != 0),
        )
        .unwrap();
    assert!(!temp_exists);

    cleanup_db(&db_path);
}

#[test]
fn non_command_mentions_ambiguous_missing_and_invalid_llm_create_zero_pending_rows() {
    let db_path = temp_db_path("assistant_safety");
    let db_str = db_path.to_str().unwrap().to_string();
    let now_ts = 1_735_000_000i64;

    let card_id;
    {
        let core = open_core(&db_str);
        let card = core
            .add_user_card("4187 8000 0000 4911".to_string(), 50_000_000, true, now_ts)
            .unwrap();
        card_id = card.id;
        core.add_contact_with_aliases(
            "Папа Uzcard".to_string(),
            "8600 4900 0000 0000".to_string(),
            "8600490000000000".to_string(),
            vec!["папа".to_string()],
            now_ts,
        )
        .unwrap();
        core.add_contact_with_aliases(
            "Папа Humo".to_string(),
            "9860 3500 0000 0009".to_string(),
            "9860350000000009".to_string(),
            vec!["папа".to_string()],
            now_ts,
        )
        .unwrap();

        let non_commands = [
            "Сколько стоит перевести папе 50 000 сум?",
            "Папа попросил перевести 50 000 сум",
            "Вчера перевел папе 50 000 сум",
            "Не переводи папе 50 000 сум",
            "Как оплатить свет 100 000 сум?",
            "Переведи папе 50к или 100к",
            "Переведи 50000 сум",
        ];
        for text in non_commands {
            assert!(
                parse_command_tier0_ru(text).is_err(),
                "Expected non-command/ambiguous rejection for `{text}`"
            );
            let proposal = core
                .propose_command_ru(card_id.clone(), text.to_string(), TxOrigin::Text, now_ts + 1)
                .unwrap();
            assert!(
                matches!(proposal, CommandProposal::NeedsClarification { .. }),
                "Expected NeedsClarification for `{text}`, got {proposal:?}"
            );
        }

        let disambig = core
            .propose_command_ru(
                card_id.clone(),
                "Переведи папе 50 000 сум".to_string(),
                TxOrigin::Text,
                now_ts + 2,
            )
            .unwrap();
        assert!(matches!(disambig, CommandProposal::Disambiguation { .. }));
    }

    {
        let cfg = test_configs();
        let storage = EncryptedStorage::open(&db_str, b"0123456789abcdef0123456789abcdef").unwrap();
        let bad_llm = |_: &str| -> Result<(String, u32), CoreError> {
            Ok(("not valid json {{{".to_string(), 8))
        };
        let prop = propose_command_cascade_ru(
            storage.conn(),
            &cfg,
            &card_id,
            "сделай перевод папе пожалуйста",
            TxOrigin::Text,
            now_ts + 3,
            Some(("mock-llm", &bad_llm)),
        )
        .unwrap();
        assert!(matches!(prop, CommandProposal::NeedsClarification { .. }));
    }

    assert_eq!(count_pending_rows(&db_str), 0);
    cleanup_db(&db_path);
}

#[test]
fn round2_schema_valid_mock_llm_cannot_propose_payment_for_blocked_or_non_command_inputs() {
    use argon_core::ai_engine::{
        propose_command_tier1_only_ru, resolve_tier1_result_ru,
    };
    use std::sync::atomic::{AtomicUsize, Ordering};

    let db_path = temp_db_path("round2_intent_guard");
    let db_str = db_path.to_str().unwrap().to_string();
    let now_ts = 1_735_000_000i64;

    let card_id;
    let bio_secret: [u8; 32] = [0x44; 32];
    {
        let core = open_core(&db_str);
        let card = core
            .add_user_card("4187 8000 0000 4911".to_string(), 50_000_000, true, now_ts)
            .unwrap();
        card_id = card.id;
        core.add_contact_with_aliases(
            "Папа".to_string(),
            "8600 4900 0000 0000".to_string(),
            "8600490000000000".to_string(),
            vec!["папа".to_string()],
            now_ts,
        )
        .unwrap();
        let (bio_spki, _) = derive_spki_and_sign_for_test(&bio_secret, b"bio");
        core.register_biometric_confirmation_pubkey_hex(hex::encode(bio_spki))
            .unwrap();

        let blocked_cases = [
            "Не переводи папе 50 000 сум",
            "Сколько стоит перевести папе 50 000 сум?",
            "  СкОлЬкО   стоит   перевести   папе   50 000   сум  ",
            "Папа попросил перевести 50 000 сум",
            "Вчера перевёл папе 50 000 сум",
            "Переведи папе 50к или 100к",
        ];
        let valid_tool_json =
            r#"{"tool":"transfer_money","recipient":"папе","amount_span":"50 000"}"#;
        let valid_v2_json = r#"{"intent":"TRANSFER","recipient":"папе","amount_span":"50 000"}"#;

        let cfg = test_configs();
        let storage =
            EncryptedStorage::open(&db_str, b"0123456789abcdef0123456789abcdef").unwrap();

        for text in blocked_cases {
            for mock_json in [valid_tool_json, valid_v2_json] {
                let calls = AtomicUsize::new(0);
                let infer = |_: &str| -> Result<(String, u32), CoreError> {
                    calls.fetch_add(1, Ordering::SeqCst);
                    Ok((mock_json.to_string(), 7))
                };

                let p_cascade = propose_command_cascade_ru(
                    storage.conn(),
                    &cfg,
                    &card_id,
                    text,
                    TxOrigin::Text,
                    now_ts + 1,
                    Some(("mock-llm", &infer)),
                )
                .unwrap();
                assert!(
                    matches!(p_cascade, CommandProposal::NeedsClarification { .. }),
                    "Cascade must reject `{text}` with mock `{mock_json}`, got {p_cascade:?}"
                );
                assert_eq!(calls.load(Ordering::SeqCst), 0, "Model must not be called for `{text}`");

                let p_t1 = propose_command_tier1_only_ru(
                    storage.conn(),
                    &cfg,
                    &card_id,
                    text,
                    TxOrigin::Text,
                    now_ts + 2,
                    "mock-llm",
                    &infer,
                )
                .unwrap();
                assert!(
                    matches!(p_t1, CommandProposal::NeedsClarification { .. }),
                    "Tier1-only must reject `{text}`, got {p_t1:?}"
                );
                assert_eq!(calls.load(Ordering::SeqCst), 0, "Model must not be called in tier1-only for `{text}`");

                let p_ext = resolve_tier1_result_ru(
                    storage.conn(),
                    &cfg,
                    &card_id,
                    text,
                    TxOrigin::Text,
                    now_ts + 3,
                    Some(("mock-llm", mock_json, 7)),
                )
                .unwrap();
                assert!(
                    matches!(p_ext, CommandProposal::NeedsClarification { .. }),
                    "resolve_tier1_result_ru must reject `{text}`, got {p_ext:?}"
                );

                let p_core = core
                    .propose_command_with_external_tier1_ru(
                        card_id.clone(),
                        text.to_string(),
                        TxOrigin::Text,
                        now_ts + 4,
                        Some(("mock-llm", mock_json, 7)),
                    )
                    .unwrap();
                assert!(
                    matches!(p_core, CommandProposal::NeedsClarification { .. }),
                    "ArgonCore wrapper must reject `{text}`, got {p_core:?}"
                );
            }
        }

        let bal = core
            .propose_command_ru(
                card_id.clone(),
                "Какой сейчас баланс?".to_string(),
                TxOrigin::Text,
                now_ts + 10,
            )
            .unwrap();
        assert!(matches!(bal, CommandProposal::SpendSummary { .. }));

        let reminder_json = r#"{"tool":"schedule_bill_payment","title":"Интернет","category":"INTERNET","amount_span":"150 000","due_day":15}"#;
        let rem = core
            .propose_command_with_external_tier1_ru(
                card_id.clone(),
                "Напомни платить за интернет 150 000 сум 15 числа".to_string(),
                TxOrigin::Text,
                now_ts + 11,
                Some(("mock-llm", reminder_json, 5)),
            )
            .unwrap();
        assert!(matches!(rem, CommandProposal::BillScheduleProposed { .. }));

        let chat_calls = AtomicUsize::new(0);
        let chat_infer = |_: &str| -> Result<(String, u32), CoreError> {
            chat_calls.fetch_add(1, Ordering::SeqCst);
            Ok((r#"{"tool":"ask_clarification","reason":"NOT_FINANCIAL"}"#.to_string(), 4))
        };
        let chat = propose_command_cascade_ru(
            storage.conn(),
            &cfg,
            &card_id,
            "Какая погода в Ташкенте?",
            TxOrigin::Text,
            now_ts + 12,
            Some(("mock-llm", &chat_infer)),
        )
        .unwrap();
        assert!(matches!(chat, CommandProposal::NeedsClarification { .. }));
        assert_eq!(chat_calls.load(Ordering::SeqCst), 1);

        assert_eq!(count_pending_rows(&db_str), 0);
        assert_eq!(core.get_total_balance_tiyin().unwrap(), 50_000_000);

        let pos = core
            .propose_command_with_external_tier1_ru(
                card_id,
                "Переведи папе 50 000 сум".to_string(),
                TxOrigin::Text,
                now_ts + 20,
                Some(("mock-llm", valid_tool_json, 7)),
            )
            .unwrap();
        let pending = match pos {
            CommandProposal::PaymentProposed { pending_tx, .. } => pending_tx,
            other => panic!("Expected PaymentProposed positive control, got {other:?}"),
        };
        assert_eq!(pending.status, "AWAITING_CONFIRMATION");
        assert_eq!(count_pending_rows(&db_str), 1);
        assert_eq!(core.get_total_balance_tiyin().unwrap(), 50_000_000);

        let (_, sig) = derive_spki_and_sign_for_test(&bio_secret, pending.payload_hash.as_bytes());
        core.confirm_and_execute_tx(
            pending.id,
            AuthProof::BiometricOrButtonConfirmed {
                signed_payload_hash: pending.payload_hash,
                keystore_signature_hex: hex::encode(sig),
            },
            now_ts + 21,
        )
        .unwrap();
        assert_eq!(core.get_total_balance_tiyin().unwrap(), 45_000_000);
    }

    cleanup_db(&db_path);
}

#[test]
fn monthly_spend_summary_localizes_internal_all_and_category_codes() {
    let core = open_core(":memory:");
    let now_ts = 1_735_000_000i64;
    let card = core
        .add_user_card("4187 8000 0000 4911".to_string(), 50_000_000, true, now_ts)
        .unwrap();

    let proposal = core
        .propose_command_ru(
            card.id,
            "Сколько я потратил за месяц?".to_string(),
            TxOrigin::Text,
            now_ts + 1,
        )
        .unwrap();
    match proposal {
        CommandProposal::SpendSummary {
            category,
            summary_ru,
            ..
        } => {
            assert_eq!(category, "ALL");
            assert!(
                !summary_ru.contains("ALL"),
                "Spend summary leaked internal ALL code: {summary_ru}"
            );
            assert!(
                summary_ru.starts_with("Все расходы за этот месяц:"),
                "Unexpected summary text: {summary_ru}"
            );
        }
        other => panic!("Expected SpendSummary, got {other:?}"),
    }

    let groceries = argon_core::ai_engine::format_spend_summary_ru("GROCERIES", 2_500_000);
    assert!(groceries.contains("Продукты"));
    assert!(!groceries.contains("GROCERIES"));
}
