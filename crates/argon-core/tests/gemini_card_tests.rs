use argon_core::card::{
    add_user_card, delete_user_card, get_card_metadata_json, get_total_balance_tiyin,
    inspect_card_input, list_user_cards, mask_balance_in_text, mask_pan_in_text,
    rename_user_card, set_card_metadata, set_default_card, validate_luhn,
};
use argon_core::config::AppConfigs;
use argon_core::error::CoreError;
use argon_core::storage::EncryptedStorage;
use argon_core::types::CardNetwork;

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
fn validate_luhn_checks_valid_and_invalid_pans() {
    assert!(validate_luhn("4187800000004911"));
    assert!(validate_luhn("8600490012345674"));
    assert!(validate_luhn("9860350000000009"));
    assert!(!validate_luhn("4187800000004912"));
    assert!(!validate_luhn("418780000000491a"));
    assert!(!validate_luhn("12345"));
    assert!(!validate_luhn(""));
}

#[test]
fn inspect_card_input_detects_all_uzbek_and_global_networks() {
    let cfg = load_test_configs();

    let uzcard = inspect_card_input("8600 4900 1234 5674", &cfg.bins);
    assert_eq!(uzcard.network, CardNetwork::Uzcard);
    assert_eq!(uzcard.card_last4.as_deref(), Some("5674"));
    assert!(uzcard.is_luhn_valid);

    let uzcard_5614 = inspect_card_input("5614 0000 0000 0000", &cfg.bins);
    assert_eq!(uzcard_5614.network, CardNetwork::Uzcard);

    let uzcard_6262 = inspect_card_input("6262 0000 0000 0000", &cfg.bins);
    assert_eq!(uzcard_6262.network, CardNetwork::Uzcard);

    let humo = inspect_card_input("9860 3500 0000 0009", &cfg.bins);
    assert_eq!(humo.network, CardNetwork::Humo);
    assert!(humo.is_luhn_valid);

    let visa = inspect_card_input("4187 8000 0000 4911", &cfg.bins);
    assert_eq!(visa.network, CardNetwork::Visa);
    assert!(visa.is_luhn_valid);

    let mc = inspect_card_input("5440 8163 0948 2714", &cfg.bins);
    assert_eq!(mc.network, CardNetwork::Mastercard);
    assert_eq!(mc.issuer_name.as_deref(), Some("Asakabank"));

    let mc_2_series = inspect_card_input("2221 0000 0000 0009", &cfg.bins);
    assert_eq!(mc_2_series.network, CardNetwork::Mastercard);
    assert_eq!(mc_2_series.issuer_name, None);

    let unionpay = inspect_card_input("6221 2600 0000 0000", &cfg.bins);
    assert_eq!(unionpay.network, CardNetwork::UnionPay);

    let unionpay_overlap = inspect_card_input("6262 0000 0000 0000", &cfg.bins);
    assert_eq!(unionpay_overlap.network, CardNetwork::Uzcard);
}

