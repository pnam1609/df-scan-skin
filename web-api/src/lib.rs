mod auth;
mod crypto;
mod models;
mod routes_accounts;
mod routes_admin;
mod routes_auth;
mod routes_device;

use worker::{event, Context, Env, Request, Response, Result, Router};

#[event(fetch)]
pub async fn main(req: Request, env: Env, _ctx: Context) -> Result<Response> {
    let path = req.path();

    // Serve static React SPA assets for all non-/api paths when ASSETS binding is present
    if !path.starts_with("/api/") && path != "/api" {
        if let Ok(assets) = env.assets("ASSETS") {
            return assets.fetch_request(req).await;
        }
        return Response::error("Not Found", 404);
    }

    let router = Router::new();

    router
        // Health & Auth
        .get_async("/api/health", routes_auth::health)
        .get_async("/api/auth/bootstrap-status", routes_auth::bootstrap_status)
        .post_async("/api/auth/bootstrap", routes_auth::bootstrap)
        .post_async("/api/auth/login", routes_auth::login)
        .post_async("/api/auth/logout", routes_auth::logout)
        .get_async("/api/auth/me", routes_auth::me)
        .patch_async("/api/auth/me", routes_auth::update_me)
        // Accounts (RBAC: Member owns their account, Admin owns all)
        .get_async("/api/accounts", routes_accounts::list_accounts)
        .patch_async("/api/accounts/:id/toggle", routes_accounts::toggle_account)
        .post_async("/api/accounts/:id/resume", routes_accounts::resume_account)
        // Admin Device & RBAC Management
        .get_async("/api/devices", routes_admin::list_devices)
        .post_async("/api/devices", routes_admin::create_device)
        .post_async("/api/devices/:id/rotate-token", routes_admin::rotate_device_token)
        .patch_async("/api/devices/:id/settings", routes_admin::update_device_settings)
        .post_async("/api/devices/:id/commands", routes_admin::enqueue_command)
        .get_async("/api/admin/users", routes_admin::list_users)
        .post_async("/api/admin/users", routes_admin::create_user)
        .patch_async("/api/admin/users/:id", routes_admin::update_user)
        .patch_async("/api/admin/accounts/:id/owner", routes_admin::assign_account_owner)
        .get_async("/api/admin/audit-logs", routes_admin::list_audit_logs)
        // Android Phone Sync API (X-Device-Token)
        .post_async("/api/device/sync", routes_device::device_sync)
        .post_async("/api/device/accounts/upsert", routes_device::device_upsert_account)
        .run(req, env)
        .await
}
