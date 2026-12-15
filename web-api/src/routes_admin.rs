use crate::auth::{current_user, record_audit, validate_password, validate_username};
use crate::crypto::{hash_password, new_id, now_ms, random_hex, sha256_hex};
use crate::models::{
    decode_param, js_i64, js_opt_str, js_str, json_err, json_ok, AuditLogRow, CountRow, DeviceRow,
    UserPublic, UserRow,
};
use serde::Deserialize;
use serde_json::json;
use worker::{D1Database, Request, Response, Result, RouteContext};

async fn require_admin(db: &D1Database, req: &Request) -> Result<std::result::Result<UserRow, Response>> {
    let Some(user) = current_user(db, req).await? else {
        return Ok(Err(json_err(401, "Chưa đăng nhập.")?));
    };
    if user.role != "admin" {
        return Ok(Err(json_err(403, "Chỉ tài khoản Admin mới có quyền thực hiện.")?));
    }
    Ok(Ok(user))
}

pub async fn list_devices(req: Request, ctx: RouteContext<()>) -> Result<Response> {
    let db = ctx.d1("DB")?;
    let admin = match require_admin(&db, &req).await? {
        Ok(u) => u,
        Err(resp) => return Ok(resp),
    };
    let _ = admin;

    let devices: Vec<DeviceRow> = db
        .prepare(
            "SELECT id, name, token_hint, desired_version, applied_version, last_seen_at,
                    service_on, bot_running, active_account, display_info, wake_at, wake_reason,
                    automation_enabled, auto_sell, skin_enabled, skin_add_favorites,
                    group_window_min, skin_account, tg_pending, tg_failed, tg_chat_masked
             FROM devices ORDER BY created_at ASC",
        )
        .all()
        .await?
        .results()?;
    json_ok(&json!({ "ok": true, "devices": devices }))
}

#[derive(Deserialize)]
struct CreateDeviceReq {
    name: String,
}

/// Registers a new Android phone and returns its one-time plaintext X-Device-Token.
pub async fn create_device(mut req: Request, ctx: RouteContext<()>) -> Result<Response> {
    let db = ctx.d1("DB")?;
    let admin = match require_admin(&db, &req).await? {
        Ok(u) => u,
        Err(resp) => return Ok(resp),
    };
    let body: CreateDeviceReq = match req.json().await {
        Ok(b) => b,
        Err(_) => return json_err(400, "Dữ liệu JSON không hợp lệ."),
    };
    let name = body.name.trim();
    if name.is_empty() || name.len() > 64 {
        return json_err(400, "Tên thiết bị phải từ 1 đến 64 ký tự.");
    }

    let id = new_id("dev")?;
    let raw_token = format!("fbot_{}", random_hex(24)?);
    let token_hash = sha256_hex(&raw_token).await?;
    let hint = format!("fbot_····{}", &raw_token[raw_token.len() - 4..]);
    let now = now_ms();

    db.prepare(
        "INSERT INTO devices (id, name, token_hash, token_hint, created_at, updated_at)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
    )
    .bind(&[
        js_str(&id),
        js_str(name),
        js_str(&token_hash),
        js_str(&hint),
        js_i64(now),
        js_i64(now),
    ])?
    .run()
    .await?;

    record_audit(&db, &format!("@{}", admin.username), "create_device", name, &format!("ID: {id}")).await?;

    json_ok(&json!({
        "ok": true,
        "device": { "id": id, "name": name, "token_hint": hint },
        "device_token": raw_token
    }))
}

pub async fn rotate_device_token(req: Request, ctx: RouteContext<()>) -> Result<Response> {
    let db = ctx.d1("DB")?;
    let admin = match require_admin(&db, &req).await? {
        Ok(u) => u,
        Err(resp) => return Ok(resp),
    };
    let Some(raw_id) = ctx.param("id") else {
        return json_err(400, "Thiếu ID thiết bị.");
    };
    let dev_id = decode_param(raw_id);

    let raw_token = format!("fbot_{}", random_hex(24)?);
    let token_hash = sha256_hex(&raw_token).await?;
    let hint = format!("fbot_····{}", &raw_token[raw_token.len() - 4..]);
    let now = now_ms();

    db.prepare("UPDATE devices SET token_hash = ?1, token_hint = ?2, updated_at = ?3 WHERE id = ?4")
        .bind(&[js_str(&token_hash), js_str(&hint), js_i64(now), js_str(&dev_id)])?
        .run()
        .await?;

    record_audit(&db, &format!("@{}", admin.username), "rotate_device_token", &dev_id, "Tạo lại X-Device-Token").await?;
    json_ok(&json!({ "ok": true, "device_id": dev_id, "token_hint": hint, "device_token": raw_token }))
}

