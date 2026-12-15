export type UserRole = 'admin' | 'member';

export interface User {
  id: string;
  username: string;
  display_name: string;
  role: UserRole;
  active: boolean;
  created_at: number;
}

export interface Device {
  id: string;
  name: string;
  token_hint: string;
  desired_version: number;
  applied_version: number;
  last_seen_at: number;
  service_on: boolean;
  bot_running: boolean;
  active_account: string;
  display_info: string;
  wake_at: number;
  wake_reason: string;
  automation_enabled: boolean;
  auto_sell: boolean;
  skin_enabled: boolean;
  skin_add_favorites: boolean;
  group_window_min: number;
  skin_account: string;
  tg_pending: number;
  tg_failed: number;
  tg_chat_masked: string;
}

export interface GameAccount {
  id: string;
  device_id: string;
  device_name: string;
  device_last_seen_at: number;
  device_service_on: boolean;
  device_bot_running: boolean;
  is_running_now: boolean;
  is_skin_account: boolean;
  skin_enabled: boolean;
  label: string;
  display_name: string;
  owner_user_id: string | null;
  owner_username: string | null;
  owner_role: UserRole | null;
  desired_enabled: boolean;
  actual_enabled: boolean;
  sync_pending: boolean;
  pause_until: number;
  pause_reason: string;
  clear_pause_requested: boolean;
  finishes: Record<string, number>;
  has_local_creds: boolean;
  updated_at: number;
}

export interface AuditLog {
  id: string;
  actor_label: string;
  action: string;
  target: string;
  detail: string;
  created_at: number;
}

async function req<T>(path: string, init?: RequestInit): Promise<T> {
  const res = await fetch(path, {
    credentials: 'include',
    headers: {
      'Content-Type': 'application/json',
      ...(init?.headers ?? {}),
    },
    ...init,
  });
  const data = await res.json().catch(() => ({ ok: false, error: `HTTP ${res.status}` }));
  if (!res.ok || data.ok === false) {
    throw new Error(data.error || `Request failed (${res.status})`);
  }
  return data as T;
}

export const api = {
  bootstrapStatus: () => req<{ ok: true; needs_bootstrap: boolean }>('/api/auth/bootstrap-status'),
  bootstrap: (payload: { username: string; display_name?: string; password: string }) =>
    req<{ ok: true; user: User }>('/api/auth/bootstrap', { method: 'POST', body: JSON.stringify(payload) }),
  login: (username: string, password: string) =>
    req<{ ok: true; user: User }>('/api/auth/login', { method: 'POST', body: JSON.stringify({ username, password }) }),
  logout: () => req<{ ok: true }>('/api/auth/logout', { method: 'POST' }),
  me: () => req<{ ok: true; user: User }>('/api/auth/me'),
  updateMe: (payload: {
    username?: string;
    display_name?: string;
    current_password?: string;
    new_password?: string;
  }) => req<{ ok: true; user: User }>('/api/auth/me', { method: 'PATCH', body: JSON.stringify(payload) }),

  listAccounts: (deviceId?: string) =>
    req<{ ok: true; accounts: GameAccount[] }>(
      deviceId ? `/api/accounts?device_id=${encodeURIComponent(deviceId)}` : '/api/accounts'
    ),
  toggleAccount: (accountId: string, enabled: boolean) =>
    req<{ ok: true; account: GameAccount }>(`/api/accounts/${encodeURIComponent(accountId)}/toggle`, {
      method: 'PATCH',
      body: JSON.stringify({ enabled }),
    }),
  resumeAccount: (accountId: string) =>
    req<{ ok: true; account: GameAccount }>(`/api/accounts/${encodeURIComponent(accountId)}/resume`, {
      method: 'POST',
    }),

  listDevices: () => req<{ ok: true; devices: Device[] }>('/api/devices'),
  createDevice: (name: string) =>
    req<{ ok: true; device: { id: string; name: string; token_hint: string }; device_token: string }>('/api/devices', {
      method: 'POST',
      body: JSON.stringify({ name }),
    }),
  rotateDeviceToken: (deviceId: string) =>
    req<{ ok: true; device_id: string; token_hint: string; device_token: string }>(
      `/api/devices/${encodeURIComponent(deviceId)}/rotate-token`,
      { method: 'POST' }
    ),
  updateDeviceSettings: (
    deviceId: string,
    payload: Partial<
      Pick<
        Device,
        | 'name'
        | 'automation_enabled'
        | 'auto_sell'
        | 'skin_enabled'
        | 'skin_add_favorites'
        | 'group_window_min'
        | 'skin_account'
      >
    >
  ) =>
    req<{ ok: true; device: Device }>(`/api/devices/${encodeURIComponent(deviceId)}/settings`, {
      method: 'PATCH',
      body: JSON.stringify(payload),
    }),
  enqueueCommand: (deviceId: string, command: 'run_all' | 'stop_run' | 'send_report') =>
    req<{ ok: true; command_id: string }>(`/api/devices/${encodeURIComponent(deviceId)}/commands`, {
      method: 'POST',
      body: JSON.stringify({ command }),
    }),

  listUsers: () => req<{ ok: true; users: User[] }>('/api/admin/users'),
  createUser: (payload: { username: string; display_name?: string; password: string; role: UserRole }) =>
    req<{ ok: true; user: User }>('/api/admin/users', { method: 'POST', body: JSON.stringify(payload) }),
  updateUser: (
    userId: string,
    payload: { display_name?: string; role?: UserRole; active?: boolean; new_password?: string }
  ) =>
    req<{ ok: true }>(`/api/admin/users/${encodeURIComponent(userId)}`, {
      method: 'PATCH',
      body: JSON.stringify(payload),
    }),
  assignAccountOwner: (accountId: string, ownerUserId: string | null) =>
    req<{ ok: true }>(`/api/admin/accounts/${encodeURIComponent(accountId)}/owner`, {
      method: 'PATCH',
      body: JSON.stringify({ owner_user_id: ownerUserId }),
    }),
  listAuditLogs: () => req<{ ok: true; logs: AuditLog[] }>('/api/admin/audit-logs'),
};
