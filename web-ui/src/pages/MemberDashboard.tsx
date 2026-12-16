import React, { useCallback, useEffect, useRef, useState } from 'react';
import { Eye, EyeOff, Lock, LogOut, RefreshCw } from 'lucide-react';
import { api, type GameAccount, type User } from '../api';
import {
  AccountCard,
  BrandEmblem,
  formatAgo,
  isDeviceOnline,
  StatusBadge,
  ToastViewport,
  type ToastItem,
} from '../components/UiKit';

export function MemberDashboard({
  user,
  onUserUpdated,
  onLogout,
}: {
  user: User;
  onUserUpdated: (u: User) => void;
  onLogout: () => void;
}) {
  const [accounts, setAccounts] = useState<GameAccount[]>([]);
  const [nowMs, setNowMs] = useState(Date.now());
  const [busyId, setBusyId] = useState<string | null>(null);
  const [toasts, setToasts] = useState<ToastItem[]>([]);
  const toastSeq = useRef(0);

  // Self-edit Web account form
  const [username, setUsername] = useState(user.username);
  const [displayName, setDisplayName] = useState(user.display_name);
  const [curPw, setCurPw] = useState('');
  const [newPw, setNewPw] = useState('');
  const [showNewPw, setShowNewPw] = useState(false);
  const [savingProfile, setSavingProfile] = useState(false);

  const dismissToast = useCallback((id: number) => {
    setToasts((cur) => cur.filter((t) => t.id !== id));
  }, []);

  const flash = useCallback((message: string, variant: ToastItem['variant'] = 'info') => {
    const id = ++toastSeq.current;
    setToasts((cur) => [...cur.slice(-3), { id, message, variant }]);
    window.setTimeout(() => {
      setToasts((cur) => cur.filter((t) => t.id !== id));
    }, 4500);
  }, []);

  const load = useCallback(async () => {
    try {
      const res = await api.listAccounts();
      setAccounts(res.accounts);
      setNowMs(Date.now());
    } catch (err) {
      flash(err instanceof Error ? err.message : 'Không tải được dữ liệu.', 'error');
    }
  }, [flash]);

  useEffect(() => {
    load();
    const timer = setInterval(load, 15_000);
    return () => clearInterval(timer);
  }, [load]);

  async function handleToggle(acc: GameAccount, next: boolean) {
    setBusyId(acc.id);
    try {
      const res = await api.toggleAccount(acc.id, next);
      setAccounts((prev) => prev.map((a) => (a.id === acc.id ? res.account : a)));
      flash(
        `${next ? 'Đã bật' : 'Đã tắt'} ${acc.display_name} — điện thoại sẽ tự đồng bộ.`,
        'success'
      );
    } catch (err) {
      flash(err instanceof Error ? err.message : 'Không đổi được trạng thái.', 'error');
    } finally {
      setBusyId(null);
    }
  }

  async function handleResume(acc: GameAccount) {
    setBusyId(acc.id);
    try {
      const res = await api.resumeAccount(acc.id);
      setAccounts((prev) => prev.map((a) => (a.id === acc.id ? res.account : a)));
      flash(`Đã gửi yêu cầu gỡ tạm tắt 4h cho ${acc.display_name}.`, 'success');
    } catch (err) {
      flash(err instanceof Error ? err.message : 'Không gỡ được tạm tắt.', 'error');
    } finally {
      setBusyId(null);
    }
  }

  async function handleSaveProfile(e: React.FormEvent) {
    e.preventDefault();
    setSavingProfile(true);
    try {
      const res = await api.updateMe({
        username,
        display_name: displayName,
        current_password: newPw ? curPw : undefined,
        new_password: newPw || undefined,
      });
      onUserUpdated(res.user);
      setCurPw('');
      setNewPw('');
      flash('Đã cập nhật tài khoản Web thành công.', 'success');
    } catch (err) {
      flash(err instanceof Error ? err.message : 'Cập nhật thất bại.', 'error');
    } finally {
      setSavingProfile(false);
    }
  }

  const primaryDev = accounts[0];
  const online = primaryDev ? isDeviceOnline(primaryDev.device_last_seen_at, nowMs) : false;

  return (
    <div className="min-h-screen bg-[#0B0F17]">
      {/* Top Navbar */}
      <header className="sticky top-0 z-20 border-b border-[#243044] bg-[#131A26]/95 backdrop-blur">
        <div className="mx-auto flex max-w-6xl items-center justify-between px-4 py-3 sm:px-6">
          <div className="flex items-center gap-2.5">
            <BrandEmblem size={34} />
            <span className="text-[17px] font-bold text-[#F1F5F9]">Fbot Bridge Web</span>
            <StatusBadge variant="brand" label="Role: Member" />
          </div>

          <div className="flex items-center gap-3">
            {primaryDev && (
              <div className="hidden sm:block">
                <StatusBadge
                  variant={online ? 'active' : 'disabled'}
                  label={`${primaryDev.device_name}: ${online ? 'Online' : 'Offline'} · ${formatAgo(
                    primaryDev.device_last_seen_at,
                    nowMs
                  )}`}
                />
              </div>
            )}
            <span className="text-[13px] font-medium text-[#F1F5F9]">@{user.username}</span>
            <button
              type="button"
              onClick={onLogout}
              title="Đăng xuất"
              className="cursor-pointer rounded-lg border border-[#243044] bg-[#1A2332] p-2 text-[#94A3B8] hover:text-[#F1F5F9]"
            >
              <LogOut size={15} />
            </button>
          </div>
        </div>
      </header>

      <main
        className={
          accounts.length > 0
            ? 'mx-auto grid max-w-6xl grid-cols-1 gap-6 px-4 py-6 sm:px-6 lg:grid-cols-12'
            : 'mx-auto max-w-xl space-y-4 px-4 py-6 sm:px-6'
        }
      >
        {/* Left: Owned Game Accounts (collapsed into a compact banner when empty) */}
        {accounts.length > 0 ? (
          <section className="space-y-4 lg:col-span-7">
            {primaryDev && (
              <div className="flex items-center justify-between rounded-xl border border-[#243044] bg-[#131A26] px-3.5 py-2.5 sm:hidden">
                <StatusBadge
                  variant={online ? 'active' : 'disabled'}
                  label={`${primaryDev.device_name}: ${online ? 'Online' : 'Offline'}`}
                />
                <span className="text-[11px] text-[#94A3B8]">
                  Sync {formatAgo(primaryDev.device_last_seen_at, nowMs)}
                </span>
              </div>
            )}

            <div className="flex items-center justify-between">
              <h2 className="text-[15px] font-bold text-[#F1F5F9]">
                Tài khoản game của bạn ({accounts.length})
              </h2>
              <button
                type="button"
                onClick={load}
                className="inline-flex cursor-pointer items-center gap-1.5 rounded-lg border border-[#243044] bg-[#131A26] px-2.5 py-1 text-[11.5px] font-medium text-[#94A3B8] hover:text-[#F1F5F9]"
              >
                <RefreshCw size={12} />
                Làm mới
              </button>
            </div>

            <div className="space-y-3">
              {accounts.map((acc) => (
                <AccountCard
                  key={acc.id}
                  account={acc}
                  nowMs={nowMs}
                  busy={busyId === acc.id}
                  onToggle={(next) => handleToggle(acc, next)}
                  onResume={() => handleResume(acc)}
                />
              ))}
            </div>

            <div className="flex items-start gap-2 rounded-xl border border-[#243044] bg-[#131A26] px-3.5 py-3 text-[11.5px] text-[#94A3B8]">
              <Lock size={14} className="mt-0.5 shrink-0 text-[#64748B]" />
              <span>
                Quyền <strong>Member</strong> chỉ xem và bật/tắt các tài khoản game được gán cho bạn.
                Khi bạn tắt trên Web, điện thoại sẽ đồng bộ trong tối đa 60 giây (hoặc ngay trước khi mở game) và dừng tài khoản đó an toàn.
              </span>
            </div>
          </section>
        ) : (
          <div className="flex items-center justify-between gap-3 rounded-xl border border-[#243044] bg-[#131A26] px-4 py-3 text-[12px] text-[#94A3B8]">
            <span>
              Chưa có tài khoản game nào được gán cho <strong>@{user.username}</strong>. Hãy nhờ Admin gán hoặc đồng bộ từ app điện thoại.
            </span>
            <button
              type="button"
              onClick={load}
              className="inline-flex shrink-0 cursor-pointer items-center gap-1 rounded-lg border border-[#243044] bg-[#1A2332] px-2.5 py-1 text-[11.5px] font-medium text-[#94A3B8] hover:text-[#F1F5F9]"
            >
              <RefreshCw size={12} />
              Làm mới
            </button>
          </div>
        )}

        {/* Right: Self-Edit Web Account Profile & Password */}
        <section className={accounts.length > 0 ? 'lg:col-span-5' : ''}>
          <div className="rounded-2xl border border-[#243044] bg-[#131A26] p-5">
            <h2 className="text-[15px] font-bold text-[#F1F5F9]">Tài khoản Web của tôi</h2>
            <p className="mt-0.5 text-[11.5px] text-[#94A3B8]">
              Tự chỉnh sửa username, tên hiển thị & đổi mật khẩu đăng nhập Website
            </p>
            <div className="my-3.5 h-px bg-[#243044]" />

            <form onSubmit={handleSaveProfile} className="space-y-3">
              <div>
                <label className="mb-1 block text-[11.5px] font-semibold text-[#94A3B8]">
                  Username đăng nhập Web
                </label>
                <input
                  type="text"
                  required
                  value={username}
                  onChange={(e) => setUsername(e.target.value)}
                  className="w-full rounded-[10px] border border-[#243044] bg-[#1A2332] px-3 py-2 text-[13px] text-[#F1F5F9] outline-none focus:border-[#38BDF8]"
                />
              </div>

              <div>
                <label className="mb-1 block text-[11.5px] font-semibold text-[#94A3B8]">
                  Tên hiển thị
                </label>
                <input
                  type="text"
                  required
                  value={displayName}
                  onChange={(e) => setDisplayName(e.target.value)}
                  className="w-full rounded-[10px] border border-[#243044] bg-[#1A2332] px-3 py-2 text-[13px] text-[#F1F5F9] outline-none focus:border-[#38BDF8]"
                />
              </div>

              <div>
                <label className="mb-1 block text-[11.5px] font-semibold text-[#94A3B8]">
                  Mật khẩu Web hiện tại (chỉ cần khi đổi mật khẩu)
                </label>
                <input
                  type="password"
                  placeholder="••••••••••"
                  value={curPw}
                  onChange={(e) => setCurPw(e.target.value)}
                  className="w-full rounded-[10px] border border-[#243044] bg-[#1A2332] px-3 py-2 text-[13px] text-[#F1F5F9] placeholder-[#64748B] outline-none focus:border-[#38BDF8]"
                />
              </div>

              <div>
                <label className="mb-1 block text-[11.5px] font-semibold text-[#94A3B8]">
                  Mật khẩu Web mới
                </label>
                <div className="flex items-center rounded-[10px] border border-[#243044] bg-[#1A2332] pr-2 focus-within:border-[#38BDF8]">
                  <input
                    type={showNewPw ? 'text' : 'password'}
                    placeholder="Để trống nếu giữ nguyên"
                    value={newPw}
                    onChange={(e) => setNewPw(e.target.value)}
                    className="w-full bg-transparent px-3 py-2 text-[13px] text-[#F1F5F9] placeholder-[#64748B] outline-none"
                  />
                  <button
                    type="button"
                    onClick={() => setShowNewPw((v) => !v)}
                    className="cursor-pointer p-1 text-[#94A3B8] hover:text-[#F1F5F9]"
                  >
                    {showNewPw ? <Eye size={16} /> : <EyeOff size={16} />}
                  </button>
                </div>
                <p className="mt-1 text-[11px] text-[#64748B]">
                  Mật khẩu Web được hash 1 chiều PBKDF2 trên Cloudflare D1, không ảnh hưởng mật khẩu Garena.
                </p>
              </div>

              <button
                type="submit"
                disabled={savingProfile}
                className="w-full cursor-pointer rounded-xl bg-[#10B981] py-2.5 text-[13px] font-bold text-[#0B0F17] hover:bg-[#34D399] disabled:opacity-60"
              >
                {savingProfile ? 'Đang lưu...' : 'Cập nhật tài khoản Web'}
              </button>
            </form>
          </div>
        </section>
      </main>

      <ToastViewport toasts={toasts} onDismiss={dismissToast} />
    </div>
  );
}
