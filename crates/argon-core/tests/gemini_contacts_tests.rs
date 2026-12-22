use argon_core::config::AppConfigs;
use argon_core::contacts::{
    add_contact_with_aliases, alias_forms_ru, delete_contact, list_contacts, normalize_ru_alias,
    resolve_recipient_by_alias, resolve_recipient_by_id,
};
use argon_core::error::CoreError;
use argon_core::storage::EncryptedStorage;
use argon_core::types::CardNetwork;

fn load_card_bins() -> argon_core::config::CardBinsConfig {
    let card_bins = include_str!("../../../config/card_bins.json");
    let notif_rules = include_str!("../../../config/notification_rules.json");
    let limits = include_str!("../../../config/engine_limits.json");
    AppConfigs::from_json_strs(card_bins, notif_rules, limits)
        .expect("valid test configs")
        .bins
}

fn open_mem_storage() -> EncryptedStorage {
    let key = argon_core::storage::generate_ephemeral_db_key();
    EncryptedStorage::open(":memory:", &key).expect("open in-memory storage")
}

#[test]
fn normalize_ru_alias_folds_case_yo_and_whitespace() {
    assert_eq!(normalize_ru_alias("  Тётя   Оля "), "тетя оля");
    assert_eq!(normalize_ru_alias("Брат   Рустам"), "брат рустам");
    assert_eq!(normalize_ru_alias("   "), "");
}

#[test]
fn alias_forms_ru_generates_declension_forms() {
    let forms_mama = alias_forms_ru("Мама");
    assert!(forms_mama.contains(&"мама".to_string()));
    assert!(forms_mama.contains(&"маме".to_string()));
    assert!(forms_mama.contains(&"маму".to_string()));

    let forms_papa = alias_forms_ru("Папа");
    assert!(forms_papa.contains(&"папе".to_string()));
    assert!(forms_papa.contains(&"папу".to_string()));
}

#[test]
fn add_contact_with_aliases_and_list_contacts_persist_fields() {
    let bins = load_card_bins();
    let storage = open_mem_storage();
    let rec = add_contact_with_aliases(
        storage.conn(),
        &bins,
        "Мама",
        "9860 3500 0000 0009",
        "tok_mama",
        &["мама".to_string(), "мамочка".to_string()],
        1_735_000_000,
    )
    .expect("add mama");

    assert_eq!(rec.display_name, "Мама");
    assert_eq!(rec.card_token, "tok_mama");
    assert_eq!(rec.network, CardNetwork::Humo);
    assert_eq!(rec.card_pan_masked, "9860 **** **** 0009");

    let list = list_contacts(storage.conn()).expect("list contacts");
    assert_eq!(list.len(), 1);
    assert_eq!(list[0].id, rec.id);
    assert!(list[0].aliases_ru.contains(&"мамочка".to_string()));
}

#[test]
fn resolve_recipient_by_alias_matches_inflected_russian_forms() {
    let bins = load_card_bins();
    let storage = open_mem_storage();
    let mama = add_contact_with_aliases(
        storage.conn(),
        &bins,
        "Мама",
        "9860 3500 0000 0009",
        "tok_mama",
        &["мама".to_string()],
        1_735_000_000,
    )
    .expect("add mama");

    let resolved = resolve_recipient_by_alias(storage.conn(), "Маме").expect("resolve dative");
    assert_eq!(resolved.contact_id, mama.id);
    assert_eq!(resolved.display_name, "Мама");
    assert_eq!(resolved.card_token, "tok_mama");
}

#[test]
fn resolve_recipient_by_alias_returns_disambiguation_on_shared_alias() {
    let bins = load_card_bins();
    let storage = open_mem_storage();
    let a1 = add_contact_with_aliases(
        storage.conn(),
        &bins,
        "Азиз Брат",
        "8600 4900 1234 5674",
        "tok_aziz_1",
        &["азиз".to_string()],
        1_735_000_000,
    )
    .expect("add aziz 1");
    let a2 = add_contact_with_aliases(
        storage.conn(),
        &bins,
        "Азиз Коллега",
        "4187 8000 0000 4911",
        "tok_aziz_2",
        &["азиз".to_string()],
        1_735_000_010,
    )
    .expect("add aziz 2");

    let Err(err) = resolve_recipient_by_alias(storage.conn(), "Азиз") else {
        panic!("ambiguous alias must require disambiguation");
    };
    match err {
        CoreError::DisambiguationRequired { alias, candidates } => {
            assert_eq!(alias, "азиз");
            assert_eq!(candidates.len(), 2);
            let ids: Vec<&str> = candidates.iter().map(|c| c.contact_id.as_str()).collect();
            assert!(ids.contains(&a1.id.as_str()));
            assert!(ids.contains(&a2.id.as_str()));
        }
        other => panic!("expected DisambiguationRequired, got {other:?}"),
    }
}

