use argon_core::card::add_user_card;
use argon_core::chat_engine::{
    add_recurring_bill, add_recurring_bill_with_display, category_name_ru, compute_next_due_at,
    delete_recurring_bill, evaluate_deterministic_triggers, get_active_chat_feed,
    handle_chat_card_action, list_recurring_bills, reactivate_unexecuted_chat_items,
};
use argon_core::config::AppConfigs;
use argon_core::error::CoreError;
use argon_core::storage::EncryptedStorage;
use argon_core::types::{ChatActionOutcome, ChatCardAction};
use chrono::{TimeZone, Utc};

fn load_test_configs() -> AppConfigs {
    let card_bins = include_str!("../../../config/test_card_bins.json");
    let notif_rules = include_str!("../../../config/test_notification_rules.json");
    let limits = include_str!("../../../config/test_engine_limits.json");
    AppConfigs::from_json_strs(card_bins, notif_rules, limits).expect("valid test configs")
}

fn open_mem_storage() -> EncryptedStorage {
    let key = [0x55u8; 32];
    EncryptedStorage::open(":memory:", &key).expect("open in-memory storage")
}

#[test]
fn compute_next_due_at_handles_same_month_next_month_and_february_clamp() {
    let tz = 18_000; // UTC+5 Tashkent
    let jan_10 = Utc.with_ymd_and_hms(2025, 1, 10, 10, 0, 0).unwrap().timestamp();
    let due_15 = compute_next_due_at(15, jan_10, tz).expect("jan 15");
    assert_eq!(
        due_15,
        Utc.with_ymd_and_hms(2025, 1, 15, 7, 0, 0).unwrap().timestamp()
    );

    let jan_20 = Utc.with_ymd_and_hms(2025, 1, 20, 10, 0, 0).unwrap().timestamp();
    let due_15_next = compute_next_due_at(15, jan_20, tz).expect("feb 15");
    assert_eq!(
        due_15_next,
        Utc.with_ymd_and_hms(2025, 2, 15, 7, 0, 0).unwrap().timestamp()
    );

    let feb_01 = Utc.with_ymd_and_hms(2025, 2, 1, 10, 0, 0).unwrap().timestamp();
    let due_31_feb = compute_next_due_at(31, feb_01, tz).expect("feb 28 clamp");
    assert_eq!(
        due_31_feb,
        Utc.with_ymd_and_hms(2025, 2, 28, 7, 0, 0).unwrap().timestamp()
    );
}

#[test]
fn compute_next_due_at_rejects_invalid_day_of_month() {
    assert!(matches!(
        compute_next_due_at(0, 1_735_000_000, 18_000),
        Err(CoreError::ConfigError { .. })
    ));
    assert!(matches!(
        compute_next_due_at(32, 1_735_000_000, 18_000),
        Err(CoreError::ConfigError { .. })
    ));
}

#[test]
fn category_name_ru_maps_known_codes_and_fallback() {
    assert_eq!(category_name_ru("GROCERIES"), "Продукты и супермаркеты");
    assert_eq!(category_name_ru("UTILITIES"), "Коммунальные услуги (ЖКУ)");
    assert_eq!(category_name_ru("TAXI"), "Такси");
    assert_eq!(category_name_ru("UNKNOWN_CAT"), "Другое");
}

