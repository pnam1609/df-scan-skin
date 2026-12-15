use crate::auth::{current_user, record_audit};
use crate::crypto::now_ms;
use crate::models::{decode_param, js_i64, js_str, json_err, json_ok, GameAccountDto, GameAccountJoinRow};
use serde::Deserialize;
use serde_json::json;
use worker::{Request, Response, Result, RouteContext};

const ACCOUNT_SELECT: &str = "
    SELECT g.id, g.device_id, d.name AS device_name, d.last_seen_at AS device_last_seen_at,
           d.service_on AS device_service_on, d.bot_running AS device_bot_running,
           d.active_account AS device_active_account, d.skin_account AS device_skin_account,
           d.skin_enabled AS device_skin_enabled,
           g.label, g.display_name, g.owner_user_id,
           u.username AS owner_username, u.role AS owner_role,
           g.desired_enabled, g.actual_enabled, g.pause_until, g.pause_reason,
           g.clear_pause_requested, g.finishes_json, g.has_local_creds, g.updated_at
    FROM game_accounts g
    JOIN devices d ON d.id = g.device_id
    LEFT JOIN users u ON u.id = g.owner_user_id
";

/// Admin sees all accounts (optionally filtered by ?device_id=...),
/// Member strictly sees ONLY accounts where owner_user_id = current user.
pub async fn list_accounts(req: Request, ctx: RouteContext<()>) -> Result<Response> {
    let db = ctx.d1("DB")?;
    let Some(user) = current_user(&db, &req).await? else {
        return json_err(401, "Chưa đăng nhập.");
    };

    let device_filter = req.url().ok().and_then(|u| {
        u.query_pairs()
            .find(|(k, _)| k == "device_id")
            .map(|(_, v)| v.to_string())
            .filter(|v| !v.is_empty())
    });

    let rows: Vec<GameAccountJoinRow> = if user.role == "admin" {
        if let Some(dev_id) = device_filter {
            db.prepare(&format!("{ACCOUNT_SELECT} WHERE g.device_id = ?1 ORDER BY g.label ASC"))
                .bind(&[js_str(&dev_id)])?
                .all()
                .await?
                .results()?
        } else {
            db.prepare(&format!("{ACCOUNT_SELECT} ORDER BY d.name ASC, g.label ASC"))
                .all()
                .await?
                .results()?
        }
    } else {
        db.prepare(&format!(
            "{ACCOUNT_SELECT} WHERE g.owner_user_id = ?1 ORDER BY d.name ASC, g.label ASC"
        ))
        .bind(&[js_str(&user.id)])?
        .all()
        .await?
        .results()?
    };

    let accounts: Vec<GameAccountDto> = rows.into_iter().map(GameAccountDto::from).collect();
    json_ok(&json!({ "ok": true, "accounts": accounts }))
}

#[derive(Deserialize)]
struct ToggleReq {
    enabled: bool,
}

