use crate::config::CardBinsConfig;
use crate::error::CoreError;
use crate::types::{Card, CardInspectionResult, CardNetwork};
use regex::Regex;
use rusqlite::{params, Connection, OptionalExtension};
use sha2::{Digest, Sha256};
use std::sync::OnceLock;
use uuid::Uuid;

fn is_mastercard_2_series(digits: &str) -> bool {
    if digits.len() < 4 {
        return false;
    }
    digits[..4]
        .parse::<u32>()
        .map(|n| (2221..=2720).contains(&n))
        .unwrap_or(false)
}

fn is_valid_length_for_network(network: CardNetwork, len: usize) -> bool {
    match network {
        CardNetwork::Visa => matches!(len, 13 | 16 | 19),
        CardNetwork::Mastercard | CardNetwork::Uzcard | CardNetwork::Humo => len == 16,
        CardNetwork::UnionPay => (16..=19).contains(&len),
        CardNetwork::Unknown => (13..=19).contains(&len),
    }
}

fn compute_pan_fingerprint(digits_only: &str) -> String {
    let mut hasher = Sha256::new();
    hasher.update(b"pan_dup_v1:");
    hasher.update(digits_only.as_bytes());
    hex::encode(hasher.finalize())
}

fn validate_expiry_ym(raw: &str) -> Option<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    let digits: String = trimmed.chars().filter(|c| c.is_ascii_digit()).collect();
    if digits.len() != 4 {
        return None;
    }
    let month: u32 = digits[..2].parse().ok()?;
    if !(1..=12).contains(&month) {
        return None;
    }
    Some(format!("{}/{}", &digits[..2], &digits[2..4]))
}

pub fn validate_luhn(digits_only: &str) -> bool {
    if !(13..=19).contains(&digits_only.len()) {
        return false;
    }
    if !digits_only.bytes().all(|b| b.is_ascii_digit()) {
        return false;
    }

    let mut sum = 0u32;
    let mut double_digit = false;

    for b in digits_only.bytes().rev() {
        let mut d = (b - b'0') as u32;
        if double_digit {
            d *= 2;
            if d > 9 {
                d -= 9;
            }
        }
        sum += d;
        double_digit = !double_digit;
    }

    sum.is_multiple_of(10)
}

pub fn inspect_card_input(raw_input: &str, config: &CardBinsConfig) -> CardInspectionResult {
    let digits: String = raw_input.chars().filter(|c| c.is_ascii_digit()).collect();

    let mut detected_network = CardNetwork::Unknown;
    let mut best_prefix_len = 0usize;

    for rule in &config.network_rules {
        for prefix in &rule.prefixes {
            if digits.starts_with(prefix) && prefix.len() > best_prefix_len {
                detected_network = rule.parsed_network();
                best_prefix_len = prefix.len();
            }
        }
    }

    if best_prefix_len < 4 && is_mastercard_2_series(&digits) {
        detected_network = CardNetwork::Mastercard;
    }

    let mut issuer_name = None;
    let mut best_bin_len = 0usize;
    for bin_rule in &config.issuer_bins {
        if digits.starts_with(&bin_rule.bin_prefix) && bin_rule.bin_prefix.len() > best_bin_len {
            issuer_name = Some(bin_rule.issuer_name.clone());
            best_bin_len = bin_rule.bin_prefix.len();
        }
    }

    let is_length_complete = is_valid_length_for_network(detected_network, digits.len());
    let is_luhn_valid = is_length_complete && validate_luhn(&digits);

    let (pan_masked_preview, card_last4) = if digits.len() >= 12 {
        let first4 = &digits[..4];
        let last4 = &digits[digits.len() - 4..];
        (
            format!("{first4} **** **** {last4}"),
            Some(last4.to_string()),
        )
    } else if digits.len() >= 4 {
        let first4 = &digits[..4];
        (format!("{first4} **** **** ****"), None)
    } else {
        ("**** **** **** ****".to_string(), None)
    };

    CardInspectionResult {
        network: detected_network,
        issuer_name,
        is_length_complete,
        is_luhn_valid,
        pan_masked_preview,
        card_last4,
    }
}

