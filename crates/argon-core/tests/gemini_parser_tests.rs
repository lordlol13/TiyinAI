use argon_core::config::AppConfigs;
use argon_core::error::CoreError;
use argon_core::parser::{
    classify_merchant_ru, extract_all_uzs_amounts_as_tiyin, ingest_notification_with_title,
    ingest_shared_text, verify_amount_in_text,
};
use argon_core::storage::EncryptedStorage;
use argon_core::types::IngestOutcome;

fn load_test_configs() -> AppConfigs {
    let card_bins = include_str!("../../../config/card_bins.json");
    let notif_rules = include_str!("../../../config/notification_rules.json");
    let limits = include_str!("../../../config/engine_limits.json");
    AppConfigs::from_json_strs(card_bins, notif_rules, limits).expect("valid test configs")
}

fn open_mem_storage() -> EncryptedStorage {
    let key = argon_core::storage::generate_ephemeral_db_key();
    EncryptedStorage::open(":memory:", &key).expect("open in-memory storage")
}

#[test]
fn parser_extracts_boundary_amounts_99999_100000_100001() {
    assert_eq!(
        extract_all_uzs_amounts_as_tiyin("Перевод 99 999 сум"),
        vec![9_999_900]
    );
    assert_eq!(
        extract_all_uzs_amounts_as_tiyin("Перевод 100 000 сум"),
        vec![10_000_000]
    );
    assert_eq!(
        extract_all_uzs_amounts_as_tiyin("Перевод 100 001 сум"),
        vec![10_000_100]
    );
}

#[test]
fn parser_handles_nbsp_and_comma_dot_decimals() {
    let nbsp_text = "Оплата 1\u{00a0}250\u{00a0}000,50 UZS в Korzinka";
    assert_eq!(
        extract_all_uzs_amounts_as_tiyin(nbsp_text),
        vec![125_000_050]
    );
    assert_eq!(
        extract_all_uzs_amounts_as_tiyin("Пополнение 1,5 млн сум"),
        vec![150_000_000]
    );
    assert_eq!(
        extract_all_uzs_amounts_as_tiyin("Скинь 2.5k на кофе"),
        vec![250_000]
    );
}

#[test]
fn parser_handles_russian_and_uzbek_latin_cyrillic_amounts() {
    assert_eq!(
        extract_all_uzs_amounts_as_tiyin("Отправь пятьдесят тысяч маме"),
        vec![5_000_000]
    );
    assert_eq!(
        extract_all_uzs_amounts_as_tiyin("Перевод полтора миллиона папе"),
        vec![150_000_000]
    );
    assert_eq!(
        extract_all_uzs_amounts_as_tiyin("25 ming so'm yubor"),
        vec![2_500_000]
    );
    assert_eq!(
        extract_all_uzs_amounts_as_tiyin("50 минг сум"),
        vec![5_000_000]
    );
    assert_eq!(
        extract_all_uzs_amounts_as_tiyin("o'n ming so'm"),
        vec![1_000_000]
    );
    assert_eq!(
        extract_all_uzs_amounts_as_tiyin("yarim million"),
        vec![50_000_000]
    );
}

#[test]
fn verify_amount_in_text_accepts_present_and_rejects_absent_or_non_positive() {
    assert!(verify_amount_in_text(10_000_000, "Переведи 100 000 сум").is_ok());
    assert!(matches!(
        verify_amount_in_text(0, "0 сум"),
        Err(CoreError::InvalidAmount)
    ));
    assert!(matches!(
        verify_amount_in_text(-500, "500 сум"),
        Err(CoreError::InvalidAmount)
    ));
    assert!(matches!(
        verify_amount_in_text(7_500_000, "Оплата 50 000 сум"),
        Err(CoreError::AmountVerificationFailed {
            amount_tiyin: 7_500_000
        })
    ));
}

#[test]
fn classify_merchant_ru_maps_known_and_unknown_merchants() {
    let cfg = load_test_configs();
    let korzinka = classify_merchant_ru("Korzinka Tashkent", &cfg.notifications);
    assert_eq!(korzinka, "GROCERIES");

    let unknown = classify_merchant_ru("UnmappedLocalShop123", &cfg.notifications);
    assert_eq!(unknown, "OTHER");
}

