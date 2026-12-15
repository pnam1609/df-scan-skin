use crate::crypto::{new_id, now_ms, random_hex, sha256_hex};
use crate::models::{js_i64, js_str, DeviceRow, UserRow};
use worker::{D1Database, Request, Result};

pub const SESSION_COOKIE_NAME: &str = "fbot_session";
pub const SESSION_TTL_MS: i64 = 14 * 24 * 60 * 60 * 1000; // 14 days

pub fn extract_session_token(req: &Request) -> Option<String> {
    let cookie_header = req.headers().get("Cookie").ok().flatten()?;
    for part in cookie_header.split(';') {
        let trimmed = part.trim();
        if let Some(val) = trimmed.strip_prefix(&format!("{SESSION_COOKIE_NAME}=")) {
            let v = val.trim();
            if !v.is_empty() {
                return Some(v.to_string());
            }
        }
    }
    None
}

pub fn build_session_cookie(token: &str, secure: bool) -> String {
    let max_age = SESSION_TTL_MS / 1000;
    let sec = if secure { "; Secure" } else { "" };
    format!("{SESSION_COOKIE_NAME}={token}; Path=/; HttpOnly; SameSite=Lax; Max-Age={max_age}{sec}")
}

pub fn build_clear_cookie(secure: bool) -> String {
    let sec = if secure { "; Secure" } else { "" };
    format!("{SESSION_COOKIE_NAME}=; Path=/; HttpOnly; SameSite=Lax; Max-Age=0{sec}")
}

pub fn is_https_request(req: &Request) -> bool {
    if let Ok(url) = req.url() {
        return url.scheme() == "https";
    }
    true
}

pub async fn create_session(db: &D1Database, user_id: &str) -> Result<String> {
    let raw_token = random_hex(32)?;
    let token_hash = sha256_hex(&raw_token).await?;
    let id = new_id("ses")?;
    let now = now_ms();
    let expires = now + SESSION_TTL_MS;

    db.prepare(
        "INSERT INTO sessions (id, user_id, token_hash, expires_at, created_at) VALUES (?1, ?2, ?3, ?4, ?5)",
    )
    .bind(&[
        js_str(&id),
        js_str(user_id),
        js_str(&token_hash),
        js_i64(expires),
        js_i64(now),
    ])?
    .run()
    .await?;

    Ok(raw_token)
}

pub async fn current_user(db: &D1Database, req: &Request) -> Result<Option<UserRow>> {
    let Some(raw) = extract_session_token(req) else {
        return Ok(None);
    };
    let token_hash = sha256_hex(&raw).await?;
    let now = now_ms();
    let row = db
        .prepare(
            "SELECT u.id, u.username, u.display_name, u.password_hash, u.password_salt,
                    u.role, u.active, u.failed_attempts, u.locked_until, u.created_at
             FROM sessions s
             JOIN users u ON u.id = s.user_id
             WHERE s.token_hash = ?1 AND s.expires_at > ?2 AND u.active = 1
             LIMIT 1",
        )
        .bind(&[js_str(&token_hash), js_i64(now)])?
        .first::<UserRow>(None)
        .await?;
    Ok(row)
}

pub async fn authenticate_device(db: &D1Database, req: &Request) -> Result<Option<DeviceRow>> {
    let token = req
        .headers()
        .get("X-Device-Token")
        .ok()
        .flatten()
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty());
    let Some(token) = token else {
        return Ok(None);
    };
    let hash = sha256_hex(&token).await?;
    let row = db
        .prepare(
            "SELECT id, name, token_hint, desired_version, applied_version, last_seen_at,
                    service_on, bot_running, active_account, display_info, wake_at, wake_reason,
                    automation_enabled, auto_sell, skin_enabled, skin_add_favorites,
                    group_window_min, skin_account, tg_pending, tg_failed, tg_chat_masked
             FROM devices WHERE token_hash = ?1 LIMIT 1",
        )
        .bind(&[js_str(&hash)])?
        .first::<DeviceRow>(None)
        .await?;
    Ok(row)
}

pub async fn record_audit(
    db: &D1Database,
    actor_label: &str,
    action: &str,
    target: &str,
    detail: &str,
) -> Result<()> {
    let id = new_id("aud")?;
    let now = now_ms();
    db.prepare(
        "INSERT INTO audit_logs (id, actor_label, action, target, detail, created_at)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
    )
    .bind(&[
        js_str(&id),
        js_str(actor_label),
        js_str(action),
        js_str(target),
        js_str(detail),
        js_i64(now),
    ])?
    .run()
    .await?;
    Ok(())
}

pub fn validate_username(raw: &str) -> std::result::Result<String, &'static str> {
    let u = raw.trim().to_lowercase();
    if u.len() < 3 || u.len() > 32 {
        return Err("Username phải từ 3 đến 32 ký tự.");
    }
    if !u
        .chars()
        .all(|c| c.is_ascii_alphanumeric() || c == '_' || c == '-' || c == '.')
    {
        return Err("Username chỉ gồm chữ không dấu, số, '_', '-', '.'.");
    }
    Ok(u)
}

pub fn validate_password(raw: &str) -> std::result::Result<(), &'static str> {
    if raw.len() < 6 || raw.len() > 128 {
        return Err("Mật khẩu Web phải từ 6 đến 128 ký tự.");
    }
    Ok(())
}
