use crate::error::CoreError;
use crate::llm::{has_prompt_injection_ru, system_prompt_qwen3_ru};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::path::Path;
use std::time::{Duration, Instant};

pub const DEFAULT_COARENA_BASE_URL: &str = "https://coarena.ai/api/v1";
pub const DEFAULT_COARENA_ANTHROPIC_URL: &str = "https://coarena.ai/api";
pub const DEFAULT_COARENA_API_KEY: &str = "";
pub const DEFAULT_COARENA_MODEL: &str = "gemini-3-8-flash";
pub const COARENA_SHARE_WALLET_CONTEXT_ENV: &str = "COARENA_SHARE_WALLET_CONTEXT";
pub const PRIVACY_HIDDEN_WALLET_CONTEXT_RU: &str =
    "Сводка балансов скрыта настройкой приватности";

pub fn share_wallet_context_enabled() -> bool {
    parse_share_wallet_context_flag(
        std::env::var(COARENA_SHARE_WALLET_CONTEXT_ENV)
            .ok()
            .as_deref(),
    )
}

pub fn parse_share_wallet_context_flag(raw: Option<&str>) -> bool {
    matches!(raw.map(str::trim), Some("1"))
}

pub fn resolve_wallet_context_ru(wallet_context_ru: &str, share_enabled: bool) -> &str {
    if share_enabled {
        wallet_context_ru
    } else {
        PRIVACY_HIDDEN_WALLET_CONTEXT_RU
    }
}

pub fn validate_cloud_base_url(raw: &str) -> Result<String, CoreError> {
    let trimmed = raw.trim().trim_end_matches('/');
    if trimmed.is_empty() {
        return Ok(DEFAULT_COARENA_BASE_URL.to_string());
    }
    let Some(rest) = trimmed.strip_prefix("https://") else {
        return Err(CoreError::ConfigError {
            reason: "Cloud Base URL должен начинаться с https://".to_string(),
        });
    };
    if rest.contains('?') || rest.contains('#') || rest.contains('@') {
        return Err(CoreError::ConfigError {
            reason: "Cloud Base URL не должен содержать userinfo, query или fragment".to_string(),
        });
    }
    let authority = rest.split('/').next().unwrap_or("");
    if authority.is_empty() {
        return Err(CoreError::ConfigError {
            reason: "Cloud Base URL должен содержать корректный хост".to_string(),
        });
    }
    let host = if authority.starts_with('[') {
        let Some(end) = authority.find(']') else {
            return Err(CoreError::ConfigError {
                reason: "Некорректный IPv6-адрес в Cloud Base URL".to_string(),
            });
        };
        &authority[1..end]
    } else {
        authority.split(':').next().unwrap_or("")
    };
    let host_lower = host.trim().to_ascii_lowercase();
    if host_lower.is_empty()
        || host_lower == "localhost"
        || host_lower.ends_with(".localhost")
        || host_lower.ends_with(".local")
    {
        return Err(CoreError::ConfigError {
            reason: "Локальные и внутренние хосты запрещены для Cloud Base URL".to_string(),
        });
    }
    if let Ok(ip) = host_lower.parse::<std::net::IpAddr>() {
        let forbidden = match ip {
            std::net::IpAddr::V4(v4) => {
                v4.is_loopback()
                    || v4.is_private()
                    || v4.is_link_local()
                    || v4.is_unspecified()
                    || v4.is_multicast()
                    || v4.is_broadcast()
            }
            std::net::IpAddr::V6(v6) => {
                v6.is_loopback()
                    || v6.is_unspecified()
                    || v6.is_multicast()
                    || ((v6.segments()[0] & 0xfe00) == 0xfc00)
                    || ((v6.segments()[0] & 0xffc0) == 0xfe80)
            }
        };
        if forbidden {
            return Err(CoreError::ConfigError {
                reason: "Частные и loopback IP-адреса запрещены для Cloud Base URL".to_string(),
            });
        }
    }
    Ok(trimmed.to_string())
}

#[derive(Clone, Serialize, Deserialize)]
pub struct CoarenaConfig {
    pub base_url: String,
    #[serde(skip_serializing)]
    pub api_key: String,
    pub model: String,
}

impl std::fmt::Debug for CoarenaConfig {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("CoarenaConfig")
            .field("base_url", &self.base_url)
            .field("api_key", &if self.api_key.is_empty() { "" } else { "[REDACTED]" })
            .field("model", &self.model)
            .finish()
    }
}

#[derive(Debug, Deserialize)]
struct CoarenaJsonFile {
    openai_base_url: Option<String>,
    api_key: Option<String>,
    model: Option<String>,
}