pub fn add_user_card(
    conn: &Connection,
    bins_cfg: &CardBinsConfig,
    raw_pan_input: &str,
    initial_balance_tiyin: i64,
    is_default: bool,
    now_ts: i64,
) -> Result<Card, CoreError> {
    if initial_balance_tiyin < 0 {
        return Err(CoreError::InvalidAmount);
    }

    let digits: String = raw_pan_input.chars().filter(|c| c.is_ascii_digit()).collect();
    let inspection = inspect_card_input(&digits, bins_cfg);
    if !inspection.is_luhn_valid {
        return Err(CoreError::InvalidCardNumber);
    }

    let card_last4 = inspection.card_last4.ok_or(CoreError::InvalidCardNumber)?;
    let fp = compute_pan_fingerprint(&digits);
    let card_id = Uuid::new_v4().to_string();

    let tx = conn.unchecked_transaction()?;
    let duplicate_exists: bool = tx.query_row(
        "SELECT EXISTS(SELECT 1 FROM app_meta WHERE key LIKE 'card_fp:%' AND value = ?1)",
        params![fp],
        |r| r.get::<_, i64>(0).map(|v| v != 0),
    )?;
    if duplicate_exists {
        return Err(CoreError::DuplicateCard);
    }

    let effective_default = if is_default {
        tx.execute("UPDATE cards SET is_default = 0", [])?;
        true
    } else {
        let existing_count: i64 =
            tx.query_row("SELECT COUNT(1) FROM cards", [], |r| r.get(0))?;
        existing_count == 0
    };

    tx.execute(
        "INSERT INTO cards (id, pan_masked, card_last4, network, issuer_name, balance_tiyin, is_default, created_at)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)",
        params![
            card_id,
            inspection.pan_masked_preview,
            card_last4,
            inspection.network.as_str(),
            inspection.issuer_name,
            initial_balance_tiyin,
            i32::from(effective_default),
            now_ts
        ],
    )?;
    tx.execute(
        "INSERT OR REPLACE INTO app_meta (key, value) VALUES (?1, ?2)",
        params![format!("card_fp:{card_id}"), fp],
    )?;
    tx.commit()?;

    Ok(Card {
        id: card_id,
        pan_masked: inspection.pan_masked_preview,
        card_last4,
        network: inspection.network,
        issuer_name: inspection.issuer_name,
        balance_tiyin: initial_balance_tiyin,
        is_default: effective_default,
    })
}

pub fn rename_user_card(
    conn: &Connection,
    card_id: &str,
    nickname: &str,
) -> Result<Card, CoreError> {
    let card = conn
        .query_row(
            "SELECT id, pan_masked, card_last4, network, issuer_name, balance_tiyin, is_default
             FROM cards WHERE id = ?1",
            params![card_id],
            |r| {
                Ok(Card {
                    id: r.get(0)?,
                    pan_masked: r.get(1)?,
                    card_last4: r.get(2)?,
                    network: CardNetwork::from_db(&r.get::<_, String>(3)?),
                    issuer_name: r.get(4)?,
                    balance_tiyin: r.get(5)?,
                    is_default: r.get::<_, i32>(6)? != 0,
                })
            },
        )
        .optional()?
        .ok_or_else(|| CoreError::StorageError {
            reason: format!("Карта не найдена: {card_id}"),
        })?;

    let trimmed: String = nickname.trim().chars().take(48).collect();
    let meta_key = format!("card_label:{card_id}");
    if trimmed.is_empty() {
        conn.execute("DELETE FROM app_meta WHERE key = ?1", params![meta_key])?;
    } else {
        conn.execute(
            "INSERT OR REPLACE INTO app_meta (key, value) VALUES (?1, ?2)",
            params![meta_key, trimmed],
        )?;
    }
    Ok(card)
}

