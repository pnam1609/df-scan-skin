use crate::auth::{
    build_clear_cookie, build_session_cookie, create_session, current_user, extract_session_token,
    is_https_request, record_audit, validate_password, validate_username,
};
use crate::crypto::{hash_password, new_id, now_ms, sha256_hex, verify_password};
use crate::models::{js_i64, js_str, json_err, json_ok, json_with_status, CountRow, UserPublic, UserRow};
use serde::Deserialize;
use serde_json::json;
use worker::{Request, Response, Result, RouteContext};

const MAX_FAILED_LOGINS: i64 = 6;
const LOCKOUT_MS: i64 = 15 * 60 * 1000; // 15 min brute-force lockout

pub async fn health(_req: Request, _ctx: RouteContext<()>) -> Result<Response> {
    json_ok(&json!({ "ok": true, "service": "fbot-web-api", "now": now_ms() }))
}

pub async fn bootstrap_status(_req: Request, ctx: RouteContext<()>) -> Result<Response> {
    let db = ctx.d1("DB")?;
    let row = db
        .prepare("SELECT COUNT(*) AS cnt FROM users WHERE role = 'admin'")
        .first::<CountRow>(None)
        .await?;
    let needs_bootstrap = row.map(|r| r.cnt == 0).unwrap_or(true);
    json_ok(&json!({ "ok": true, "needs_bootstrap": needs_bootstrap }))
}

#[derive(Deserialize)]
struct BootstrapReq {
    username: String,
    display_name: Option<String>,
    password: String,
}

/// One-time setup to create the very first Admin account when D1 has zero admins.
pub async fn bootstrap(mut req: Request, ctx: RouteContext<()>) -> Result<Response> {
    let db = ctx.d1("DB")?;
    let row = db
        .prepare("SELECT COUNT(*) AS cnt FROM users WHERE role = 'admin'")
        .first::<CountRow>(None)
        .await?;
    if row.map(|r| r.cnt).unwrap_or(0) > 0 {
        return json_err(403, "Hệ thống đã có tài khoản Admin.");
    }

    let body: BootstrapReq = match req.json().await {
        Ok(b) => b,
        Err(_) => return json_err(400, "Dữ liệu JSON không hợp lệ."),
    };
    let username = match validate_username(&body.username) {
        Ok(u) => u,
        Err(e) => return json_err(400, e),
    };
    if let Err(e) = validate_password(&body.password) {
        return json_err(400, e);
    }
    let display_name = body
        .display_name
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or(&username)
        .to_string();

    let (pw_hash, pw_salt) = hash_password(&body.password).await?;
    let user_id = new_id("usr")?;
    let now = now_ms();

    db.prepare(
        "INSERT INTO users (id, username, display_name, password_hash, password_salt, role, active, created_at, updated_at)
         VALUES (?1, ?2, ?3, ?4, ?5, 'admin', 1, ?6, ?7)",
    )
    .bind(&[
        js_str(&user_id),
        js_str(&username),
        js_str(&display_name),
        js_str(&pw_hash),
        js_str(&pw_salt),
        js_i64(now),
        js_i64(now),
    ])?
    .run()
    .await?;

    let token = create_session(&db, &user_id).await?;
    record_audit(&db, &format!("@{username}"), "bootstrap_admin", &username, "Khởi tạo Admin đầu tiên").await?;

    let cookie = build_session_cookie(&token, is_https_request(&req));
    json_with_status(
        &json!({
            "ok": true,
            "user": {
                "id": user_id,
                "username": username,
                "display_name": display_name,
                "role": "admin",
                "active": true,
                "created_at": now
            }
        }),
        201,
        Some(&cookie),
    )
}

#[derive(Deserialize)]
struct LoginReq {
    username: String,
    password: String,
}

pub async fn login(mut req: Request, ctx: RouteContext<()>) -> Result<Response> {
    let db = ctx.d1("DB")?;
    let body: LoginReq = match req.json().await {
        Ok(b) => b,
        Err(_) => return json_err(400, "Dữ liệu JSON không hợp lệ."),
    };
    let username = body.username.trim().to_lowercase();
    if username.is_empty() || body.password.is_empty() {
        return json_err(400, "Vui lòng nhập đầy đủ tên đăng nhập và mật khẩu.");
    }

    let user = db
        .prepare(
            "SELECT id, username, display_name, password_hash, password_salt, role, active,
                    failed_attempts, locked_until, created_at
             FROM users WHERE username = ?1 LIMIT 1",
        )
        .bind(&[js_str(&username)])?
        .first::<UserRow>(None)
        .await?;

    let Some(user) = user else {
        return json_err(401, "Sai tên đăng nhập hoặc mật khẩu.");
    };
    if !user.active {
        return json_err(403, "Tài khoản này đang bị khóa bởi Admin.");
    }

    let now = now_ms();
    if user.locked_until > now {
        let mins = ((user.locked_until - now) / 60_000).max(1);
        return json_err(
            429,
            &format!("Nhập sai quá nhiều lần. Thử lại sau {mins} phút."),
        );
    }

    let ok = verify_password(&body.password, &user.password_hash, &user.password_salt).await?;
    if !ok {
        let next_fail = user.failed_attempts + 1;
        let lock_until = if next_fail >= MAX_FAILED_LOGINS {
            now + LOCKOUT_MS
        } else {
            0
        };
        db.prepare("UPDATE users SET failed_attempts = ?1, locked_until = ?2, updated_at = ?3 WHERE id = ?4")
            .bind(&[js_i64(next_fail), js_i64(lock_until), js_i64(now), js_str(&user.id)])?
            .run()
            .await?;
        return json_err(401, "Sai tên đăng nhập hoặc mật khẩu.");
    }

    if user.failed_attempts > 0 || user.locked_until > 0 {
        db.prepare("UPDATE users SET failed_attempts = 0, locked_until = 0, updated_at = ?1 WHERE id = ?2")
            .bind(&[js_i64(now), js_str(&user.id)])?
            .run()
            .await?;
    }

    let token = create_session(&db, &user.id).await?;
    let cookie = build_session_cookie(&token, is_https_request(&req));
    json_with_status(&json!({ "ok": true, "user": UserPublic::from(&user) }), 200, Some(&cookie))
}