impl Default for CoarenaConfig {
    fn default() -> Self {
        Self {
            base_url: DEFAULT_COARENA_BASE_URL.to_string(),
            api_key: DEFAULT_COARENA_API_KEY.to_string(),
            model: DEFAULT_COARENA_MODEL.to_string(),
        }
    }
}

impl CoarenaConfig {
    pub fn load() -> Self {
        let mut cfg = Self::default();

        if let Some(file_cfg) = Self::read_config_file(Path::new("config/coarena.json")) {
            if let Some(url) = file_cfg.openai_base_url.filter(|s| !s.trim().is_empty()) {
                cfg.base_url = url.trim_end_matches('/').to_string();
            }
            if let Some(key) = file_cfg.api_key.filter(|s| !s.trim().is_empty()) {
                cfg.api_key = key;
            }
            if let Some(model) = file_cfg.model.filter(|s| !s.trim().is_empty()) {
                cfg.model = model;
            }
        }

        if let Ok(url) = std::env::var("COARENA_BASE_URL") {
            let trimmed = url.trim().trim_end_matches('/');
            if !trimmed.is_empty() {
                cfg.base_url = trimmed.to_string();
            }
        }
        if let Ok(key) = std::env::var("COARENA_API_KEY") {
            if !key.trim().is_empty() {
                cfg.api_key = key.trim().to_string();
            }
        }
        if let Ok(model) = std::env::var("COARENA_MODEL") {
            if !model.trim().is_empty() {
                cfg.model = model.trim().to_string();
            }
        }

        cfg
    }