#[derive(Deserialize)]
struct DeviceSettingsReq {
    name: Option<String>,
    automation_enabled: Option<bool>,
    auto_sell: Option<bool>,
    skin_enabled: Option<bool>,
    skin_add_favorites: Option<bool>,
    group_window_min: Option<i64>,
    skin_account: Option<String>,
}

pub async fn update_device_settings(mut req: Request, ctx: RouteContext<()>) -> Result<Response> {
    let db = ctx.d1("DB")?;
    let admin = match require_admin(&db, &req).await? {
        Ok(u) => u,
        Err(resp) => return Ok(resp),
    };
    let Some(raw_id) = ctx.param("id") else {
        return json_err(400, "Thiếu ID thiết bị.");
    };
    let dev_id = decode_param(raw_id);
    let body: DeviceSettingsReq = match req.json().await {
        Ok(b) => b,
        Err(_) => return json_err(400, "Dữ liệu JSON không hợp lệ."),
    };

    let cur = db
        .prepare(
            "SELECT id, name, token_hint, desired_version, applied_version, last_seen_at,
                    service_on, bot_running, active_account, display_info, wake_at, wake_reason,
                    automation_enabled, auto_sell, skin_enabled, skin_add_favorites,
                    group_window_min, skin_account, tg_pending, tg_failed, tg_chat_masked
             FROM devices WHERE id = ?1 LIMIT 1",
        )
        .bind(&[js_str(&dev_id)])?
        .first::<DeviceRow>(None)
        .await?;
    let Some(cur) = cur else {
        return json_err(404, "Không tìm thấy thiết bị.");
    };

    let next_name = body.name.as_deref().map(str::trim).filter(|s| !s.is_empty()).unwrap_or(&cur.name);
    let next_auto = body.automation_enabled.unwrap_or(cur.automation_enabled);
    let next_sell = body.auto_sell.unwrap_or(cur.auto_sell);
    let next_skin = body.skin_enabled.unwrap_or(cur.skin_enabled);
    let next_fav = body.skin_add_favorites.unwrap_or(cur.skin_add_favorites);
    let next_gw = body.group_window_min.unwrap_or(cur.group_window_min).clamp(1, 180);
    let next_skin_acc = body
        .skin_account
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or(&cur.skin_account);

    let now = now_ms();
    db.prepare(
        "UPDATE devices
         SET name = ?1, automation_enabled = ?2, auto_sell = ?3, skin_enabled = ?4,
             skin_add_favorites = ?5, group_window_min = ?6, skin_account = ?7,
             desired_version = desired_version + 1, updated_at = ?8
         WHERE id = ?9",
    )
    .bind(&[
        js_str(next_name),
        js_i64(if next_auto { 1 } else { 0 }),
        js_i64(if next_sell { 1 } else { 0 }),
        js_i64(if next_skin { 1 } else { 0 }),
        js_i64(if next_fav { 1 } else { 0 }),
        js_i64(next_gw),
        js_str(next_skin_acc),
        js_i64(now),
        js_str(&dev_id),
    ])?
    .run()
    .await?;

    record_audit(
        &db,
        &format!("@{}", admin.username),
        "update_device_settings",
        next_name,
        &format!("auto={next_auto}, sell={next_sell}, skin={next_skin}, gom={next_gw}p"),
    )
    .await?;

    let updated = db
        .prepare(
            "SELECT id, name, token_hint, desired_version, applied_version, last_seen_at,
                    service_on, bot_running, active_account, display_info, wake_at, wake_reason,
                    automation_enabled, auto_sell, skin_enabled, skin_add_favorites,
                    group_window_min, skin_account, tg_pending, tg_failed, tg_chat_masked
             FROM devices WHERE id = ?1 LIMIT 1",
        )
        .bind(&[js_str(&dev_id)])?
        .first::<DeviceRow>(None)
        .await?;

    json_ok(&json!({ "ok": true, "device": updated }))
}

#[derive(Deserialize)]
struct CommandReq {
    command: String,
    payload: Option<serde_json::Value>,
}