#[test]
fn resolve_recipient_by_alias_does_not_match_substrings() {
    let bins = load_card_bins();
    let storage = open_mem_storage();
    add_contact_with_aliases(
        storage.conn(),
        &bins,
        "Анна",
        "4187 8000 0000 4911",
        "tok_anna",
        &["анна".to_string()],
        1_735_000_000,
    )
    .expect("add anna");
    add_contact_with_aliases(
        storage.conn(),
        &bins,
        "Мама",
        "9860 3500 0000 0009",
        "tok_mama",
        &["мама".to_string()],
        1_735_000_010,
    )
    .expect("add mama");

    assert!(matches!(
        resolve_recipient_by_alias(storage.conn(), "ан"),
        Err(CoreError::RecipientNotFound { ref query }) if query == "ан"
    ));
    assert!(matches!(
        resolve_recipient_by_alias(storage.conn(), "ма"),
        Err(CoreError::RecipientNotFound { ref query }) if query == "ма"
    ));
}

#[test]
fn resolve_recipient_by_alias_matches_multi_token_display_name() {
    let bins = load_card_bins();
    let storage = open_mem_storage();
    let brother = add_contact_with_aliases(
        storage.conn(),
        &bins,
        "Брат Рустам",
        "8600 4900 1234 5674",
        "tok_rustam",
        &["рустам".to_string()],
        1_735_000_000,
    )
    .expect("add brother");

    let ok = resolve_recipient_by_alias(storage.conn(), "брату Рустаму").expect("token match");
    assert_eq!(ok.contact_id, brother.id);

    assert!(matches!(
        resolve_recipient_by_alias(storage.conn(), "брату Васе"),
        Err(CoreError::RecipientNotFound { ref query }) if query == "брату Васе"
    ));
}

#[test]
fn resolve_recipient_by_id_returns_contact_or_not_found() {
    let bins = load_card_bins();
    let storage = open_mem_storage();
    let c = add_contact_with_aliases(
        storage.conn(),
        &bins,
        "Eva Novak",
        "4242 4242 4242 4242",
        "tok_eva",
        &["ева".to_string()],
        1_735_000_000,
    )
    .expect("add eva");

    let found = resolve_recipient_by_id(storage.conn(), &c.id).expect("resolve by id");
    assert_eq!(found.display_name, "Eva Novak");
    assert_eq!(found.card_token, "tok_eva");

    assert!(matches!(
        resolve_recipient_by_id(storage.conn(), "missing-id"),
        Err(CoreError::RecipientNotFound { ref query }) if query == "missing-id"
    ));
}

#[test]
fn delete_contact_removes_contact_and_aliases() {
    let bins = load_card_bins();
    let storage = open_mem_storage();
    let c = add_contact_with_aliases(
        storage.conn(),
        &bins,
        "Папа",
        "8600 4900 0000 0000",
        "tok_papa",
        &["папа".to_string()],
        1_735_000_000,
    )
    .expect("add papa");

    delete_contact(storage.conn(), &c.id).expect("delete");
    assert!(list_contacts(storage.conn()).expect("list").is_empty());
    assert!(matches!(
        resolve_recipient_by_alias(storage.conn(), "папе"),
        Err(CoreError::RecipientNotFound { ref query }) if query == "папе"
    ));
}

#[test]
fn add_contact_with_empty_name_or_token_returns_config_error() {
    let bins = load_card_bins();
    let storage = open_mem_storage();
    let empty_name = add_contact_with_aliases(
        storage.conn(),
        &bins,
        "   ",
        "8600 4900 0000 0000",
        "tok_1",
        &[],
        1_735_000_000,
    );
    assert!(matches!(empty_name, Err(CoreError::ConfigError { .. })));

    let empty_tok = add_contact_with_aliases(
        storage.conn(),
        &bins,
        "Папа",
        "8600 4900 0000 0000",
        "   ",
        &[],
        1_735_000_000,
    );
    assert!(matches!(empty_tok, Err(CoreError::ConfigError { .. })));
}