    fn read_config_file(path: &Path) -> Option<CoarenaJsonFile> {
        let raw = std::fs::read_to_string(path).ok()?;
        serde_json::from_str(&raw).ok()
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ChatMessage {
    pub role: String,
    pub content: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CoarenaCompletion {
    pub request_id: String,
    pub model: String,
    pub content: String,
    pub latency_ms: u32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CoarenaIntentResult {
    pub request_id: String,
    pub model: String,
    pub raw_json: String,
    pub latency_ms: u32,
}

pub struct CoarenaClient {
    config: CoarenaConfig,
    agent: ureq::Agent,
}

impl CoarenaClient {
    pub fn new(config: CoarenaConfig) -> Self {
        #[allow(deprecated)]
        let crypto = std::sync::Arc::new(rustls::crypto::ring::default_provider());
        let tls_config = ureq::tls::TlsConfig::builder()
            .provider(ureq::tls::TlsProvider::Rustls)
            .unversioned_rustls_crypto_provider(crypto)
            .build();
        let agent_config = ureq::Agent::config_builder()
            .tls_config(tls_config)
            .max_redirects(0)
            .timeout_connect(Some(Duration::from_secs(10)))
            .timeout_per_read(Some(Duration::from_secs(45)))
            .timeout_per_write(Some(Duration::from_secs(15)))
            .build();
        let agent = ureq::Agent::new_with_config(agent_config);
        Self { config, agent }
    }

    pub fn from_env() -> Self {
        Self::new(CoarenaConfig::load())
    }

    pub fn config(&self) -> &CoarenaConfig {
        &self.config
    }

    pub fn has_api_key(&self) -> bool {
        !self.config.api_key.trim().is_empty()
    }

    pub fn chat_completion(
        &self,
        messages: &[ChatMessage],
        max_tokens: u32,
        temperature: f32,
        json_mode: bool,
    ) -> Result<CoarenaCompletion, CoreError> {
        if self.config.api_key.trim().is_empty() {
            return Err(CoreError::ConfigError {
                reason: "COARENA_API_KEY is not configured".to_string(),
            });
        }
        let url = format!("{}/chat/completions", self.config.base_url);
        let mut payload = json!({
            "model": self.config.model,
            "messages": messages,
            "max_tokens": max_tokens,
            "temperature": temperature,
            "reasoning_effort": "low"
        });
        if json_mode {
            payload["response_format"] = json!({ "type": "json_object" });
        }

        let started = Instant::now();
        let mut resp = self
            .agent
            .post(&url)
            .header("Authorization", &format!("Bearer {}", self.config.api_key))
            .header("Content-Type", "application/json")
            .send_json(&payload)
            .map_err(|e| CoreError::ConfigError {
                reason: format!("Coarena API request failed: {e}"),
            })?;

        let header_req_id = resp
            .headers()
            .get("x-coarena-request-id")
            .or_else(|| resp.headers().get("x-request-id"))
            .and_then(|v| v.to_str().ok())
            .map(|s| s.to_string());

        let body: Value = resp.body_mut().read_json().map_err(|e| CoreError::ConfigError {
            reason: format!("Coarena API invalid JSON response: {e}"),
        })?;
        let latency_ms = started.elapsed().as_millis().min(u32::MAX as u128) as u32;

        let request_id = body
            .get("id")
            .and_then(|v| v.as_str())
            .filter(|s| !s.is_empty())
            .map(|s| s.to_string())
            .or(header_req_id)
            .unwrap_or_default();

        let model = body
            .get("model")
            .and_then(|v| v.as_str())
            .unwrap_or(&self.config.model)
            .to_string();

        let content = body
            .get("choices")
            .and_then(|c| c.get(0))
            .and_then(|c| c.get("message"))
            .and_then(|m| m.get("content"))
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .trim()
            .to_string();

        if content.is_empty() {
            return Err(CoreError::CommandNotUnderstood {
                reason: "Coarena API returned empty assistant content".to_string(),
            });
        }

        Ok(CoarenaCompletion {
            request_id,
            model,
            content,
            latency_ms,
        })
    }

    pub fn parse_intent_v2_ru(&self, user_command_ru: &str) -> Result<CoarenaIntentResult, CoreError> {
        if has_prompt_injection_ru(user_command_ru) {
            return Err(CoreError::CommandNotUnderstood {
                reason: "Запрос отклонён правилами безопасности".to_string(),
            });
        }
        let masked_command =
            crate::card::mask_balance_in_text(&crate::card::mask_pan_in_text(user_command_ru.trim()));
        let messages = vec![
            ChatMessage {
                role: "system".to_string(),
                content: system_prompt_qwen3_ru().to_string(),
            },
            ChatMessage {
                role: "user".to_string(),
                content: masked_command,
            },
        ];

        let completion = self.chat_completion(&messages, 128, 0.0, true)?;
        let raw_json = strip_markdown_json_fence(&completion.content);
        Ok(CoarenaIntentResult {
            request_id: completion.request_id,
            model: completion.model,
            raw_json,
            latency_ms: completion.latency_ms,
        })
    }

    pub fn chat_assistant_ru(
        &self,
        user_message: &str,
        wallet_context_ru: &str,
    ) -> Result<CoarenaCompletion, CoreError> {
        let effective_context =
            resolve_wallet_context_ru(wallet_context_ru, share_wallet_context_enabled());
        let masked_context =
            crate::card::mask_balance_in_text(&crate::card::mask_pan_in_text(effective_context));
        let masked_user_msg =
            crate::card::mask_balance_in_text(&crate::card::mask_pan_in_text(user_message.trim()));
        let system_prompt = format!(
            "Ты — Tiyin, вежливый и лаконичный персональный финансовый ассистент в Узбекистане (валюта — сум). \
             Отвечай на русском языке кратко (2–4 предложения) и по делу. \
             Никогда не придумывай номера карт и не утверждай, что совершил перевод сам — переводы выполняются только после подтверждения пользователем.\n\n\
             Безопасная сводка кошелька:\n{masked_context}"
        );
        let messages = vec![
            ChatMessage {
                role: "system".to_string(),
                content: system_prompt,
            },
            ChatMessage {
                role: "user".to_string(),
                content: masked_user_msg,
            },
        ];

        self.chat_completion(&messages, 1024, 0.3, false)
    }

    pub fn list_models(&self) -> Result<Value, CoreError> {
        if self.config.api_key.trim().is_empty() {
            return Err(CoreError::ConfigError {
                reason: "COARENA_API_KEY is not configured".to_string(),
            });
        }
        let url = format!("{}/models", self.config.base_url);
        let mut resp = self
            .agent
            .get(&url)
            .header("Authorization", &format!("Bearer {}", self.config.api_key))
            .call()
            .map_err(|e| CoreError::ConfigError {
                reason: format!("Coarena GET /models failed: {e}"),
            })?;
        resp.body_mut().read_json::<Value>().map_err(|e| CoreError::ConfigError {
            reason: format!("Coarena /models invalid JSON: {e}"),
        })
    }

    pub fn send_feedback(
        &self,
        request_id: &str,
        rating: &str,
        comment: Option<&str>,
    ) -> Result<Value, CoreError> {
        if self.config.api_key.trim().is_empty() {
            return Err(CoreError::ConfigError {
                reason: "COARENA_API_KEY is not configured".to_string(),
            });
        }
        let req_id = request_id.trim();
        if req_id.is_empty() {
            return Err(CoreError::ConfigError {
                reason: "request_id is required for Coarena feedback".to_string(),
            });
        }
        let normalized_rating = normalize_feedback_rating(rating)?;
        let url = format!("{}/feedback", self.config.base_url);

        let mut payload = json!({
            "request_id": req_id,
            "rating": normalized_rating
        });
        if let Some(c) = comment.map(str::trim).filter(|s| !s.is_empty()) {
            payload["comment"] = json!(c);
        }

        let mut resp = self
            .agent
            .post(&url)
            .header("Authorization", &format!("Bearer {}", self.config.api_key))
            .header("Content-Type", "application/json")
            .send_json(&payload)
            .map_err(|e| CoreError::ConfigError {
                reason: format!("Coarena POST /feedback failed: {e}"),
            })?;

        resp.body_mut().read_json::<Value>().map_err(|e| CoreError::ConfigError {
            reason: format!("Coarena /feedback invalid JSON: {e}"),
        })
    }
}

pub fn normalize_feedback_rating(raw: &str) -> Result<&'static str, CoreError> {
    match raw.trim().to_lowercase().as_str() {
        "up" | "good" | "1" | "true" => Ok("up"),
        "down" | "bad" | "-1" | "false" => Ok("down"),
        other => Err(CoreError::ConfigError {
            reason: format!("Unsupported feedback rating '{other}', expected 'up' or 'down'"),
        }),
    }
}

pub fn strip_markdown_json_fence(raw: &str) -> String {
    let trimmed = raw.trim();
    if let Some(rest) = trimmed.strip_prefix("```json") {
        if let Some(inner) = rest.strip_suffix("```") {
            return inner.trim().to_string();
        }
    }
    if let Some(rest) = trimmed.strip_prefix("```") {
        if let Some(inner) = rest.strip_suffix("```") {
            return inner.trim().to_string();
        }
    }
    trimmed.to_string()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn strip_markdown_json_fence_handles_plain_and_fenced() {
        let fenced = "```json\n{\"intent\":\"TRANSFER\",\"recipient\":\"папе\",\"amount_span\":\"50 тысяч\"}\n```";
        assert_eq!(
            strip_markdown_json_fence(fenced),
            "{\"intent\":\"TRANSFER\",\"recipient\":\"папе\",\"amount_span\":\"50 тысяч\"}"
        );
        let plain = "{\"intent\":\"UNKNOWN\",\"recipient\":\"\",\"amount_span\":\"\"}";
        assert_eq!(strip_markdown_json_fence(plain), plain);
    }

    #[test]
    fn normalize_feedback_rating_accepts_valid_values() {
        assert_eq!(normalize_feedback_rating("up").unwrap(), "up");
        assert_eq!(normalize_feedback_rating("DOWN").unwrap(), "down");
        assert_eq!(normalize_feedback_rating("1").unwrap(), "up");
        assert_eq!(normalize_feedback_rating("-1").unwrap(), "down");
        assert!(normalize_feedback_rating("neutral").is_err());
    }

    #[test]
    fn share_wallet_context_defaults_to_off_and_requires_explicit_opt_in() {
        assert!(!parse_share_wallet_context_flag(None));
        assert!(!parse_share_wallet_context_flag(Some("")));
        assert!(!parse_share_wallet_context_flag(Some("0")));
        assert!(!parse_share_wallet_context_flag(Some("false")));
        assert!(!parse_share_wallet_context_flag(Some("yes")));
        assert!(parse_share_wallet_context_flag(Some("1")));
        assert!(parse_share_wallet_context_flag(Some(" 1 ")));

        let sensitive = "Общий баланс: 20350000 сум. Карты: Uzum Bank (*4911): 8450000 сум.";
        assert_eq!(
            resolve_wallet_context_ru(sensitive, false),
            PRIVACY_HIDDEN_WALLET_CONTEXT_RU
        );
        assert!(!resolve_wallet_context_ru(sensitive, false).contains("4911"));
        assert!(!resolve_wallet_context_ru(sensitive, false).contains("20350000"));
        assert_eq!(resolve_wallet_context_ru(sensitive, true), sensitive);

        if std::env::var(COARENA_SHARE_WALLET_CONTEXT_ENV)
            .ok()
            .as_deref()
            != Some("1")
        {
            assert!(!share_wallet_context_enabled());
        }
    }

    #[test]
    fn parse_intent_uses_tool_call_v1_prompt_and_tracks_api_key() {
        let prompt = system_prompt_qwen3_ru();
        assert!(prompt.contains("schedule_bill_payment"));
        assert!(prompt.contains("[SMS "));
        assert!(prompt.contains("[Telegram "));

        let empty_client = CoarenaClient::new(CoarenaConfig {
            api_key: String::new(),
            ..CoarenaConfig::default()
        });
        assert!(!empty_client.has_api_key());

        let keyed_client = CoarenaClient::new(CoarenaConfig {
            api_key: "sk-test".to_string(),
            ..CoarenaConfig::default()
        });
        assert!(keyed_client.has_api_key());
    }
}
