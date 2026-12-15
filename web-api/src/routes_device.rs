use crate::auth::{authenticate_device, record_audit, validate_password, validate_username};
use crate::crypto::{hash_password, new_id, now_ms};
use crate::models::{de_bool_int, de_i64, js_i64, js_opt_str, js_str, json_err, json_ok, UserRow};
use serde::{Deserialize, Serialize};
use serde_json::json;
use std::collections::HashMap;
use worker::{Request, Response, Result, RouteContext};

#[derive(Deserialize)]
struct DeviceAccountTelemetry {
    label: String,
    display_name: String,
    enabled: bool,
    #[serde(default)]
    pause_until: i64,
    #[serde(default)]
    pause_reason: String,
    #[serde(default)]
    finishes: HashMap<String, i64>,
    #[serde(default = "default_true")]
    has_local_creds: bool,
}

fn default_true() -> bool {
    true
}

#[derive(Deserialize)]
struct DeviceSyncReq {
    #[serde(default)]
    applied_version: i64,
    #[serde(default)]
    local_override: bool,
    #[serde(default)]
    service_on: bool,
    #[serde(default)]
    bot_running: bool,
    #[serde(default)]
    active_account: String,
    #[serde(default)]
    display_info: String,
    #[serde(default)]
    wake_at: i64,
    #[serde(default)]
    wake_reason: String,
    #[serde(default = "default_true")]
    automation_enabled: bool,
    #[serde(default)]
    auto_sell: bool,
    #[serde(default)]
    skin_enabled: bool,
    #[serde(default)]
    skin_add_favorites: bool,
    #[serde(default = "default_group_min")]
    group_window_min: i64,
    #[serde(default)]
    skin_account: String,
    #[serde(default)]
    tg_pending: i64,
    #[serde(default)]
    tg_failed: i64,
    #[serde(default)]
    tg_chat_masked: String,
    #[serde(default)]
    acked_command_ids: Vec<String>,
    #[serde(default)]
    accounts: Vec<DeviceAccountTelemetry>,
}

fn default_group_min() -> i64 {
    15
}

#[derive(Deserialize, Serialize)]
struct DesiredAccountRow {
    label: String,
    #[serde(deserialize_with = "de_bool_int")]
    desired_enabled: bool,
    #[serde(deserialize_with = "de_bool_int")]
    clear_pause_requested: bool,
}

#[derive(Deserialize, Serialize)]
struct PendingCommandRow {
    id: String,
    command: String,
    payload_json: String,
    #[serde(deserialize_with = "de_i64")]
    created_at: i64,
}

