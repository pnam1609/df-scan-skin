use serde::{Deserialize, Deserializer, Serialize};
use serde_json::{json, Value};
use std::collections::HashMap;
use wasm_bindgen::JsValue;
use worker::{Headers, Response, Result};

/// Cloudflare D1 binds JS numbers as f64 (53-bit exact int precision; BigInt is unsupported).
pub fn js_i64(v: i64) -> JsValue {
    JsValue::from_f64(v as f64)
}

pub fn js_str(s: &str) -> JsValue {
    JsValue::from_str(s)
}

pub fn js_opt_str(s: Option<&str>) -> JsValue {
    match s {
        Some(v) if !v.is_empty() => JsValue::from_str(v),
        _ => JsValue::null(),
    }
}

/// Percent-decodes URL path parameters (e.g. `dev_xxx%7Cacc1` -> `dev_xxx|acc1`).
pub fn decode_param(raw: &str) -> String {
    let bytes = raw.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            let hi = (bytes[i + 1] as char).to_digit(16);
            let lo = (bytes[i + 2] as char).to_digit(16);
            if let (Some(h), Some(l)) = (hi, lo) {
                out.push(((h << 4) | l) as u8);
                i += 3;
                continue;
            }
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8(out).unwrap_or_else(|_| raw.to_string())
}

pub fn de_i64<'de, D>(deserializer: D) -> std::result::Result<i64, D::Error>
where
    D: Deserializer<'de>,
{
    let v = Value::deserialize(deserializer)?;
    match v {
        Value::Number(n) => {
            if let Some(i) = n.as_i64() {
                Ok(i)
            } else if let Some(f) = n.as_f64() {
                Ok(f as i64)
            } else {
                Ok(0)
            }
        }
        Value::Null => Ok(0),
        Value::String(s) => Ok(s.parse::<i64>().unwrap_or(0)),
        _ => Ok(0),
    }
}

pub fn de_bool_int<'de, D>(deserializer: D) -> std::result::Result<bool, D::Error>
where
    D: Deserializer<'de>,
{
    let v = Value::deserialize(deserializer)?;
    match v {
        Value::Bool(b) => Ok(b),
        Value::Number(n) => Ok(n.as_i64().unwrap_or(0) != 0 || n.as_f64().unwrap_or(0.0) != 0.0),
        _ => Ok(false),
    }
}

pub fn json_ok<T: Serialize>(data: &T) -> Result<Response> {
    json_with_status(data, 200, None)
}

pub fn json_with_status<T: Serialize>(
    data: &T,
    status: u16,
    set_cookie: Option<&str>,
) -> Result<Response> {
    let body = serde_json::to_string(data)
        .map_err(|e| worker::Error::RustError(format!("serialize error: {e}")))?;
    let headers = Headers::new();
    headers.set("Content-Type", "application/json; charset=utf-8")?;
    headers.set("Cache-Control", "no-store")?;
    if let Some(cookie) = set_cookie {
        headers.append("Set-Cookie", cookie)?;
    }
    Ok(Response::ok(body)?.with_status(status).with_headers(headers))
}

pub fn json_err(status: u16, msg: &str) -> Result<Response> {
    json_with_status(&json!({ "ok": false, "error": msg }), status, None)
}

// ---------------- Database Row Models ----------------

#[derive(Debug, Clone, Deserialize)]
pub struct UserRow {
    pub id: String,
    pub username: String,
    pub display_name: String,
    pub password_hash: String,
    pub password_salt: String,
    pub role: String,
    #[serde(deserialize_with = "de_bool_int")]
    pub active: bool,
    #[serde(deserialize_with = "de_i64")]
    pub failed_attempts: i64,
    #[serde(deserialize_with = "de_i64")]
    pub locked_until: i64,
    #[serde(deserialize_with = "de_i64")]
    pub created_at: i64,
}

#[derive(Debug, Clone, Serialize)]
pub struct UserPublic {
    pub id: String,
    pub username: String,
    pub display_name: String,
    pub role: String,
    pub active: bool,
    pub created_at: i64,
}

impl From<&UserRow> for UserPublic {
    fn from(u: &UserRow) -> Self {
        Self {
            id: u.id.clone(),
            username: u.username.clone(),
            display_name: u.display_name.clone(),
            role: u.role.clone(),
            active: u.active,
            created_at: u.created_at,
        }
    }
}

