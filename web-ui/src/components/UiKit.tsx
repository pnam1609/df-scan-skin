import React from 'react';
import { AlertCircle, CheckCircle2, Clock, Info, Lock, RefreshCw, Shield, User as UserIcon, X } from 'lucide-react';
import type { GameAccount } from '../api';

export interface ToastItem {
  id: number;
  message: string;
  variant: 'info' | 'success' | 'error';
}

const TOAST_STYLES: Record<ToastItem['variant'], string> = {
  info: 'border-[#0EA5E9] bg-[#0C2D42]/95 text-[#38BDF8]',
  success: 'border-[#059669] bg-[#0A2A22]/95 text-[#34D399]',
  error: 'border-[#B91C1C] bg-[#2E1216]/95 text-[#FCA5A5]',
};

export function ToastViewport({
  toasts,
  onDismiss,
}: {
  toasts: ToastItem[];
  onDismiss: (id: number) => void;
}) {
  if (toasts.length === 0) return null;
  return (
    <div
      aria-live="polite"
      className="pointer-events-none fixed right-4 bottom-4 z-50 flex w-[calc(100vw-2rem)] max-w-sm flex-col gap-2 sm:right-5 sm:bottom-5"
    >
      {toasts.map((t) => (
        <div
          key={t.id}
          role="status"
          style={{ animation: 'toastIn 0.18s ease-out' }}
          className={`pointer-events-auto flex items-start gap-2.5 rounded-xl border px-3.5 py-2.5 text-[12.5px] shadow-xl shadow-black/50 backdrop-blur-md ${TOAST_STYLES[t.variant]}`}
        >
          <span className="mt-0.5 shrink-0">
            {t.variant === 'success' ? (
              <CheckCircle2 size={15} />
            ) : t.variant === 'error' ? (
              <AlertCircle size={15} />
            ) : (
              <Info size={15} />
            )}
          </span>
          <span className="flex-1 leading-snug">{t.message}</span>
          <button
            type="button"
            aria-label="Đóng thông báo"
            onClick={() => onDismiss(t.id)}
            className="shrink-0 cursor-pointer opacity-75 transition hover:opacity-100"
          >
            <X size={15} />
          </button>
        </div>
      ))}
    </div>
  );
}

export function BrandEmblem({ size = 34 }: { size?: number }) {
  return (
    <div
      style={{ width: size, height: size }}
      className="flex shrink-0 items-center justify-center rounded-[10px] border border-[#0EA5E9] bg-[#0C2D42] text-[#38BDF8]"
    >
      <Shield size={Math.round(size * 0.54)} strokeWidth={2.1} />
    </div>
  );
}

export type BadgeVariant = 'active' | 'paused' | 'disabled' | 'error' | 'brand';

const BADGE_CLASSES: Record<BadgeVariant, { wrap: string; dot: string }> = {
  active: {
    wrap: 'border-[#059669] bg-[#0A2A22] text-[#34D399]',
    dot: 'bg-[#10B981]',
  },
  paused: {
    wrap: 'border-[#B45309] bg-[#2D200B] text-[#FCD34D]',
    dot: 'bg-[#F59E0B]',
  },
  disabled: {
    wrap: 'border-[#243044] bg-[#1B2330] text-[#64748B]',
    dot: 'bg-[#64748B]',
  },
  error: {
    wrap: 'border-[#B91C1C] bg-[#2E1216] text-[#FCA5A5]',
    dot: 'bg-[#EF4444]',
  },
  brand: {
    wrap: 'border-[#0EA5E9] bg-[#0C2D42] text-[#38BDF8]',
    dot: 'bg-[#38BDF8]',
  },
};

export function StatusBadge({
  variant,
  label,
  dot = true,
}: {
  variant: BadgeVariant;
  label: string;
  dot?: boolean;
}) {
  const cls = BADGE_CLASSES[variant];
  return (
    <span
      className={`inline-flex items-center gap-1.5 rounded-full border px-2.5 py-0.5 text-[11px] font-semibold leading-4 ${cls.wrap}`}
    >
      {dot && <span className={`h-1.5 w-1.5 rounded-full ${cls.dot}`} />}
      {label}
    </span>
  );
}