/// Two-way sync endpoint called by Android Fbot Bridge (`CloudSync.kt`) using `X-Device-Token`.
/// Never receives or stores Garena IDs, Garena passwords, or Telegram bot tokens.
pub async fn device_sync(mut req: Request, ctx: RouteContext<()>) -> Result<Response> {
    let db = ctx.d1("DB")?;
    let Some(device) = authenticate_device(&db, &req).await? else {
        return json_err(401, "Device token không hợp lệ.");
    };
    let body: DeviceSyncReq = match req.json().await {
        Ok(b) => b,
        Err(_) => return json_err(400, "Payload sync không hợp lệ."),
    };
    let now = now_ms();

    // 1. Mark acknowledged commands as done
    for cmd_id in &body.acked_command_ids {
        db.prepare(
            "UPDATE device_commands SET status = 'done', acked_at = ?1
             WHERE id = ?2 AND device_id = ?3",
        )
        .bind(&[js_i64(now), js_str(cmd_id), js_str(&device.id)])?
        .run()
        .await?;
    }

    // 2. Determine whether local phone edits should promote to desired state.
    //    Local edits promote when the phone had already applied the latest server version (or first sync).
    let adopt_local = body.local_override
        && (body.applied_version >= device.desired_version || device.applied_version == 0);
    let next_desired_version = if adopt_local {
        device.desired_version + 1
    } else {
        device.desired_version
    };
    let next_applied = if adopt_local {
        next_desired_version
    } else {
        body.applied_version.max(device.applied_version)
    };

    if adopt_local || device.last_seen_at == 0 {
        db.prepare(
            "UPDATE devices
             SET last_seen_at = ?1, applied_version = ?2, desired_version = ?3,
                 service_on = ?4, bot_running = ?5, active_account = ?6, display_info = ?7,
                 wake_at = ?8, wake_reason = ?9,
                 automation_enabled = ?10, auto_sell = ?11, skin_enabled = ?12,
                 skin_add_favorites = ?13, group_window_min = ?14, skin_account = ?15,
                 tg_pending = ?16, tg_failed = ?17, tg_chat_masked = ?18, updated_at = ?19
             WHERE id = ?20",
        )
        .bind(&[
            js_i64(now),
            js_i64(next_applied),
            js_i64(next_desired_version),
            js_i64(if body.service_on { 1 } else { 0 }),
            js_i64(if body.bot_running { 1 } else { 0 }),
            js_str(&body.active_account),
            js_str(&body.display_info),
            js_i64(body.wake_at),
            js_str(&body.wake_reason),
            js_i64(if body.automation_enabled { 1 } else { 0 }),
            js_i64(if body.auto_sell { 1 } else { 0 }),
            js_i64(if body.skin_enabled { 1 } else { 0 }),
            js_i64(if body.skin_add_favorites { 1 } else { 0 }),
            js_i64(body.group_window_min.clamp(1, 180)),
            js_str(&body.skin_account),
            js_i64(body.tg_pending),
            js_i64(body.tg_failed),
            js_str(&body.tg_chat_masked),
            js_i64(now),
            js_str(&device.id),
        ])?
        .run()
        .await?;
    } else {
        // Update live telemetry ONLY; preserve desired_* config waiting for phone to apply
        db.prepare(
            "UPDATE devices
             SET last_seen_at = ?1, applied_version = ?2,
                 service_on = ?3, bot_running = ?4, active_account = ?5, display_info = ?6,
                 wake_at = ?7, wake_reason = ?8,
                 tg_pending = ?9, tg_failed = ?10, tg_chat_masked = ?11, updated_at = ?12
             WHERE id = ?13",
        )
        .bind(&[
            js_i64(now),
            js_i64(next_applied),
            js_i64(if body.service_on { 1 } else { 0 }),
            js_i64(if body.bot_running { 1 } else { 0 }),
            js_str(&body.active_account),
            js_str(&body.display_info),
            js_i64(body.wake_at),
            js_str(&body.wake_reason),
            js_i64(body.tg_pending),
            js_i64(body.tg_failed),
            js_str(&body.tg_chat_masked),
            js_i64(now),
            js_str(&device.id),
        ])?
        .run()
        .await?;
    }

    // 3. Upsert per-account live telemetry
    for acc in &body.accounts {
        let label = acc.label.trim();
        if label.is_empty() {
            continue;
        }
        let acc_id = format!("{}|{}", device.id, label);
        let fin_json = serde_json::to_string(&acc.finishes).unwrap_or_else(|_| "{}".into());
        let en_i = if acc.enabled { 1 } else { 0 };
        let creds_i = if acc.has_local_creds { 1 } else { 0 };
        let clear_done = if acc.pause_until == 0 { 0 } else { 1 };

        if adopt_local {
            db.prepare(
                "INSERT INTO game_accounts (
                    id, device_id, label, display_name, desired_enabled, actual_enabled,
                    pause_until, pause_reason, clear_pause_requested, finishes_json, has_local_creds, updated_at
                 ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, 0, ?9, ?10, ?11)
                 ON CONFLICT(device_id, label) DO UPDATE SET
                    display_name = excluded.display_name,
                    desired_enabled = excluded.desired_enabled,
                    actual_enabled = excluded.actual_enabled,
                    pause_until = excluded.pause_until,
                    pause_reason = excluded.pause_reason,
                    clear_pause_requested = 0,
                    finishes_json = excluded.finishes_json,
                    has_local_creds = excluded.has_local_creds,
                    updated_at = excluded.updated_at",
            )
            .bind(&[
                js_str(&acc_id),
                js_str(&device.id),
                js_str(label),
                js_str(&acc.display_name),
                js_i64(en_i),
                js_i64(en_i),
                js_i64(acc.pause_until),
                js_str(&acc.pause_reason),
                js_str(&fin_json),
                js_i64(creds_i),
                js_i64(now),
            ])?
            .run()
            .await?;
        } else {
            db.prepare(
                "INSERT INTO game_accounts (
                    id, device_id, label, display_name, desired_enabled, actual_enabled,
                    pause_until, pause_reason, clear_pause_requested, finishes_json, has_local_creds, updated_at
                 ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, 0, ?9, ?10, ?11)
                 ON CONFLICT(device_id, label) DO UPDATE SET
                    display_name = excluded.display_name,
                    actual_enabled = excluded.actual_enabled,
                    pause_until = excluded.pause_until,
                    pause_reason = excluded.pause_reason,
                    clear_pause_requested = CASE WHEN ?12 = 0 THEN 0 ELSE game_accounts.clear_pause_requested END,
                    finishes_json = excluded.finishes_json,
                    has_local_creds = excluded.has_local_creds,
                    updated_at = excluded.updated_at",
            )
            .bind(&[
                js_str(&acc_id),
                js_str(&device.id),
                js_str(label),
                js_str(&acc.display_name),
                js_i64(en_i),
                js_i64(en_i),
                js_i64(acc.pause_until),
                js_str(&acc.pause_reason),
                js_str(&fin_json),
                js_i64(creds_i),
                js_i64(now),
                js_i64(clear_done),
            ])?
            .run()
            .await?;
        }
    }

    // 4. Fetch authoritative desired config & pending commands to send back to the phone
    let fresh_dev = db
        .prepare(
            "SELECT id, name, token_hint, desired_version, applied_version, last_seen_at,
                    service_on, bot_running, active_account, display_info, wake_at, wake_reason,
                    automation_enabled, auto_sell, skin_enabled, skin_add_favorites,
                    group_window_min, skin_account, tg_pending, tg_failed, tg_chat_masked
             FROM devices WHERE id = ?1 LIMIT 1",
        )
        .bind(&[js_str(&device.id)])?
        .first::<crate::models::DeviceRow>(None)
        .await?
        .unwrap_or(device);

    let desired_accounts: Vec<DesiredAccountRow> = db
        .prepare(
            "SELECT label, desired_enabled, clear_pause_requested
             FROM game_accounts WHERE device_id = ?1 ORDER BY label ASC",
        )
        .bind(&[js_str(&fresh_dev.id)])?
        .all()
        .await?
        .results()?;

    let pending_commands: Vec<PendingCommandRow> = db
        .prepare(
            "SELECT id, command, payload_json, created_at
             FROM device_commands
             WHERE device_id = ?1 AND status = 'pending'
             ORDER BY created_at ASC LIMIT 10",
        )
        .bind(&[js_str(&fresh_dev.id)])?
        .all()
        .await?
        .results()?;

    json_ok(&json!({
        "ok": true,
        "server_time": now,
        "adopted_local": adopt_local,
        "desired_version": fresh_dev.desired_version,
        "settings": {
            "automation_enabled": fresh_dev.automation_enabled,
            "auto_sell": fresh_dev.auto_sell,
            "skin_enabled": fresh_dev.skin_enabled,
            "skin_add_favorites": fresh_dev.skin_add_favorites,
            "group_window_min": fresh_dev.group_window_min,
            "skin_account": fresh_dev.skin_account
        },
        "accounts": desired_accounts,
        "commands": pending_commands
    }))
}