pub fn set_card_metadata(
    conn: &Connection,
    card_id: &str,
    custom_label: Option<&str>,
    expiry_ym: Option<&str>,
    balance_source: Option<&str>,
) -> Result<(), CoreError> {
    let exists: i64 = conn.query_row(
        "SELECT COUNT(1) FROM cards WHERE id = ?1",
        params![card_id],
        |r| r.get(0),
    )?;
    if exists == 0 {
        return Err(CoreError::StorageError {
            reason: format!("Карта не найдена: {card_id}"),
        });
    }

    if let Some(label) = custom_label {
        let trimmed: String = label.trim().chars().take(48).collect();
        let key = format!("card_label:{card_id}");
        if trimmed.is_empty() {
            conn.execute("DELETE FROM app_meta WHERE key = ?1", params![key])?;
        } else {
            conn.execute(
                "INSERT OR REPLACE INTO app_meta (key, value) VALUES (?1, ?2)",
                params![key, trimmed],
            )?;
        }
    }

    if let Some(exp) = expiry_ym {
        let key = format!("card_expiry:{card_id}");
        if exp.trim().is_empty() {
            conn.execute("DELETE FROM app_meta WHERE key = ?1", params![key])?;
        } else if let Some(formatted) = validate_expiry_ym(exp) {
            conn.execute(
                "INSERT OR REPLACE INTO app_meta (key, value) VALUES (?1, ?2)",
                params![key, formatted],
            )?;
        } else {
            return Err(CoreError::InvalidCardNumber);
        }
    }

    if let Some(source) = balance_source {
        let normalized = match source.trim().to_ascii_uppercase().as_str() {
            "LOCAL_MANUAL" | "NOTIFICATION_DERIVED" | "QA_SIMULATED" | "UNAVAILABLE" => {
                source.trim().to_ascii_uppercase()
            }
            _ => "UNAVAILABLE".to_string(),
        };
        conn.execute(
            "INSERT OR REPLACE INTO app_meta (key, value) VALUES (?1, ?2)",
            params![format!("card_balance_source:{card_id}"), normalized],
        )?;
    }
    Ok(())
}

pub fn get_card_metadata_json(conn: &Connection, card_id: &str) -> Result<String, CoreError> {
    let get_opt = |prefix: &str| -> Result<Option<String>, CoreError> {
        conn.query_row(
            "SELECT value FROM app_meta WHERE key = ?1",
            params![format!("{prefix}:{card_id}")],
            |r| r.get(0),
        )
        .optional()
        .map_err(Into::into)
    };
    let custom_label = get_opt("card_label")?;
    let expiry_ym = get_opt("card_expiry")?;
    let balance_source = get_opt("card_balance_source")?;
    Ok(serde_json::json!({
        "card_id": card_id,
        "custom_label": custom_label,
        "expiry_ym": expiry_ym,
        "balance_source": balance_source,
    })
    .to_string())
}

pub fn list_user_cards(conn: &Connection) -> Result<Vec<Card>, CoreError> {
    let mut stmt = conn.prepare(
        "SELECT id, pan_masked, card_last4, network, issuer_name, balance_tiyin, is_default
         FROM cards
         ORDER BY created_at ASC, id ASC",
    )?;
    let rows = stmt.query_map([], |r| {
        Ok(Card {
            id: r.get(0)?,
            pan_masked: r.get(1)?,
            card_last4: r.get(2)?,
            network: CardNetwork::from_db(&r.get::<_, String>(3)?),
            issuer_name: r.get(4)?,
            balance_tiyin: r.get(5)?,
            is_default: r.get::<_, i32>(6)? != 0,
        })
    })?;
    rows.collect::<Result<Vec<_>, _>>().map_err(Into::into)
}

pub fn set_default_card(conn: &Connection, card_id: &str) -> Result<Card, CoreError> {
    let tx = conn.unchecked_transaction()?;
    let exists: i64 = tx.query_row(
        "SELECT count(*) FROM cards WHERE id = ?1",
        params![card_id],
        |r| r.get(0),
    )?;
    if exists == 0 {
        return Err(CoreError::StorageError {
            reason: format!("Карта не найдена: {card_id}"),
        });
    }

    tx.execute("UPDATE cards SET is_default = 0", [])?;
    tx.execute(
        "UPDATE cards SET is_default = 1 WHERE id = ?1",
        params![card_id],
    )?;

    let updated = tx.query_row(
        "SELECT id, pan_masked, card_last4, network, issuer_name, balance_tiyin, is_default
         FROM cards WHERE id = ?1",
        params![card_id],
        |r| {
            Ok(Card {
                id: r.get(0)?,
                pan_masked: r.get(1)?,
                card_last4: r.get(2)?,
                network: CardNetwork::from_db(&r.get::<_, String>(3)?),
                issuer_name: r.get(4)?,
                balance_tiyin: r.get(5)?,
                is_default: r.get::<_, i32>(6)? != 0,
            })
        },
    )?;
    tx.commit()?;
    Ok(updated)
}