pub async fn enqueue_command(mut req: Request, ctx: RouteContext<()>) -> Result<Response> {
    let db = ctx.d1("DB")?;
    let admin = match require_admin(&db, &req).await? {
        Ok(u) => u,
        Err(resp) => return Ok(resp),
    };
    let Some(raw_id) = ctx.param("id") else {
        return json_err(400, "Thiếu ID thiết bị.");
    };
    let dev_id = decode_param(raw_id);
    let body: CommandReq = match req.json().await {
        Ok(b) => b,
        Err(_) => return json_err(400, "Dữ liệu JSON không hợp lệ."),
    };
    if !matches!(body.command.as_str(), "run_all" | "stop_run" | "send_report") {
        return json_err(400, "Lệnh không hợp lệ (chỉ hỗ trợ run_all, stop_run, send_report).");
    }

    let cmd_id = new_id("cmd")?;
    let payload_str = body
        .payload
        .map(|p| p.to_string())
        .unwrap_or_else(|| "{}".to_string());
    let now = now_ms();

    db.prepare(
        "INSERT INTO device_commands (id, device_id, command, payload_json, status, requested_by, created_at)
         VALUES (?1, ?2, ?3, ?4, 'pending', ?5, ?6)",
    )
    .bind(&[
        js_str(&cmd_id),
        js_str(&dev_id),
        js_str(&body.command),
        js_str(&payload_str),
        js_str(&admin.id),
        js_i64(now),
    ])?
    .run()
    .await?;

    // If Admin clicks stop_run, also disable automation_enabled to match phone "Dừng" button.
    if body.command == "stop_run" {
        db.prepare(
            "UPDATE devices SET automation_enabled = 0, desired_version = desired_version + 1, updated_at = ?1 WHERE id = ?2",
        )
        .bind(&[js_i64(now), js_str(&dev_id)])?
        .run()
        .await?;
    }

    record_audit(
        &db,
        &format!("@{}", admin.username),
        "device_command",
        &dev_id,
        &format!("gửi lệnh {}", body.command),
    )
    .await?;

    json_ok(&json!({ "ok": true, "command_id": cmd_id, "command": body.command }))
}

pub async fn list_users(req: Request, ctx: RouteContext<()>) -> Result<Response> {
    let db = ctx.d1("DB")?;
    let _admin = match require_admin(&db, &req).await? {
        Ok(u) => u,
        Err(resp) => return Ok(resp),
    };

    let rows: Vec<UserRow> = db
        .prepare(
            "SELECT id, username, display_name, password_hash, password_salt, role, active,
                    failed_attempts, locked_until, created_at
             FROM users ORDER BY role ASC, username ASC",
        )
        .all()
        .await?
        .results()?;
    let users: Vec<UserPublic> = rows.iter().map(UserPublic::from).collect();
    json_ok(&json!({ "ok": true, "users": users }))
}

#[derive(Deserialize)]
struct CreateUserReq {
    username: String,
    display_name: Option<String>,
    password: String,
    role: Option<String>,
}

