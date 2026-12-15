-- Fbot Bridge Cloud Control Panel — Cloudflare D1 (SQLite) Schema
-- Security invariant: Garena game passwords and Telegram bot tokens are NEVER stored here.

PRAGMA foreign_keys = ON;

-- 1. Website login accounts (PBKDF2-SHA256 hashed passwords, completely separate from Garena passwords)
CREATE TABLE IF NOT EXISTS users (
    id TEXT PRIMARY KEY,
    username TEXT NOT NULL UNIQUE COLLATE NOCASE,
    display_name TEXT NOT NULL,
    password_hash TEXT NOT NULL,
    password_salt TEXT NOT NULL,
    role TEXT NOT NULL CHECK (role IN ('admin', 'member')),
    active INTEGER NOT NULL DEFAULT 1,
    failed_attempts INTEGER NOT NULL DEFAULT 0,
    locked_until INTEGER NOT NULL DEFAULT 0,
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL
);

-- 2. Cookie sessions (stored in D1 so Admins can instantly revoke access)
CREATE TABLE IF NOT EXISTS sessions (
    id TEXT PRIMARY KEY,
    user_id TEXT NOT NULL,
    token_hash TEXT NOT NULL UNIQUE,
    expires_at INTEGER NOT NULL,
    created_at INTEGER NOT NULL,
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS idx_sessions_user ON sessions(user_id);
CREATE INDEX IF NOT EXISTS idx_sessions_expires ON sessions(expires_at);

-- 3. Connected Android phones running Fbot Bridge
CREATE TABLE IF NOT EXISTS devices (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    token_hash TEXT NOT NULL UNIQUE,
    token_hint TEXT NOT NULL DEFAULT '',
    desired_version INTEGER NOT NULL DEFAULT 1,
    applied_version INTEGER NOT NULL DEFAULT 0,
    last_seen_at INTEGER NOT NULL DEFAULT 0,
    service_on INTEGER NOT NULL DEFAULT 0,
    bot_running INTEGER NOT NULL DEFAULT 0,
    active_account TEXT NOT NULL DEFAULT '',
    display_info TEXT NOT NULL DEFAULT '',
    wake_at INTEGER NOT NULL DEFAULT 0,
    wake_reason TEXT NOT NULL DEFAULT '',
    automation_enabled INTEGER NOT NULL DEFAULT 1,
    auto_sell INTEGER NOT NULL DEFAULT 0,
    skin_enabled INTEGER NOT NULL DEFAULT 0,
    skin_add_favorites INTEGER NOT NULL DEFAULT 0,
    group_window_min INTEGER NOT NULL DEFAULT 15,
    skin_account TEXT NOT NULL DEFAULT 'acc2',
    tg_pending INTEGER NOT NULL DEFAULT 0,
    tg_failed INTEGER NOT NULL DEFAULT 0,
    tg_chat_masked TEXT NOT NULL DEFAULT '',
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL
);

-- 4. Game accounts synced from Android devices (NO Garena ID/password stored!)
CREATE TABLE IF NOT EXISTS game_accounts (
    id TEXT PRIMARY KEY,
    device_id TEXT NOT NULL,
    label TEXT NOT NULL,
    display_name TEXT NOT NULL,
    owner_user_id TEXT,
    desired_enabled INTEGER NOT NULL DEFAULT 1,
    actual_enabled INTEGER NOT NULL DEFAULT 1,
    pause_until INTEGER NOT NULL DEFAULT 0,
    pause_reason TEXT NOT NULL DEFAULT '',
    clear_pause_requested INTEGER NOT NULL DEFAULT 0,
    finishes_json TEXT NOT NULL DEFAULT '{}',
    has_local_creds INTEGER NOT NULL DEFAULT 1,
    updated_at INTEGER NOT NULL,
    UNIQUE(device_id, label),
    FOREIGN KEY (device_id) REFERENCES devices(id) ON DELETE CASCADE,
    FOREIGN KEY (owner_user_id) REFERENCES users(id) ON DELETE SET NULL
);
CREATE INDEX IF NOT EXISTS idx_game_accounts_owner ON game_accounts(owner_user_id);
CREATE INDEX IF NOT EXISTS idx_game_accounts_device ON game_accounts(device_id);

-- 5. Queued remote commands from Admin Web UI -> Android phone
CREATE TABLE IF NOT EXISTS device_commands (
    id TEXT PRIMARY KEY,
    device_id TEXT NOT NULL,
    command TEXT NOT NULL CHECK (command IN ('run_all', 'stop_run', 'send_report')),
    payload_json TEXT NOT NULL DEFAULT '{}',
    status TEXT NOT NULL DEFAULT 'pending' CHECK (status IN ('pending', 'acked', 'done', 'failed')),
    requested_by TEXT,
    created_at INTEGER NOT NULL,
    acked_at INTEGER NOT NULL DEFAULT 0,
    FOREIGN KEY (device_id) REFERENCES devices(id) ON DELETE CASCADE,
    FOREIGN KEY (requested_by) REFERENCES users(id) ON DELETE SET NULL
);
CREATE INDEX IF NOT EXISTS idx_device_commands_pending ON device_commands(device_id, status);

-- 6. Audit logs for accountability across multi-user toggles & role changes
CREATE TABLE IF NOT EXISTS audit_logs (
    id TEXT PRIMARY KEY,
    actor_label TEXT NOT NULL,
    action TEXT NOT NULL,
    target TEXT NOT NULL,
    detail TEXT NOT NULL DEFAULT '',
    created_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_audit_logs_created ON audit_logs(created_at DESC);