pub fn get_total_balance_tiyin(conn: &Connection) -> Result<i64, CoreError> {
    let mut stmt = conn.prepare("SELECT balance_tiyin FROM cards")?;
    let mut rows = stmt.query([])?;
    let mut total = 0i64;
    while let Some(row) = rows.next()? {
        let bal: i64 = row.get(0)?;
        total = total.saturating_add(bal);
    }
    Ok(total)
}

pub fn delete_user_card(conn: &Connection, card_id: &str) -> Result<(), CoreError> {
    let tx = conn.unchecked_transaction()?;
    let active_status: Option<String> = tx
        .query_row(
            "SELECT status FROM pending_transactions
             WHERE source_card_id = ?1 AND status IN ('IN_FLIGHT', 'PENDING_HANDOFF')
             LIMIT 1",
            params![card_id],
            |r| r.get(0),
        )
        .ok();
    if let Some(current_status) = active_status {
        return Err(CoreError::PendingTxInvalidStatus { current_status });
    }
    tx.execute(
        "UPDATE chat_items
         SET pending_tx_id = NULL
         WHERE pending_tx_id IN (
             SELECT id FROM pending_transactions WHERE source_card_id = ?1
         )",
        params![card_id],
    )?;
    #[cfg(feature = "experimental")]
    tx.execute(
        "UPDATE scanned_bills
         SET pending_tx_id = NULL
         WHERE pending_tx_id IN (
             SELECT id FROM pending_transactions WHERE source_card_id = ?1
         )",
        params![card_id],
    )?;
    tx.execute(
        "UPDATE transactions SET card_id = NULL WHERE card_id = ?1",
        params![card_id],
    )?;
    tx.execute(
        "DELETE FROM pending_transactions WHERE source_card_id = ?1",
        params![card_id],
    )?;
    tx.execute("DELETE FROM cards WHERE id = ?1", params![card_id])?;
    tx.execute(
        "DELETE FROM app_meta WHERE key IN (?1, ?2, ?3, ?4)",
        params![
            format!("card_fp:{card_id}"),
            format!("card_label:{card_id}"),
            format!("card_expiry:{card_id}"),
            format!("card_balance_source:{card_id}")
        ],
    )?;

    let remaining: i64 = tx.query_row("SELECT COUNT(1) FROM cards", [], |r| r.get(0))?;
    if remaining > 0 {
        let default_count: i64 = tx.query_row(
            "SELECT COUNT(1) FROM cards WHERE is_default = 1",
            [],
            |r| r.get(0),
        )?;
        if default_count == 0 {
            tx.execute(
                "UPDATE cards SET is_default = 1 WHERE id = (SELECT id FROM cards ORDER BY created_at ASC, id ASC LIMIT 1)",
                [],
            )?;
        }
    }
    tx.commit()?;
    Ok(())
}

pub fn mask_pan_in_text(raw: &str) -> String {
    static PAN_RE: OnceLock<Regex> = OnceLock::new();
    let re = PAN_RE.get_or_init(|| {
        Regex::new(r"\d(?:[\s\-_]*\d){12,}").expect("Valid static PAN regex")
    });

    re.replace_all(raw, |caps: &regex::Captures| {
        let matched = &caps[0];
        let digits: String = matched.chars().filter(|c| c.is_ascii_digit()).collect();
        if (13..=19).contains(&digits.len()) {
            let first4 = &digits[..4];
            let last4 = &digits[digits.len() - 4..];
            format!("{first4} **** **** {last4}")
        } else {
            matched.to_string()
        }
    })
    .into_owned()
}

pub fn mask_balance_in_text(raw: &str) -> String {
    static BAL_RE: OnceLock<Regex> = OnceLock::new();
    let re = BAL_RE.get_or_init(|| {
        Regex::new(
            r"(?i)((?:баланс|остаток(?:\s+на\s+сч[её]те|\s+на\s+карте)?|доступно|balans|ostatok|dostupno|qoldiq|balance|available)\s*[:=-]?\s*)[0-9][0-9\s.,]*(?:\s*(?:сум|sum|uzs|so['‘’`]?m|som|тийин|tiyin))?",
        )
        .expect("Valid static balance regex")
    });

    re.replace_all(raw, "${1}[БАЛАНС СКРЫТ]").into_owned()
}