pub async fn create_user(mut req: Request, ctx: RouteContext<()>) -> Result<Response> {
    let db = ctx.d1("DB")?;
    let admin = match require_admin(&db, &req).await? {
        Ok(u) => u,
        Err(resp) => return Ok(resp),
    };
    let body: CreateUserReq = match req.json().await {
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
    let role = match body.role.as_deref().unwrap_or("member") {
        "admin" => "admin",
        _ => "member",
    };
    let display_name = body
        .display_name
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or(&username)
        .to_string();

    let exists = db
        .prepare("SELECT COUNT(*) AS cnt FROM users WHERE username = ?1")
        .bind(&[js_str(&username)])?
        .first::<CountRow>(None)
        .await?
        .map(|r| r.cnt)
        .unwrap_or(0);
    if exists > 0 {
        return json_err(409, "Username đã tồn tại.");
    }

    let (pw_hash, pw_salt) = hash_password(&body.password).await?;
    let id = new_id("usr")?;
    let now = now_ms();

    db.prepare(
        "INSERT INTO users (id, username, display_name, password_hash, password_salt, role, active, created_at, updated_at)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, 1, ?7, ?8)",
    )
    .bind(&[
        js_str(&id),
        js_str(&username),
        js_str(&display_name),
        js_str(&pw_hash),
        js_str(&pw_salt),
        js_str(role),
        js_i64(now),
        js_i64(now),
    ])?
    .run()
    .await?;

    record_audit(&db, &format!("@{}", admin.username), "create_user", &username, &format!("role={role}")).await?;

    json_ok(&json!({
        "ok": true,
        "user": {
            "id": id,
            "username": username,
            "display_name": display_name,
            "role": role,
            "active": true,
            "created_at": now
        }
    }))
}

#[derive(Deserialize)]
struct UpdateUserReq {
    display_name: Option<String>,
    role: Option<String>,
    active: Option<bool>,
    new_password: Option<String>,
}

pub async fn update_user(mut req: Request, ctx: RouteContext<()>) -> Result<Response> {
    let db = ctx.d1("DB")?;
    let admin = match require_admin(&db, &req).await? {
        Ok(u) => u,
        Err(resp) => return Ok(resp),
    };
    let Some(raw_id) = ctx.param("id") else {
        return json_err(400, "Thiếu ID user.");
    };
    let user_id = decode_param(raw_id);
    let body: UpdateUserReq = match req.json().await {
        Ok(b) => b,
        Err(_) => return json_err(400, "Dữ liệu JSON không hợp lệ."),
    };

    let target = db
        .prepare(
            "SELECT id, username, display_name, password_hash, password_salt, role, active,
                    failed_attempts, locked_until, created_at
             FROM users WHERE id = ?1 LIMIT 1",
        )
        .bind(&[js_str(&user_id)])?
        .first::<UserRow>(None)
        .await?;
    let Some(target) = target else {
        return json_err(404, "Không tìm thấy user.");
    };

    let next_role = match body.role.as_deref() {
        Some("admin") => "admin",
        Some("member") => "member",
        _ => target.role.as_str(),
    };
    let next_active = body.active.unwrap_or(target.active);
    let next_display = body
        .display_name
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or(&target.display_name);

    // Prevent admin from locking themselves out as the sole admin
    if target.id == admin.id && (!next_active || next_role != "admin") {
        let admin_cnt = db
            .prepare("SELECT COUNT(*) AS cnt FROM users WHERE role = 'admin' AND active = 1")
            .first::<CountRow>(None)
            .await?
            .map(|r| r.cnt)
            .unwrap_or(0);
        if admin_cnt <= 1 {
            return json_err(400, "Không thể hạ quyền hoặc khóa Admin duy nhất.");
        }
    }

    let mut next_hash = target.password_hash.clone();
    let mut next_salt = target.password_salt.clone();
    if let Some(new_pw) = body.new_password.as_deref().filter(|s| !s.is_empty()) {
        if let Err(e) = validate_password(new_pw) {
            return json_err(400, e);
        }
        let (h, s) = hash_password(new_pw).await?;
        next_hash = h;
        next_salt = s;
    }

    let now = now_ms();
    db.prepare(
        "UPDATE users
         SET display_name = ?1, role = ?2, active = ?3, password_hash = ?4, password_salt = ?5,
             failed_attempts = 0, locked_until = 0, updated_at = ?6
         WHERE id = ?7",
    )
    .bind(&[
        js_str(next_display),
        js_str(next_role),
        js_i64(if next_active { 1 } else { 0 }),
        js_str(&next_hash),
        js_str(&next_salt),
        js_i64(now),
        js_str(&user_id),
    ])?
    .run()
    .await?;

    // Revoke active sessions immediately if user is disabled
    if !next_active {
        db.prepare("DELETE FROM sessions WHERE user_id = ?1")
            .bind(&[js_str(&user_id)])?
            .run()
            .await?;
    }

    record_audit(
        &db,
        &format!("@{}", admin.username),
        "update_user",
        &target.username,
        &format!("role={next_role}, active={next_active}"),
    )
    .await?;

    json_ok(&json!({ "ok": true }))
}

#[derive(Deserialize)]
struct AssignOwnerReq {
    owner_user_id: Option<String>,
}

pub async fn assign_account_owner(mut req: Request, ctx: RouteContext<()>) -> Result<Response> {
    let db = ctx.d1("DB")?;
    let admin = match require_admin(&db, &req).await? {
        Ok(u) => u,
        Err(resp) => return Ok(resp),
    };
    let Some(raw_id) = ctx.param("id") else {
        return json_err(400, "Thiếu ID tài khoản.");
    };
    let acc_id = decode_param(raw_id);
    let body: AssignOwnerReq = match req.json().await {
        Ok(b) => b,
        Err(_) => return json_err(400, "Dữ liệu JSON không hợp lệ."),
    };

    let now = now_ms();
    db.prepare("UPDATE game_accounts SET owner_user_id = ?1, updated_at = ?2 WHERE id = ?3")
        .bind(&[
            js_opt_str(body.owner_user_id.as_deref()),
            js_i64(now),
            js_str(&acc_id),
        ])?
        .run()
        .await?;

    record_audit(
        &db,
        &format!("@{}", admin.username),
        "assign_owner",
        &acc_id,
        body.owner_user_id.as_deref().unwrap_or("(unassigned)"),
    )
    .await?;

    json_ok(&json!({ "ok": true }))
}

pub async fn list_audit_logs(req: Request, ctx: RouteContext<()>) -> Result<Response> {
    let db = ctx.d1("DB")?;
    let _admin = match require_admin(&db, &req).await? {
        Ok(u) => u,
        Err(resp) => return Ok(resp),
    };
    let logs: Vec<AuditLogRow> = db
        .prepare(
            "SELECT id, actor_label, action, target, detail, created_at
             FROM audit_logs ORDER BY created_at DESC LIMIT 40",
        )
        .all()
        .await?
        .results()?;
    json_ok(&json!({ "ok": true, "logs": logs }))
}