#[test]
fn recurring_bill_crud_persists_and_deletes_cleanly() {
    let storage = open_mem_storage();
    let bill = add_recurring_bill(
        storage.conn(),
        "Uztelecom",
        "UTILITIES",
        "tok_uztelecom",
        12_000_000,
        15,
        1_735_100_000,
    )
    .expect("add bill");
    assert_eq!(bill.title, "Uztelecom");
    assert_eq!(bill.recipient_display, "Uztelecom");
    assert_eq!(bill.expected_amount_tiyin, 12_000_000);

    let bill2 = add_recurring_bill_with_display(
        storage.conn(),
        "Аренда",
        "HOUSING",
        "Хозяин квартиры",
        "tok_landlord",
        300_000_000,
        1,
        1_735_200_000,
    )
    .expect("add bill with display");
    assert_eq!(bill2.recipient_display, "Хозяин квартиры");

    let list = list_recurring_bills(storage.conn()).expect("list");
    assert_eq!(list.len(), 2);
    assert_eq!(list[0].id, bill.id);
    assert_eq!(list[1].id, bill2.id);

    delete_recurring_bill(storage.conn(), &bill.id).expect("delete");
    let after = list_recurring_bills(storage.conn()).expect("list after");
    assert_eq!(after.len(), 1);
    assert_eq!(after[0].id, bill2.id);
}

#[test]
fn recurring_bill_rejects_non_positive_amount() {
    let storage = open_mem_storage();
    assert!(matches!(
        add_recurring_bill(
            storage.conn(),
            "Test",
            "UTILITIES",
            "tok",
            0,
            10,
            1_735_000_000
        ),
        Err(CoreError::InvalidAmount)
    ));
}

#[test]
fn evaluate_deterministic_triggers_emits_bill_due_soon_card_without_duplicates() {
    let cfg = load_test_configs();
    let storage = open_mem_storage();
    let now_ts = 1_735_000_000;
    let due_in_two_days = now_ts + 2 * 86_400;

    let bill = add_recurring_bill(
        storage.conn(),
        "Интернет Uztelecom",
        "UTILITIES",
        "tok_uztelecom",
        15_000_000,
        10,
        due_in_two_days,
    )
    .expect("add bill");

    let created = evaluate_deterministic_triggers(storage.conn(), &cfg.limits, "", now_ts)
        .expect("evaluate triggers");
    assert_eq!(created.len(), 1);
    assert_eq!(created[0].trigger_kind.as_deref(), Some("BILL_DUE_SOON"));
    assert_eq!(created[0].trigger_ref_id.as_deref(), Some(bill.id.as_str()));
    assert_eq!(created[0].status, "ACTIVE");

    // Second evaluation at same timestamp must not emit duplicate card
    let second = evaluate_deterministic_triggers(storage.conn(), &cfg.limits, "", now_ts + 60)
        .expect("second evaluate");
    assert!(second.is_empty());

    let feed = get_active_chat_feed(storage.conn(), now_ts + 60).expect("feed");
    assert_eq!(feed.len(), 1);
    assert_eq!(feed[0].id, created[0].id);
}

#[test]
fn handle_chat_card_action_snooze_hides_and_reappears_after_delay() {
    let cfg = load_test_configs();
    let storage = open_mem_storage();
    let now_ts = 1_735_000_000;

    add_recurring_bill(
        storage.conn(),
        "Свет",
        "UTILITIES",
        "tok_svet",
        9_000_000,
        5,
        now_ts + 86_400,
    )
    .expect("add bill");

    let items = evaluate_deterministic_triggers(storage.conn(), &cfg.limits, "", now_ts)
        .expect("trigger");
    let item_id = items[0].id.clone();

    let outcome = handle_chat_card_action(
        storage.conn(),
        &cfg.limits,
        "",
        &item_id,
        ChatCardAction::RemindLater,
        now_ts,
    )
    .expect("snooze");
    assert!(matches!(outcome, ChatActionOutcome::Snoozed { .. }));

    let hidden = get_active_chat_feed(storage.conn(), now_ts + 60).expect("hidden");
    assert!(hidden.is_empty());

    let visible = get_active_chat_feed(
        storage.conn(),
        now_ts + cfg.limits.default_snooze_secs + 1,
    )
    .expect("visible");
    assert_eq!(visible.len(), 1);
    assert_eq!(visible[0].id, item_id);
}