#[test]
fn inspect_card_input_maps_all_bins_from_card_bins_json() {
    let cfg = load_test_configs();
    let cases = [
        ("8600490000000001", "Kapitalbank"),
        ("5614682200000001", "Kapitalbank"),
        ("9860100000000001", "Kapitalbank"),
        ("8600120000000001", "Hamkorbank"),
        ("5614681800000001", "Hamkorbank"),
        ("9860160000000001", "Hamkorbank"),
        ("8600020000000001", "NBU"),
        ("5614681400000001", "NBU"),
        ("9860120000000001", "NBU"),
        ("8600140000000001", "Ipak Yo'li Banki"),
        ("5614682100000001", "Ipak Yo'li Banki"),
        ("9860170000000001", "Ipak Yo'li Banki"),
        ("8600040000000001", "Agrobank"),
        ("5614680100000001", "Agrobank"),
        ("9860030000000001", "Agrobank"),
        ("8600130000000001", "Asakabank"),
        ("5614683000000001", "Asakabank"),
        ("9860040000000001", "Asakabank"),
        ("5440810000000001", "Asakabank"),
        ("8600310000000001", "Aloqabank"),
        ("5614688700000001", "Aloqabank"),
        ("9860190000000001", "Aloqabank"),
        ("8600330000000001", "Ipoteka-bank"),
        ("5614681200000001", "Ipoteka-bank"),
        ("9860010000000001", "Ipoteka-bank"),
        ("8600530000000001", "InfinBANK"),
        ("5614683100000001", "InfinBANK"),
        ("9860260000000001", "InfinBANK"),
        ("8600570000000001", "Orient Finans Bank"),
        ("5614682900000001", "Orient Finans Bank"),
        ("9860270000000001", "Orient Finans Bank"),
        ("9860350000000001", "TBC Bank Uzbekistan"),
        ("8600620000000001", "TBC Bank Uzbekistan"),
        ("5614683400000001", "TBC Bank Uzbekistan"),
        ("9860600000000001", "ANORBANK"),
        ("8600630000000001", "ANORBANK"),
        ("5614683500000001", "ANORBANK"),
        ("9860360000000001", "Uzum Bank"),
        ("5614683600000001", "Uzum Bank"),
        ("5262090000000001", "AVO Bank"),
    ];
    for (pan, expected_issuer) in cases {
        let res = inspect_card_input(pan, &cfg.bins);
        assert_eq!(res.issuer_name.as_deref(), Some(expected_issuer), "pan={pan}");
        assert_eq!(res.pan_masked_preview.len(), 19, "pan={pan}");
    }
}

#[test]
fn inspect_card_input_returns_none_issuer_for_unknown_bin() {
    let cfg = load_test_configs();
    let res = inspect_card_input("4999 9900 0000 0000", &cfg.bins);
    assert_eq!(res.network, CardNetwork::Visa);
    assert_eq!(res.issuer_name, None);
    assert_eq!(res.pan_masked_preview, "4999 **** **** 0000");
}

#[test]
fn mask_pan_in_text_masks_16_digit_pans_with_spaces_or_dashes() {
    let masked = mask_pan_in_text("Карта 8600 4900 1234 5674 списано 50 000 сум");
    assert_eq!(masked, "Карта 8600 **** **** 5674 списано 50 000 сум");

    let dashed = mask_pan_in_text("PAN 4187-8000-0000-4911 ok");
    assert_eq!(dashed, "PAN 4187 **** **** 4911 ok");
}

#[test]
fn mask_pan_in_text_leaves_short_numbers_untouched() {
    let msg = "Код подтверждения 123456, сумма 100 000 сум";
    assert_eq!(mask_pan_in_text(msg), msg);
}

#[test]
fn mask_balance_in_text_hides_russian_and_uzbek_balances() {
    assert_eq!(
        mask_balance_in_text("Покупка 50 000 сум, остаток 1 200 000.00 UZS"),
        "Покупка 50 000 сум, остаток [БАЛАНС СКРЫТ]"
    );
    assert_eq!(
        mask_balance_in_text("O'tkazma: 250 000 UZS, qoldiq: 1 000 000 so'm"),
        "O'tkazma: 250 000 UZS, qoldiq: [БАЛАНС СКРЫТ]"
    );
    assert_eq!(
        mask_balance_in_text("Баланс: 8 450 000 сум"),
        "Баланс: [БАЛАНС СКРЫТ]"
    );
}