export function TogglePill({
  state,
  disabled,
  onClick,
  ariaLabel,
}: {
  state: 'on' | 'paused' | 'off';
  disabled?: boolean;
  onClick: () => void;
  ariaLabel?: string;
}) {
  const track =
    state === 'on'
      ? 'bg-[#10B981]'
      : state === 'paused'
        ? 'bg-[#F59E0B]'
        : 'bg-[#334155]';
  const shift = state === 'off' ? 'translate-x-0' : 'translate-x-[20px]';
  return (
    <button
      type="button"
      aria-label={ariaLabel}
      disabled={disabled}
      onClick={onClick}
      className={`relative inline-flex h-6 w-11 shrink-0 cursor-pointer items-center rounded-full p-[3px] transition-colors disabled:cursor-not-allowed disabled:opacity-50 ${track}`}
    >
      <span
        className={`h-[18px] w-[18px] rounded-full bg-white shadow transition-transform ${shift}`}
      />
    </button>
  );
}

export function formatShortTime(epochMs: number, nowMs = Date.now()): string {
  if (!epochMs || epochMs <= 0) return '—';
  const d = new Date(epochMs);
  const n = new Date(nowMs);
  const hh = String(d.getHours()).padStart(2, '0');
  const mm = String(d.getMinutes()).padStart(2, '0');
  const sameDay =
    d.getFullYear() === n.getFullYear() &&
    d.getMonth() === n.getMonth() &&
    d.getDate() === n.getDate();
  if (sameDay) return `${hh}:${mm}`;
  const dd = String(d.getDate()).padStart(2, '0');
  const mo = String(d.getMonth() + 1).padStart(2, '0');
  return `${hh}:${mm} ${dd}/${mo}`;
}

export function formatAgo(epochMs: number, nowMs = Date.now()): string {
  if (!epochMs || epochMs <= 0) return 'Chưa từng sync';
  const sec = Math.max(0, Math.floor((nowMs - epochMs) / 1000));
  if (sec < 60) return `${sec}s trước`;
  const min = Math.floor(sec / 60);
  if (min < 60) return `${min}p trước`;
  const hr = Math.floor(min / 60);
  return `${hr}h trước`;
}

export function isDeviceOnline(lastSeenAt: number, nowMs = Date.now()): boolean {
  return lastSeenAt > 0 && nowMs - lastSeenAt < 3 * 60 * 1000;
}

function monogramOf(label: string): string {
  const clean = label.trim();
  const digits = clean.replace(/\D/g, '');
  if (clean.toLowerCase().startsWith('acc') && digits) return `A${digits.slice(0, 2)}`;
  return clean.slice(0, 2).toUpperCase() || 'AC';
}

const FACILITIES: Array<[string, string]> = [
  ['cyber', 'Cyber'],
  ['workbench', 'Workbench'],
  ['pharmacy', 'Pharmacy'],
  ['armor', 'Giáp'],
];