#[test]
fn handle_chat_card_action_suppress_removes_from_active_feed() {
    let cfg = load_test_configs();
    let storage = open_mem_storage();
    let now_ts = 1_735_000_000;

    let bill = add_recurring_bill(
        storage.conn(),
        "Газ",
        "UTILITIES",
        "tok_gaz",
        6_000_000,
        5,
        now_ts + 86_400,
    )
    .expect("add bill");

    let items = evaluate_deterministic_triggers(storage.conn(), &cfg.limits, "", now_ts)
        .expect("trigger");
    let outcome = handle_chat_card_action(
        storage.conn(),
        &cfg.limits,
        "",
        &items[0].id,
        ChatCardAction::SuppressSimilar,
        now_ts,
    )
    .expect("suppress");
    assert_eq!(
        outcome,
        ChatActionOutcome::Suppressed {
            trigger_kind: "BILL_DUE_SOON".to_string(),
            trigger_scope: bill.id,
        }
    );
    assert!(get_active_chat_feed(storage.conn(), now_ts + 10)
        .expect("feed")
        .is_empty());
}

#[test]
fn handle_chat_card_action_pay_now_creates_pending_transaction() {
    let cfg = load_test_configs();
    let storage = open_mem_storage();
    let now_ts = 1_735_000_000;

    let card = add_user_card(
        storage.conn(),
        &cfg.bins,
        "4187 8000 0000 4911",
        50_000_000,
        true,
        now_ts,
    )
    .expect("card");
    add_recurring_bill(
        storage.conn(),
        "Вода",
        "UTILITIES",
        "tok_voda",
        8_000_000,
        5,
        now_ts + 86_400,
    )
    .expect("bill");

    let items = evaluate_deterministic_triggers(storage.conn(), &cfg.limits, &card.id, now_ts)
        .expect("trigger");
    let outcome = handle_chat_card_action(
        storage.conn(),
        &cfg.limits,
        &card.id,
        &items[0].id,
        ChatCardAction::PayNow,
        now_ts,
    )
    .expect("pay now");

    match outcome {
        ChatActionOutcome::PaymentReady { pending_tx } => {
            assert_eq!(pending_tx.amount_tiyin, 8_000_000);
            assert_eq!(pending_tx.source_card_id, card.id);
            assert_eq!(pending_tx.recipient_token, "tok_voda");
            assert!(pending_tx.requires_biometric);
        }
        other => panic!("expected PaymentReady, got {other:?}"),
    }
}

#[test]
fn reactivate_unexecuted_chat_items_restores_expired_pay_now_card() {
    let cfg = load_test_configs();
    let storage = open_mem_storage();
    let now_ts = 1_735_000_000;

    let card = add_user_card(
        storage.conn(),
        &cfg.bins,
        "4187 8000 0000 4911",
        50_000_000,
        true,
        now_ts,
    )
    .expect("card");
    add_recurring_bill(
        storage.conn(),
        "Вода",
        "UTILITIES",
        "tok_voda",
        8_000_000,
        5,
        now_ts + 86_400,
    )
    .expect("bill");

    let items = evaluate_deterministic_triggers(storage.conn(), &cfg.limits, &card.id, now_ts)
        .expect("trigger");
    let item_id = items[0].id.clone();

    let outcome = handle_chat_card_action(
        storage.conn(),
        &cfg.limits,
        &card.id,
        &item_id,
        ChatCardAction::PayNow,
        now_ts,
    )
    .expect("pay now");
    let ChatActionOutcome::PaymentReady { pending_tx } = outcome else {
        panic!("expected PaymentReady");
    };

    let reactivated = reactivate_unexecuted_chat_items(
        storage.conn(),
        pending_tx.expires_at + 10,
    )
    .expect("reactivate");
    assert_eq!(reactivated, 1);

    let feed = get_active_chat_feed(storage.conn(), pending_tx.expires_at + 10).expect("feed");
    assert_eq!(feed.len(), 1);
    assert_eq!(feed[0].id, item_id);
    assert_eq!(feed[0].status, "ACTIVE");
    assert_eq!(feed[0].pending_tx_id, None);
}