#[test]
fn add_user_card_stores_masked_pan_and_sets_first_card_default() {
    let cfg = load_test_configs();
    let storage = open_mem_storage();
    let card = add_user_card(
        storage.conn(),
        &cfg.bins,
        "4187 8000 0000 4911",
        50_000_000,
        false,
        1_735_000_000,
    )
    .expect("add card");

    assert_eq!(card.card_last4, "4911");
    assert_eq!(card.pan_masked, "4187 **** **** 4911");
    assert_eq!(card.network, CardNetwork::Visa);
    assert_eq!(card.issuer_name, None);
    assert_eq!(card.balance_tiyin, 50_000_000);
    assert!(card.is_default);

    let dup = add_user_card(
        storage.conn(),
        &cfg.bins,
        "4187-8000-0000-4911",
        10_000_000,
        false,
        1_735_000_001,
    );
    assert!(matches!(dup, Err(CoreError::DuplicateCard)));

    rename_user_card(storage.conn(), &card.id, "Основная Visa").expect("rename");
    set_card_metadata(
        storage.conn(),
        &card.id,
        None,
        Some("12/28"),
        Some("LOCAL_MANUAL"),
    )
    .expect("meta");
    let meta: serde_json::Value =
        serde_json::from_str(&get_card_metadata_json(storage.conn(), &card.id).expect("get meta"))
            .expect("json");
    assert_eq!(meta["custom_label"], "Основная Visa");
    assert_eq!(meta["expiry_ym"], "12/28");
    assert_eq!(meta["balance_source"], "LOCAL_MANUAL");
}

#[test]
fn add_user_card_rejects_negative_balance_and_invalid_luhn() {
    let cfg = load_test_configs();
    let storage = open_mem_storage();

    let neg = add_user_card(
        storage.conn(),
        &cfg.bins,
        "4187 8000 0000 4911",
        -1,
        true,
        1_735_000_000,
    );
    assert!(matches!(neg, Err(CoreError::InvalidAmount)));

    let bad_luhn = add_user_card(
        storage.conn(),
        &cfg.bins,
        "4187 8000 0000 4912",
        10_000,
        true,
        1_735_000_000,
    );
    assert!(matches!(bad_luhn, Err(CoreError::InvalidCardNumber)));
}

#[test]
fn list_cards_set_default_and_total_balance_work_accurately() {
    let cfg = load_test_configs();
    let storage = open_mem_storage();
    let c1 = add_user_card(
        storage.conn(),
        &cfg.bins,
        "4187 8000 0000 4911",
        30_000_000,
        true,
        1_735_000_000,
    )
    .expect("c1");
    let c2 = add_user_card(
        storage.conn(),
        &cfg.bins,
        "4242 4242 4242 4242",
        70_000_000,
        false,
        1_735_000_010,
    )
    .expect("c2");

    assert_eq!(get_total_balance_tiyin(storage.conn()).expect("total"), 100_000_000);

    let updated = set_default_card(storage.conn(), &c2.id).expect("set default");
    assert!(updated.is_default);
    assert_eq!(updated.id, c2.id);

    let cards = list_user_cards(storage.conn()).expect("list");
    assert_eq!(cards.len(), 2);
    assert_eq!(cards[0].id, c1.id);
    assert!(!cards[0].is_default);
    assert_eq!(cards[1].id, c2.id);
    assert!(cards[1].is_default);
}

#[test]
fn delete_user_card_promotes_remaining_card_to_default() {
    let cfg = load_test_configs();
    let storage = open_mem_storage();
    let c1 = add_user_card(
        storage.conn(),
        &cfg.bins,
        "4187 8000 0000 4911",
        10_000_000,
        true,
        1_735_000_000,
    )
    .expect("c1");
    let c2 = add_user_card(
        storage.conn(),
        &cfg.bins,
        "4242 4242 4242 4242",
        20_000_000,
        false,
        1_735_000_010,
    )
    .expect("c2");

    delete_user_card(storage.conn(), &c1.id).expect("delete c1");
    let cards = list_user_cards(storage.conn()).expect("list");
    assert_eq!(cards.len(), 1);
    assert_eq!(cards[0].id, c2.id);
    assert!(cards[0].is_default);
    assert_eq!(get_total_balance_tiyin(storage.conn()).expect("total"), 20_000_000);
}