#[derive(Debug, Clone, Deserialize, Serialize)]
pub struct DeviceRow {
    pub id: String,
    pub name: String,
    pub token_hint: String,
    #[serde(deserialize_with = "de_i64")]
    pub desired_version: i64,
    #[serde(deserialize_with = "de_i64")]
    pub applied_version: i64,
    #[serde(deserialize_with = "de_i64")]
    pub last_seen_at: i64,
    #[serde(deserialize_with = "de_bool_int")]
    pub service_on: bool,
    #[serde(deserialize_with = "de_bool_int")]
    pub bot_running: bool,
    pub active_account: String,
    pub display_info: String,
    #[serde(deserialize_with = "de_i64")]
    pub wake_at: i64,
    pub wake_reason: String,
    #[serde(deserialize_with = "de_bool_int")]
    pub automation_enabled: bool,
    #[serde(deserialize_with = "de_bool_int")]
    pub auto_sell: bool,
    #[serde(deserialize_with = "de_bool_int")]
    pub skin_enabled: bool,
    #[serde(deserialize_with = "de_bool_int")]
    pub skin_add_favorites: bool,
    #[serde(deserialize_with = "de_i64")]
    pub group_window_min: i64,
    pub skin_account: String,
    #[serde(deserialize_with = "de_i64")]
    pub tg_pending: i64,
    #[serde(deserialize_with = "de_i64")]
    pub tg_failed: i64,
    pub tg_chat_masked: String,
}

#[derive(Debug, Clone, Deserialize)]
pub struct GameAccountJoinRow {
    pub id: String,
    pub device_id: String,
    pub device_name: String,
    #[serde(deserialize_with = "de_i64")]
    pub device_last_seen_at: i64,
    #[serde(deserialize_with = "de_bool_int")]
    pub device_service_on: bool,
    #[serde(deserialize_with = "de_bool_int")]
    pub device_bot_running: bool,
    pub device_active_account: String,
    pub device_skin_account: String,
    #[serde(deserialize_with = "de_bool_int")]
    pub device_skin_enabled: bool,
    pub label: String,
    pub display_name: String,
    pub owner_user_id: Option<String>,
    pub owner_username: Option<String>,
    pub owner_role: Option<String>,
    #[serde(deserialize_with = "de_bool_int")]
    pub desired_enabled: bool,
    #[serde(deserialize_with = "de_bool_int")]
    pub actual_enabled: bool,
    #[serde(deserialize_with = "de_i64")]
    pub pause_until: i64,
    pub pause_reason: String,
    #[serde(deserialize_with = "de_bool_int")]
    pub clear_pause_requested: bool,
    pub finishes_json: String,
    #[serde(deserialize_with = "de_bool_int")]
    pub has_local_creds: bool,
    #[serde(deserialize_with = "de_i64")]
    pub updated_at: i64,
}

#[derive(Debug, Clone, Serialize)]
pub struct GameAccountDto {
    pub id: String,
    pub device_id: String,
    pub device_name: String,
    pub device_last_seen_at: i64,
    pub device_service_on: bool,
    pub device_bot_running: bool,
    pub is_running_now: bool,
    pub is_skin_account: bool,
    pub skin_enabled: bool,
    pub label: String,
    pub display_name: String,
    pub owner_user_id: Option<String>,
    pub owner_username: Option<String>,
    pub owner_role: Option<String>,
    pub desired_enabled: bool,
    pub actual_enabled: bool,
    pub sync_pending: bool,
    pub pause_until: i64,
    pub pause_reason: String,
    pub clear_pause_requested: bool,
    pub finishes: HashMap<String, i64>,
    pub has_local_creds: bool,
    pub updated_at: i64,
}

impl From<GameAccountJoinRow> for GameAccountDto {
    fn from(r: GameAccountJoinRow) -> Self {
        let finishes: HashMap<String, i64> =
            serde_json::from_str(&r.finishes_json).unwrap_or_default();
        let sync_pending = r.desired_enabled != r.actual_enabled || r.clear_pause_requested;
        let is_running_now = r.device_bot_running && r.device_active_account == r.label;
        let is_skin_account = r.device_skin_account == r.label;
        Self {
            id: r.id,
            device_id: r.device_id,
            device_name: r.device_name,
            device_last_seen_at: r.device_last_seen_at,
            device_service_on: r.device_service_on,
            device_bot_running: r.device_bot_running,
            is_running_now,
            is_skin_account,
            skin_enabled: r.device_skin_enabled,
            label: r.label,
            display_name: r.display_name,
            owner_user_id: r.owner_user_id,
            owner_username: r.owner_username,
            owner_role: r.owner_role,
            desired_enabled: r.desired_enabled,
            actual_enabled: r.actual_enabled,
            sync_pending,
            pause_until: r.pause_until,
            pause_reason: r.pause_reason,
            clear_pause_requested: r.clear_pause_requested,
            finishes,
            has_local_creds: r.has_local_creds,
            updated_at: r.updated_at,
        }
    }
}

#[derive(Debug, Clone, Deserialize, Serialize)]
pub struct AuditLogRow {
    pub id: String,
    pub actor_label: String,
    pub action: String,
    pub target: String,
    pub detail: String,
    #[serde(deserialize_with = "de_i64")]
    pub created_at: i64,
}

#[derive(Debug, Clone, Deserialize)]
pub struct CountRow {
    #[serde(deserialize_with = "de_i64")]
    pub cnt: i64,
}