export function AccountCard({
  account,
  nowMs,
  busy,
  showOwnerRibbon = false,
  onToggle,
  onResume,
  onAssignOwnerClick,
}: {
  account: GameAccount;
  nowMs: number;
  busy?: boolean;
  showOwnerRibbon?: boolean;
  onToggle: (nextEnabled: boolean) => void;
  onResume: () => void;
  onAssignOwnerClick?: () => void;
}) {
  const isPaused =
    account.desired_enabled &&
    account.pause_until > nowMs &&
    !account.clear_pause_requested;
  const isActive = account.desired_enabled && !isPaused;

  const cardSurface = account.desired_enabled
    ? isPaused
      ? 'border-[#B45309] bg-[#131A26]'
      : 'border-[#059669] bg-[#131A26]'
    : 'border-[#243044] bg-[#0F141D]';

  const accentBar = isActive
    ? 'bg-[#10B981]'
    : isPaused
      ? 'bg-[#F59E0B]'
      : 'bg-[#64748B]';

  const avatarStyle = isActive
    ? 'bg-[#0A2A22] text-[#34D399]'
    : isPaused
      ? 'bg-[#2D200B] text-[#FCD34D]'
      : 'bg-[#1B2330] text-[#64748B]';

  const switchState: 'on' | 'paused' | 'off' = isActive
    ? 'on'
    : isPaused
      ? 'paused'
      : 'off';

  const soonestEntry = FACILITIES.map(([k, title]) => ({
    title,
    at: account.finishes[k],
  }))
    .filter((x) => typeof x.at === 'number' && x.at > 0)
    .sort((a, b) => a.at - b.at)[0];

  const pauseReasonLabel = account.pause_reason.toLowerCase().includes('match')
    ? 'Đang chơi trên thiết bị khác'
    : account.pause_reason.toLowerCase().includes('kicked')
      ? 'Bị đá về màn đăng nhập'
      : account.pause_reason || 'Tạm hoãn tự động';

  return (
    <div className="flex flex-col gap-1.5">
      {showOwnerRibbon && (
        <div className="flex items-center justify-between rounded-[10px] border border-[#243044] bg-[#1A2332] px-2.5 py-1.5">
          <button
            type="button"
            onClick={onAssignOwnerClick}
            className="inline-flex cursor-pointer items-center gap-1.5 text-left text-[11px] font-semibold text-[#94A3B8] hover:text-[#F1F5F9]"
          >
            <UserIcon size={13} />
            {account.owner_username ? `Chủ: @${account.owner_username}` : 'Chưa gán chủ sở hữu'}
          </button>
          <StatusBadge
            variant={account.owner_role === 'admin' ? 'active' : account.owner_role === 'member' ? 'brand' : 'disabled'}
            label={account.owner_role === 'admin' ? 'Admin' : account.owner_role === 'member' ? 'Member' : 'Trống'}
          />
        </div>
      )}

      <div className={`rounded-2xl border p-3.5 transition-colors ${cardSurface}`}>
        {/* Header Row */}
        <div className="flex items-center justify-between gap-2.5">
          <div className="flex min-w-0 items-center gap-2.5">
            <span className={`h-9 w-1 shrink-0 rounded-full ${accentBar}`} />
            <div
              className={`flex h-9 w-9 shrink-0 items-center justify-center rounded-[10px] text-[12px] font-bold ${avatarStyle}`}
            >
              {monogramOf(account.label)}
            </div>
            <div className="min-w-0">
              <div
                className={`truncate text-[15px] font-semibold leading-5 ${
                  account.desired_enabled ? 'text-[#F1F5F9]' : 'text-[#94A3B8]'
                }`}
              >
                {account.display_name}
              </div>
              <div className="mt-0.5 flex items-center gap-1 text-[11px] text-[#64748B]">
                <Lock size={10} />
                <span className="truncate">
                  {account.label} · {account.desired_enabled ? 'Pass Garena lưu trên máy' : 'Đã tắt'}
                </span>
              </div>
            </div>
          </div>

          <TogglePill
            state={switchState}
            disabled={busy}
            ariaLabel={`Bật tắt ${account.display_name}`}
            onClick={() => onToggle(!account.desired_enabled)}
          />
        </div>

        {/* Active State Body */}
        {isActive && (
          <>
            <div className="mt-2.5 flex flex-wrap items-center gap-1.5">
              <StatusBadge
                variant="active"
                label={account.is_running_now ? 'Đang chạy' : 'Đang bật'}
              />
              {account.is_skin_account && (
                <StatusBadge
                  variant={account.skin_enabled ? 'brand' : 'disabled'}
                  label={account.skin_enabled ? 'Scan Skin' : 'Scan Skin (tắt)'}
                />
              )}
              {account.sync_pending && (
                <span className="inline-flex items-center gap-1 rounded-full border border-[#0EA5E9]/40 bg-[#0C2D42]/60 px-2 py-0.5 text-[10px] font-medium text-[#38BDF8]">
                  <RefreshCw size={10} className="animate-spin" />
                  Chờ đt sync
                </span>
              )}
            </div>

            <div className="mt-2.5 grid grid-cols-2 gap-2">
              {FACILITIES.map(([key, title]) => {
                const fin = account.finishes[key];
                const hasTimer = typeof fin === 'number' && fin > 0;
                const isReady = hasTimer && fin <= nowMs;
                const val = !hasTimer
                  ? 'Chờ timer'
                  : isReady
                    ? 'ĐÃ XONG'
                    : formatShortTime(fin, nowMs);
                return (
                  <div
                    key={key}
                    className={`rounded-[10px] border px-2.5 py-1.5 ${
                      isReady
                        ? 'border-[#059669] bg-[#0A2A22]'
                        : !hasTimer
                          ? 'border-[#243044] bg-[#0F141D]'
                          : 'border-[#243044] bg-[#1A2332]'
                    }`}
                  >
                    <div className="flex items-center justify-between">
                      <span
                        className={`text-[11px] ${
                          isReady
                            ? 'text-[#F1F5F9]'
                            : !hasTimer
                              ? 'text-[#64748B]'
                              : 'text-[#94A3B8]'
                        }`}
                      >
                        {title}
                      </span>
                      <span
                        className={`h-1.5 w-1.5 rounded-full ${
                          isReady ? 'bg-[#10B981]' : 'bg-[#64748B]'
                        }`}
                      />
                    </div>
                    <div
                      className={`mt-0.5 font-mono text-[12px] font-semibold ${
                        isReady
                          ? 'text-[#34D399]'
                          : !hasTimer
                            ? 'text-[#64748B]'
                            : 'text-[#F1F5F9]'
                      }`}
                    >
                      {val}
                    </div>
                  </div>
                );
              })}
            </div>
          </>
        )}

        {/* Paused 4h State Body */}
        {isPaused && (
          <>
            <div className="mt-2.5 flex items-center justify-between gap-2 rounded-[10px] border border-[#B45309] bg-[#2D200B] px-3 py-2">
              <div className="flex min-w-0 items-center gap-2">
                <Clock size={16} className="shrink-0 text-[#FCD34D]" />
                <div className="min-w-0">
                  <div className="truncate text-[11.5px] font-semibold text-[#FCD34D]">
                    Tạm tắt 4h · Tự bật lại {formatShortTime(account.pause_until, nowMs)}
                  </div>
                  <div className="truncate text-[11px] text-[#94A3B8]">{pauseReasonLabel}</div>
                </div>
              </div>
              <button
                type="button"
                disabled={busy}
                onClick={onResume}
                className="shrink-0 cursor-pointer rounded-lg bg-[#F59E0B] px-2.5 py-1 text-[11px] font-bold text-[#0B0F17] hover:bg-[#FBBF24] disabled:opacity-50"
              >
                Bật lại
              </button>
            </div>
            <div className="mt-2 text-[11px] text-[#64748B]">
              {soonestEntry
                ? `4 lò đang tạm hoãn · Sớm nhất: ${soonestEntry.title} ${
                    soonestEntry.at <= nowMs ? 'ĐÃ XONG' : formatShortTime(soonestEntry.at, nowMs)
                  }`
                : '4 lò đang tạm hoãn · Chưa có timer'}
            </div>
          </>
        )}

        {/* Disabled pending indicator */}
        {!account.desired_enabled && account.sync_pending && (
          <div className="mt-2 inline-flex items-center gap-1 text-[10.5px] text-[#38BDF8]">
            <RefreshCw size={10} className="animate-spin" />
            Đang đồng bộ trạng thái tắt xuống điện thoại...
          </div>
        )}
      </div>
    </div>
  );
}