#[test]
fn ingest_notification_rejects_untrusted_source_package() {
    let cfg = load_test_configs();
    let storage = open_mem_storage();
    let res = ingest_notification_with_title(
        storage.conn(),
        &cfg.notifications,
        cfg.limits.dedup_window_secs,
        "com.evil.fakebank",
        Some("Payme"),
        "Оплата 50 000 сум, Korzinka, карта *4911",
        1_735_000_000,
    );
    match res {
        Err(CoreError::UntrustedNotificationSource { package_name }) => {
            assert_eq!(package_name, "com.evil.fakebank");
        }
        other => panic!("expected UntrustedNotificationSource, got {other:?}"),
    }
}

#[test]
fn ingest_notification_filters_non_allowlisted_sms_sender() {
    let cfg = load_test_configs();
    let storage = open_mem_storage();
    let res = ingest_notification_with_title(
        storage.conn(),
        &cfg.notifications,
        cfg.limits.dedup_window_secs,
        "com.google.android.apps.messaging",
        Some("RandomSpamSender"),
        "Оплата 50 000 сум, Korzinka, карта *4911",
        1_735_000_000,
    )
    .expect("ingest call completes");
    assert_eq!(res, IngestOutcome::IgnoredNotAllowed);
}

#[test]
fn ingest_notification_records_expense_and_deduplicates_within_window() {
    let cfg = load_test_configs();
    let storage = open_mem_storage();
    let first = ingest_notification_with_title(
        storage.conn(),
        &cfg.notifications,
        300,
        "uz.dida.payme",
        Some("Payme"),
        "Payme: Оплата 85 000 сум, карта *4911, Korzinka",
        1_735_000_100,
    )
    .expect("first ingest succeeds");

    match first {
        IngestOutcome::RecordedExpense {
            amount_tiyin,
            category,
            ..
        } => {
            assert_eq!(amount_tiyin, 8_500_000);
            assert_eq!(category, "GROCERIES");
        }
        other => panic!("expected RecordedExpense, got {other:?}"),
    }

    let dup = ingest_notification_with_title(
        storage.conn(),
        &cfg.notifications,
        300,
        "com.google.android.apps.messaging",
        Some("Payme"),
        "Payme: Оплата 85 000 сум, карта *4911, Korzinka",
        1_735_000_150,
    )
    .expect("duplicate check succeeds");
    assert_eq!(dup, IngestOutcome::DuplicateIgnored);
}

#[test]
fn ingest_notification_detects_incoming_bill() {
    let cfg = load_test_configs();
    let storage = open_mem_storage();
    let outcome = ingest_notification_with_title(
        storage.conn(),
        &cfg.notifications,
        300,
        "uz.dida.payme",
        Some("Payme"),
        "Счёт к оплате за интернет Uztelecom 120 000 сум",
        1_735_000_200,
    )
    .expect("bill ingest succeeds");

    match outcome {
        IngestOutcome::DetectedIncomingBill { amount_tiyin, .. } => {
            assert_eq!(amount_tiyin, 12_000_000);
        }
        other => panic!("expected DetectedIncomingBill, got {other:?}"),
    }
}

#[test]
fn ingest_shared_text_records_expense_and_deduplicates() {
    let cfg = load_test_configs();
    let storage = open_mem_storage();
    let first = ingest_shared_text(
        storage.conn(),
        &cfg.notifications,
        300,
        "Oplata: karta *3315, 95 000 UZS, EVOS",
        1_735_000_300,
    )
    .expect("shared expense ingest");
    match first {
        IngestOutcome::RecordedExpense { amount_tiyin, .. } => {
            assert_eq!(amount_tiyin, 9_500_000);
        }
        other => panic!("expected RecordedExpense, got {other:?}"),
    }

    let second = ingest_shared_text(
        storage.conn(),
        &cfg.notifications,
        300,
        "Oplata: karta *3315, 95 000 UZS, EVOS",
        1_735_000_300,
    )
    .expect("shared dup check");
    assert_eq!(second, IngestOutcome::DuplicateIgnored);
}

#[test]
fn ingest_shared_text_returns_unmatched_for_plain_chatter() {
    let cfg = load_test_configs();
    let storage = open_mem_storage();
    let outcome = ingest_shared_text(
        storage.conn(),
        &cfg.notifications,
        300,
        "Привет, как дела? Увидимся вечером",
        1_735_000_400,
    )
    .expect("unmatched share");
    assert_eq!(outcome, IngestOutcome::UnmatchedNotification);
}

#[test]
fn parser_extracts_multiple_amounts_sorted_and_deduped() {
    let amounts = extract_all_uzs_amounts_as_tiyin(
        "Сначала 50 000 сум, потом ещё 50 000 сум, всего 100 000 сум",
    );
    assert_eq!(amounts, vec![5_000_000, 10_000_000]);
}