#[derive(Deserialize)]
struct MobileUpsertAccountReq {
    label: String,
    display_name: String,
    enabled: bool,
    #[serde(default)]
    clear_pause: bool,
    web_sync_enabled: bool,
    web_username: Option<String>,
    web_password: Option<String>,
    web_role: Option<String>,
}

/// Called directly from Android's dual-section "Thêm / Sửa tài khoản" sheet on Save.
/// Syncs the game account metadata AND creates/updates the linked Web login user (hashed via PBKDF2).
/// Strictly NEVER accepts Garena ID or Garena password.
pub async fn device_upsert_account(mut req: Request, ctx: RouteContext<()>) -> Result<Response> {
    let db = ctx.d1("DB")?;
    let Some(device) = authenticate_device(&db, &req).await? else {
        return json_err(401, "Device token không hợp lệ.");
    };
    let body: MobileUpsertAccountReq = match req.json().await {
        Ok(b) => b,
        Err(_) => return json_err(400, "Payload upsert không hợp lệ."),
    };
    let label = body.label.trim();
    if label.is_empty() || label.contains('|') {
        return json_err(400, "Mã tài khoản (label) không hợp lệ.");
    }
    let display_name = if body.display_name.trim().is_empty() {
        label.to_string()
    } else {
        body.display_name.trim().to_string()
    };

    let now = now_ms();
    let mut owner_user_id: Option<String> = None;
    let mut synced_username: Option<String> = None;

    if body.web_sync_enabled {
        let raw_user = body.web_username.as_deref().unwrap_or("").trim();
        if raw_user.is_empty() {
            return json_err(400, "Cần nhập Username Web khi bật đồng bộ tài khoản Web.");
        }
        let username = match validate_username(raw_user) {
            Ok(u) => u,
            Err(e) => return json_err(400, e),
        };
        let role = match body.web_role.as_deref().unwrap_or("member") {
            "admin" => "admin",
            _ => "member",
        };

        let existing = db
            .prepare(
                "SELECT id, username, display_name, password_hash, password_salt, role, active,
                        failed_attempts, locked_until, created_at
                 FROM users WHERE username = ?1 LIMIT 1",
            )
            .bind(&[js_str(&username)])?
            .first::<UserRow>(None)
            .await?;

        if let Some(u) = existing {
            let mut next_hash = u.password_hash.clone();
            let mut next_salt = u.password_salt.clone();
            if let Some(pw) = body.web_password.as_deref().filter(|s| !s.is_empty()) {
                if let Err(e) = validate_password(pw) {
                    return json_err(400, e);
                }
                let (h, s) = hash_password(pw).await?;
                next_hash = h;
                next_salt = s;
            }
            db.prepare(
                "UPDATE users
                 SET display_name = ?1, password_hash = ?2, password_salt = ?3, role = ?4, updated_at = ?5
                 WHERE id = ?6",
            )
            .bind(&[
                js_str(&display_name),
                js_str(&next_hash),
                js_str(&next_salt),
                js_str(role),
                js_i64(now),
                js_str(&u.id),
            ])?
            .run()
            .await?;
            owner_user_id = Some(u.id);
        } else {
            let pw = body.web_password.as_deref().unwrap_or("");
            if let Err(e) = validate_password(pw) {
                return json_err(400, e);
            }
            let (h, s) = hash_password(pw).await?;
            let new_uid = new_id("usr")?;
            db.prepare(
                "INSERT INTO users (id, username, display_name, password_hash, password_salt, role, active, created_at, updated_at)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, 1, ?7, ?8)",
            )
            .bind(&[
                js_str(&new_uid),
                js_str(&username),
                js_str(&display_name),
                js_str(&h),
                js_str(&s),
                js_str(role),
                js_i64(now),
                js_i64(now),
            ])?
            .run()
            .await?;
            owner_user_id = Some(new_uid);
        }
        synced_username = Some(username);
    }

    let acc_id = format!("{}|{}", device.id, label);
    let en_i = if body.enabled { 1 } else { 0 };
    let pause_until = if body.clear_pause { 0 } else { -1 };

    db.prepare(
        "INSERT INTO game_accounts (
            id, device_id, label, display_name, owner_user_id,
            desired_enabled, actual_enabled, pause_until, pause_reason,
            clear_pause_requested, has_local_creds, updated_at
         ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, 0, '', 0, 1, ?8)
         ON CONFLICT(device_id, label) DO UPDATE SET
            display_name = excluded.display_name,
            owner_user_id = COALESCE(excluded.owner_user_id, game_accounts.owner_user_id),
            desired_enabled = excluded.desired_enabled,
            actual_enabled = excluded.actual_enabled,
            pause_until = CASE WHEN ?9 = 0 THEN 0 ELSE game_accounts.pause_until END,
            pause_reason = CASE WHEN ?9 = 0 THEN '' ELSE game_accounts.pause_reason END,
            clear_pause_requested = 0,
            updated_at = excluded.updated_at",
    )
    .bind(&[
        js_str(&acc_id),
        js_str(&device.id),
        js_str(label),
        js_str(&display_name),
        js_opt_str(owner_user_id.as_deref()),
        js_i64(en_i),
        js_i64(en_i),
        js_i64(now),
        js_i64(pause_until),
    ])?
    .run()
    .await?;

    let next_ver = device.desired_version + 1;
    db.prepare(
        "UPDATE devices SET desired_version = ?1, applied_version = ?1, last_seen_at = ?2, updated_at = ?2 WHERE id = ?3",
    )
    .bind(&[js_i64(next_ver), js_i64(now), js_str(&device.id)])?
    .run()
    .await?;

    record_audit(
        &db,
        &device.name,
        "mobile_upsert_account",
        &format!("{label} · {display_name}"),
        &synced_username
            .as_deref()
            .map(|u| format!("đồng bộ user @{u}"))
            .unwrap_or_else(|| "cập nhật tài khoản từ app".into()),
    )
    .await?;

    json_ok(&json!({
        "ok": true,
        "account_id": acc_id,
        "desired_version": next_ver,
        "web_username": synced_username
    }))
}