/// Member can toggle ONLY their owned game account; Admin can toggle any game account.
pub async fn toggle_account(mut req: Request, ctx: RouteContext<()>) -> Result<Response> {
    let db = ctx.d1("DB")?;
    let Some(user) = current_user(&db, &req).await? else {
        return json_err(401, "Chưa đăng nhập.");
    };
    let Some(raw_id) = ctx.param("id") else {
        return json_err(400, "Thiếu ID tài khoản.");
    };
    let acc_id = decode_param(raw_id);
    let body: ToggleReq = match req.json().await {
        Ok(b) => b,
        Err(_) => return json_err(400, "Dữ liệu JSON không hợp lệ."),
    };

    let target = db
        .prepare(&format!("{ACCOUNT_SELECT} WHERE g.id = ?1 LIMIT 1"))
        .bind(&[js_str(&acc_id)])?
        .first::<GameAccountJoinRow>(None)
        .await?;
    let Some(target) = target else {
        return json_err(404, "Không tìm thấy tài khoản.");
    };

    if user.role != "admin" && target.owner_user_id.as_deref() != Some(user.id.as_str()) {
        return json_err(403, "Bạn không có quyền bật/tắt tài khoản này.");
    }

    let now = now_ms();
    let en_i = if body.enabled { 1 } else { 0 };
    let clear_pause = if body.enabled { 1 } else { 0 };

    db.prepare(
        "UPDATE game_accounts
         SET desired_enabled = ?1,
             clear_pause_requested = CASE WHEN ?2 = 1 THEN 1 ELSE clear_pause_requested END,
             updated_at = ?3
         WHERE id = ?4",
    )
    .bind(&[js_i64(en_i), js_i64(clear_pause), js_i64(now), js_str(&acc_id)])?
    .run()
    .await?;

    db.prepare("UPDATE devices SET desired_version = desired_version + 1, updated_at = ?1 WHERE id = ?2")
        .bind(&[js_i64(now), js_str(&target.device_id)])?
        .run()
        .await?;

    let verb = if body.enabled { "bật đúc đồ" } else { "tắt đúc đồ" };
    record_audit(
        &db,
        &format!("@{}", user.username),
        if body.enabled { "enable_account" } else { "disable_account" },
        &format!("{} · {}", target.label, target.display_name),
        &format!("{verb} trên {}", target.device_name),
    )
    .await?;

    let updated = db
        .prepare(&format!("{ACCOUNT_SELECT} WHERE g.id = ?1 LIMIT 1"))
        .bind(&[js_str(&acc_id)])?
        .first::<GameAccountJoinRow>(None)
        .await?
        .map(GameAccountDto::from);

    json_ok(&json!({ "ok": true, "account": updated }))
}

/// Request immediate resume of a 4-hour conflict pause (Member for own account, Admin for any).
pub async fn resume_account(req: Request, ctx: RouteContext<()>) -> Result<Response> {
    let db = ctx.d1("DB")?;
    let Some(user) = current_user(&db, &req).await? else {
        return json_err(401, "Chưa đăng nhập.");
    };
    let Some(raw_id) = ctx.param("id") else {
        return json_err(400, "Thiếu ID tài khoản.");
    };
    let acc_id = decode_param(raw_id);

    let target = db
        .prepare(&format!("{ACCOUNT_SELECT} WHERE g.id = ?1 LIMIT 1"))
        .bind(&[js_str(&acc_id)])?
        .first::<GameAccountJoinRow>(None)
        .await?;
    let Some(target) = target else {
        return json_err(404, "Không tìm thấy tài khoản.");
    };

    if user.role != "admin" && target.owner_user_id.as_deref() != Some(user.id.as_str()) {
        return json_err(403, "Bạn không có quyền gỡ tạm tắt tài khoản này.");
    }

    let now = now_ms();
    db.prepare(
        "UPDATE game_accounts SET desired_enabled = 1, clear_pause_requested = 1, updated_at = ?1 WHERE id = ?2",
    )
    .bind(&[js_i64(now), js_str(&acc_id)])?
    .run()
    .await?;

    db.prepare("UPDATE devices SET desired_version = desired_version + 1, updated_at = ?1 WHERE id = ?2")
        .bind(&[js_i64(now), js_str(&target.device_id)])?
        .run()
        .await?;

    record_audit(
        &db,
        &format!("@{}", user.username),
        "resume_pause",
        &format!("{} · {}", target.label, target.display_name),
        &format!("gỡ tạm tắt 4h trên {}", target.device_name),
    )
    .await?;

    let updated = db
        .prepare(&format!("{ACCOUNT_SELECT} WHERE g.id = ?1 LIMIT 1"))
        .bind(&[js_str(&acc_id)])?
        .first::<GameAccountJoinRow>(None)
        .await?
        .map(GameAccountDto::from);

    json_ok(&json!({ "ok": true, "account": updated }))
}