pub async fn logout(req: Request, ctx: RouteContext<()>) -> Result<Response> {
    let db = ctx.d1("DB")?;
    if let Some(raw) = extract_session_token(&req) {
        let hash = sha256_hex(&raw).await?;
        let _ = db
            .prepare("DELETE FROM sessions WHERE token_hash = ?1")
            .bind(&[js_str(&hash)])?
            .run()
            .await;
    }
    let cookie = build_clear_cookie(is_https_request(&req));
    json_with_status(&json!({ "ok": true }), 200, Some(&cookie))
}

pub async fn me(req: Request, ctx: RouteContext<()>) -> Result<Response> {
    let db = ctx.d1("DB")?;
    let Some(user) = current_user(&db, &req).await? else {
        return json_err(401, "Chưa đăng nhập.");
    };
    json_ok(&json!({ "ok": true, "user": UserPublic::from(&user) }))
}

#[derive(Deserialize)]
struct UpdateMeReq {
    username: Option<String>,
    display_name: Option<String>,
    current_password: Option<String>,
    new_password: Option<String>,
}

/// Both Members and Admins can self-edit their own Web username, display_name, and Web password.
pub async fn update_me(mut req: Request, ctx: RouteContext<()>) -> Result<Response> {
    let db = ctx.d1("DB")?;
    let Some(user) = current_user(&db, &req).await? else {
        return json_err(401, "Chưa đăng nhập.");
    };
    let body: UpdateMeReq = match req.json().await {
        Ok(b) => b,
        Err(_) => return json_err(400, "Dữ liệu JSON không hợp lệ."),
    };

    let next_username = match body.username.as_deref() {
        Some(raw) if !raw.trim().is_empty() => match validate_username(raw) {
            Ok(u) => u,
            Err(e) => return json_err(400, e),
        },
        _ => user.username.clone(),
    };
    let next_display = body
        .display_name
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(String::from)
        .unwrap_or_else(|| user.display_name.clone());

    if next_username != user.username {
        let exists = db
            .prepare("SELECT COUNT(*) AS cnt FROM users WHERE username = ?1 AND id != ?2")
            .bind(&[js_str(&next_username), js_str(&user.id)])?
            .first::<CountRow>(None)
            .await?
            .map(|r| r.cnt)
            .unwrap_or(0);
        if exists > 0 {
            return json_err(409, "Username đã được sử dụng.");
        }
    }

    let mut next_hash = user.password_hash.clone();
    let mut next_salt = user.password_salt.clone();
    let mut password_changed = false;

    if let Some(new_pw) = body.new_password.as_deref().filter(|s| !s.is_empty()) {
        if let Err(e) = validate_password(new_pw) {
            return json_err(400, e);
        }
        let cur_pw = body.current_password.as_deref().unwrap_or("");
        if cur_pw.is_empty() {
            return json_err(400, "Cần nhập mật khẩu hiện tại để đổi mật khẩu mới.");
        }
        let valid = verify_password(cur_pw, &user.password_hash, &user.password_salt).await?;
        if !valid {
            return json_err(401, "Mật khẩu hiện tại không đúng.");
        }
        let (h, s) = hash_password(new_pw).await?;
        next_hash = h;
        next_salt = s;
        password_changed = true;
    }

    let now = now_ms();
    db.prepare(
        "UPDATE users SET username = ?1, display_name = ?2, password_hash = ?3, password_salt = ?4, updated_at = ?5
         WHERE id = ?6",
    )
    .bind(&[
        js_str(&next_username),
        js_str(&next_display),
        js_str(&next_hash),
        js_str(&next_salt),
        js_i64(now),
        js_str(&user.id),
    ])?
    .run()
    .await?;

    let detail = if password_changed {
        "Đổi thông tin & mật khẩu Web (PBKDF2)"
    } else {
        "Cập nhật tên hiển thị / username Web"
    };
    record_audit(&db, &format!("@{next_username}"), "self_update_profile", &next_username, detail).await?;

    json_ok(&json!({
        "ok": true,
        "user": {
            "id": user.id,
            "username": next_username,
            "display_name": next_display,
            "role": user.role,
            "active": user.active,
            "created_at": user.created_at
        }
    }))
}
