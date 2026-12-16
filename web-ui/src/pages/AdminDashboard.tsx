import React, { useCallback, useEffect, useRef, useState } from 'react';
import {
  Copy,
  Home,
  KeyRound,
  Lock,
  LogOut,
  Play,
  Plus,
  RefreshCw,
  Square,
  Users,
  X,
} from 'lucide-react';
import {
  api,
  type AuditLog,
  type Device,
  type GameAccount,
  type User,
  type UserRole,
} from '../api';
import {
  AccountCard,
  BrandEmblem,
  formatAgo,
  formatShortTime,
  isDeviceOnline,
  StatusBadge,
  ToastViewport,
  TogglePill,
  type ToastItem,
} from '../components/UiKit';

type AdminTab = 'dashboard' | 'users';
type AccFilter = 'all' | 'active' | 'paused' | 'disabled';

export function AdminDashboard({
  user,
  onLogout,
}: {
  user: User;
  onLogout: () => void;
}) {
  const [tab, setTab] = useState<AdminTab>('dashboard');
  const [devices, setDevices] = useState<Device[]>([]);
  const [selectedDevId, setSelectedDevId] = useState<string>('');
  const [accounts, setAccounts] = useState<GameAccount[]>([]);
  const [users, setUsers] = useState<User[]>([]);
  const [logs, setLogs] = useState<AuditLog[]>([]);
  const [filter, setFilter] = useState<AccFilter>('all');
  const [nowMs, setNowMs] = useState(Date.now());
  const [busyKey, setBusyKey] = useState<string | null>(null);
  const [toasts, setToasts] = useState<ToastItem[]>([]);
  const toastSeq = useRef(0);

  // Modals
  const [newTokenModal, setNewTokenModal] = useState<{ title: string; deviceId: string; token: string } | null>(null);
  const [showAddDevice, setShowAddDevice] = useState(false);
  const [newDevName, setNewDevName] = useState('');
  const [showCreateUser, setShowCreateUser] = useState(false);
  const [newUserForm, setNewUserForm] = useState<{
    username: string;
    display_name: string;
    password: string;
    role: UserRole;
  }>({ username: '', display_name: '', password: '', role: 'member' });
  const [editingUser, setEditingUser] = useState<User | null>(null);
  const [editUserRole, setEditUserRole] = useState<UserRole>('member');
  const [editUserActive, setEditUserActive] = useState(true);
  const [editUserPw, setEditUserPw] = useState('');
  const [assigningAcc, setAssigningAcc] = useState<GameAccount | null>(null);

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

  const loadAll = useCallback(async () => {
    try {
      const [devRes, accRes, usrRes, logRes] = await Promise.all([
        api.listDevices(),
        api.listAccounts(),
        api.listUsers(),
        api.listAuditLogs(),
      ]);
      setDevices(devRes.devices);
      setAccounts(accRes.accounts);
      setUsers(usrRes.users);
      setLogs(logRes.logs);
      setNowMs(Date.now());
      setSelectedDevId((cur) => {
        if (cur && devRes.devices.some((d) => d.id === cur)) return cur;
        return devRes.devices[0]?.id ?? '';
      });
    } catch (err) {
      flash(err instanceof Error ? err.message : 'Lỗi tải dữ liệu.', 'error');
    }
  }, [flash]);

  useEffect(() => {
    loadAll();
    const t = setInterval(loadAll, 15_000);
    return () => clearInterval(t);
  }, [loadAll]);

  const currentDevice = devices.find((d) => d.id === selectedDevId) ?? devices[0] ?? null;
  const devAccounts = currentDevice
    ? accounts.filter((a) => a.device_id === currentDevice.id)
    : accounts;

  const activeList = devAccounts.filter(
    (a) => a.desired_enabled && !(a.pause_until > nowMs && !a.clear_pause_requested)
  );
  const pausedList = devAccounts.filter(
    (a) => a.desired_enabled && a.pause_until > nowMs && !a.clear_pause_requested
  );
  const disabledList = devAccounts.filter((a) => !a.desired_enabled);

  const visibleAccounts =
    filter === 'all'
      ? devAccounts
      : filter === 'active'
        ? activeList
        : filter === 'paused'
          ? pausedList
          : disabledList;

  async function toggleAcc(acc: GameAccount, next: boolean) {
    setBusyKey(acc.id);
    try {
      const res = await api.toggleAccount(acc.id, next);
      if (res.account) {
        setAccounts((prev) => prev.map((a) => (a.id === acc.id ? res.account : a)));
      }
      await loadAll();
      flash(
        `${next ? 'Đã bật' : 'Đã tắt'} ${acc.display_name} — điện thoại sẽ tự đồng bộ.`,
        'success'
      );
    } catch (err) {
      flash(err instanceof Error ? err.message : 'Thao tác thất bại.', 'error');
    } finally {
      setBusyKey(null);
    }
  }

  async function resumeAcc(acc: GameAccount) {
    setBusyKey(acc.id);
    try {
      await api.resumeAccount(acc.id);
      await loadAll();
      flash(`Đã gửi yêu cầu gỡ tạm tắt 4h cho ${acc.display_name}.`, 'success');
    } catch (err) {
      flash(err instanceof Error ? err.message : 'Không gỡ được tạm tắt.', 'error');
    } finally {
      setBusyKey(null);
    }
  }

  async function updateSettings(patch: Parameters<typeof api.updateDeviceSettings>[1]) {
    if (!currentDevice) return;
    setBusyKey('settings');
    try {
      await api.updateDeviceSettings(currentDevice.id, patch);
      await loadAll();
      flash('Đã lưu cấu hình — điện thoại sẽ tự động áp dụng.', 'success');
    } catch (err) {
      flash(err instanceof Error ? err.message : 'Không lưu được cấu hình.', 'error');
    } finally {
      setBusyKey(null);
    }
  }

  async function sendCmd(cmd: 'run_all' | 'stop_run') {
    if (!currentDevice) return;
    setBusyKey(cmd);
    try {
      await api.enqueueCommand(currentDevice.id, cmd);
      await loadAll();
      flash(
        cmd === 'run_all'
          ? 'Đã gửi lệnh Chạy ngay tới thiết bị.'
          : 'Đã gửi lệnh Dừng & tắt tự động.',
        'success'
      );
    } catch (err) {
      flash(err instanceof Error ? err.message : 'Gửi lệnh thất bại.', 'error');
    } finally {
      setBusyKey(null);
    }
  }

  async function handleCreateDevice(e: React.FormEvent) {
    e.preventDefault();
    if (!newDevName.trim()) return;
    try {
      const res = await api.createDevice(newDevName.trim());
      setShowAddDevice(false);
      setNewDevName('');
      setNewTokenModal({
        title: `Token kết nối cho ${res.device.name}`,
        deviceId: res.device.id,
        token: res.device_token,
      });
      await loadAll();
    } catch (err) {
      flash(err instanceof Error ? err.message : 'Tạo thiết bị thất bại.', 'error');
    }
  }

  async function handleRotateToken() {
    if (!currentDevice) return;
    try {
      const res = await api.rotateDeviceToken(currentDevice.id);
      setNewTokenModal({
        title: `Token mới cho ${currentDevice.name}`,
        deviceId: currentDevice.id,
        token: res.device_token,
      });
      await loadAll();
    } catch (err) {
      flash(err instanceof Error ? err.message : 'Tạo lại token thất bại.', 'error');
    }
  }

  async function handleCreateUser(e: React.FormEvent) {
    e.preventDefault();
    try {
      await api.createUser(newUserForm);
      setShowCreateUser(false);
      setNewUserForm({ username: '', display_name: '', password: '', role: 'member' });
      await loadAll();
      flash('Đã tạo User Web thành công.', 'success');
    } catch (err) {
      flash(err instanceof Error ? err.message : 'Tạo user thất bại.', 'error');
    }
  }

  async function handleUpdateUser(e: React.FormEvent) {
    e.preventDefault();
    if (!editingUser) return;
    try {
      await api.updateUser(editingUser.id, {
        role: editUserRole,
        active: editUserActive,
        new_password: editUserPw || undefined,
      });
      setEditingUser(null);
      setEditUserPw('');
      await loadAll();
      flash('Đã cập nhật quyền / mật khẩu User.', 'success');
    } catch (err) {
      flash(err instanceof Error ? err.message : 'Cập nhật user thất bại.', 'error');
    }
  }

  async function handleAssignOwner(ownerId: string | null) {
    if (!assigningAcc) return;
    try {
      await api.assignAccountOwner(assigningAcc.id, ownerId);
      setAssigningAcc(null);
      await loadAll();
      flash('Đã cập nhật chủ sở hữu tài khoản.', 'success');
    } catch (err) {
      flash(err instanceof Error ? err.message : 'Gán quyền thất bại.', 'error');
    }
  }

  return (
    <div className="flex min-h-screen flex-col bg-[#0B0F17] lg:flex-row">
      {/* Left Sidebar (Desktop) / Top Bar (Mobile) */}
      <aside className="w-full shrink-0 border-b border-[#243044] bg-[#131A26] p-4 lg:flex lg:w-[244px] lg:flex-col lg:border-r lg:border-b-0">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2.5">
            <BrandEmblem size={34} />
            <div>
              <div className="text-[15px] font-bold text-[#F1F5F9]">Fbot Bridge</div>
              <div className="mt-0.5">
                <StatusBadge variant="active" label="Role: Admin" />
              </div>
            </div>
          </div>
          <button
            type="button"
            onClick={onLogout}
            className="cursor-pointer rounded-lg border border-[#243044] bg-[#1A2332] p-2 text-[#94A3B8] hover:text-[#F1F5F9] lg:hidden"
          >
            <LogOut size={15} />
          </button>
        </div>

        <div className="my-3.5 h-px bg-[#243044]" />

        {/* Navigation */}
        <nav className="flex gap-2 lg:flex-col">
          <button
            type="button"
            onClick={() => setTab('dashboard')}
            className={`flex flex-1 cursor-pointer items-center gap-2.5 rounded-[10px] border px-3 py-2 text-[12.5px] font-semibold transition lg:flex-none ${
              tab === 'dashboard'
                ? 'border-[#0EA5E9] bg-[#0C2D42] text-[#38BDF8]'
                : 'border-transparent text-[#94A3B8] hover:bg-[#1A2332]'
            }`}
          >
            <Home size={16} />
            Tổng quan
          </button>
          <button
            type="button"
            onClick={() => setTab('users')}
            className={`flex flex-1 cursor-pointer items-center gap-2.5 rounded-[10px] border px-3 py-2 text-[12.5px] font-semibold transition lg:flex-none ${
              tab === 'users'
                ? 'border-[#0EA5E9] bg-[#0C2D42] text-[#38BDF8]'
                : 'border-transparent text-[#94A3B8] hover:bg-[#1A2332]'
            }`}
          >
            <Users size={16} />
            Cài đặt & Phân quyền
          </button>
        </nav>

        <div className="my-3.5 h-px bg-[#243044]" />

        {/* Devices Switcher */}
        <div className="flex items-center justify-between">
          <span className="text-[11px] font-bold tracking-wide text-[#64748B]">
            THIẾT BỊ ({devices.length})
          </span>
          <button
            type="button"
            onClick={() => setShowAddDevice(true)}
            className="inline-flex cursor-pointer items-center gap-1 rounded-full border border-[#0EA5E9] bg-[#0C2D42] px-2 py-0.5 text-[10.5px] font-semibold text-[#38BDF8]"
          >
            <Plus size={11} />
            Thêm
          </button>
        </div>

        <div className="mt-2 flex gap-2 overflow-x-auto lg:flex-col">
          {devices.length === 0 ? (
            <div className="rounded-xl border border-dashed border-[#334155] p-3 text-[11.5px] text-[#64748B]">
              Chưa có thiết bị. Bấm <strong>+ Thêm</strong> để tạo Device Token cho điện thoại.
            </div>
          ) : (
            devices.map((d) => {
              const sel = currentDevice?.id === d.id;
              const online = isDeviceOnline(d.last_seen_at, nowMs);
              const cnt = accounts.filter((a) => a.device_id === d.id).length;
              return (
                <button
                  key={d.id}
                  type="button"
                  onClick={() => setSelectedDevId(d.id)}
                  className={`flex shrink-0 cursor-pointer items-center gap-2 rounded-[10px] border px-2.5 py-2 text-left transition lg:w-full ${
                    sel
                      ? 'border-[#059669] bg-[#1A2332]'
                      : 'border-[#243044] bg-[#131A26] hover:bg-[#1A2332]'
                  }`}
                >
                  <span
                    className={`h-2 w-2 shrink-0 rounded-full ${
                      online ? 'bg-[#10B981]' : 'bg-[#64748B]'
                    }`}
                  />
                  <div className="min-w-0">
                    <div className="truncate text-[12px] font-semibold text-[#F1F5F9]">{d.name}</div>
                    <div className="truncate text-[10.5px] text-[#64748B]">
                      {cnt} acc · {online ? 'Online' : formatAgo(d.last_seen_at, nowMs)}
                    </div>
                  </div>
                </button>
              );
            })
          )}
        </div>

        <div className="mt-auto hidden pt-6 lg:block">
          <div className="flex items-center justify-between rounded-[10px] bg-[#1A2332] px-3 py-2">
            <span className="text-[12px] font-semibold text-[#F1F5F9]">@{user.username}</span>
            <button
              type="button"
              onClick={onLogout}
              title="Đăng xuất"
              className="cursor-pointer text-[#94A3B8] hover:text-[#F1F5F9]"
            >
              <LogOut size={15} />
            </button>
          </div>
        </div>
      </aside>

      {/* Main Workspace */}
      <main className="flex-1 p-4 sm:p-6">
        {tab === 'dashboard' ? (
          <div className="space-y-5">
            {/* Header Row */}
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div>
                <h1 className="text-[20px] font-bold text-[#F1F5F9]">
                  {currentDevice ? `Tổng quan · ${currentDevice.name}` : 'Tổng quan hệ thống'}
                </h1>
                <p className="text-[12px] text-[#94A3B8]">
                  {currentDevice
                    ? `${currentDevice.display_info || 'Android'} · Đồng bộ ${formatAgo(
                        currentDevice.last_seen_at,
                        nowMs
                      )} · Bot: ${currentDevice.bot_running ? 'ĐANG CHẠY' : 'Chờ'}`
                    : 'Thêm điện thoại đầu tiên để bắt đầu đồng bộ'}
                </p>
              </div>

              {currentDevice && (
                <div className="flex flex-wrap items-center gap-2.5">
                  <StatusBadge
                    variant={currentDevice.service_on ? 'active' : 'error'}
                    label={currentDevice.service_on ? 'Service: ON' : 'Service: OFF'}
                  />
                  <button
                    type="button"
                    onClick={loadAll}
                    className="cursor-pointer rounded-xl border border-[#243044] bg-[#131A26] p-2.5 text-[#94A3B8] hover:text-[#F1F5F9]"
                    title="Làm mới"
                  >
                    <RefreshCw size={15} />
                  </button>
                  <button
                    type="button"
                    disabled={busyKey === 'run_all'}
                    onClick={() => sendCmd('run_all')}
                    className="inline-flex cursor-pointer items-center gap-1.5 rounded-xl bg-[#10B981] px-4 py-2 text-[13px] font-bold text-[#0B0F17] hover:bg-[#34D399] disabled:opacity-50"
                  >
                    <Play size={14} fill="currentColor" />
                    Chạy ngay
                  </button>
                  <button
                    type="button"
                    disabled={busyKey === 'stop_run'}
                    onClick={() => sendCmd('stop_run')}
                    className="inline-flex cursor-pointer items-center gap-1.5 rounded-xl border border-[#B91C1C] bg-[#2E1216] px-4 py-2 text-[13px] font-bold text-[#FCA5A5] hover:bg-[#3F171D] disabled:opacity-50"
                  >
                    <Square size={13} fill="currentColor" />
                    Dừng
                  </button>
                </div>
              )}
            </div>

            {/* 4 KPI Cards */}
            {currentDevice && (
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
                <div className="rounded-xl border border-[#243044] bg-[#131A26] p-3.5">
                  <div className="flex items-center justify-between">
                    <span className="text-[11.5px] text-[#94A3B8]">Tự động đúc đồ</span>
                    <TogglePill
                      state={currentDevice.automation_enabled ? 'on' : 'off'}
                      disabled={busyKey === 'settings'}
                      onClick={() =>
                        updateSettings({ automation_enabled: !currentDevice.automation_enabled })
                      }
                    />
                  </div>
                  <div
                    className={`mt-1.5 text-[15px] font-bold ${
                      currentDevice.automation_enabled ? 'text-[#34D399]' : 'text-[#94A3B8]'
                    }`}
                  >
                    {currentDevice.automation_enabled ? 'ĐANG BẬT' : 'ĐANG TẮT'}
                  </div>
                  <div className="mt-0.5 text-[11px] text-[#64748B]">
                    {currentDevice.wake_at > 0
                      ? `Hẹn giờ: ${formatShortTime(currentDevice.wake_at, nowMs)} (${
                          currentDevice.wake_reason || 'auto'
                        })`
                      : 'Chưa đặt báo thức'}
                  </div>
                </div>

                <div className="rounded-xl border border-[#243044] bg-[#131A26] p-3.5">
                  <span className="text-[11.5px] text-[#94A3B8]">Trạng thái tài khoản</span>
                  <div className="mt-1.5 text-[15px] font-bold text-[#F1F5F9]">
                    {activeList.length} Bật · {pausedList.length} Tạm 4h
                  </div>
                  <div className="mt-0.5 text-[11px] text-[#64748B]">
                    Tổng {devAccounts.length} tài khoản ({disabledList.length} đã tắt)
                  </div>
                </div>

                <div className="rounded-xl border border-[#243044] bg-[#131A26] p-3.5">
                  <div className="flex items-center justify-between">
                    <span className="text-[11.5px] text-[#94A3B8]">Scan Skin & Báo cáo 21h</span>
                    <TogglePill
                      state={currentDevice.skin_enabled ? 'on' : 'off'}
                      disabled={busyKey === 'settings'}
                      onClick={() => updateSettings({ skin_enabled: !currentDevice.skin_enabled })}
                    />
                  </div>
                  <div
                    className={`mt-1.5 text-[15px] font-bold ${
                      currentDevice.skin_enabled ? 'text-[#38BDF8]' : 'text-[#94A3B8]'
                    }`}
                  >
                    {currentDevice.skin_enabled ? 'ĐANG BẬT' : 'ĐANG TẮT'}
                  </div>
                  <div className="mt-0.5 text-[11px] text-[#64748B]">
                    Acc chỉ định: {currentDevice.skin_account || 'acc2'}
                  </div>
                </div>

                <div className="rounded-xl border border-[#243044] bg-[#131A26] p-3.5">
                  <span className="text-[11.5px] text-[#94A3B8]">Telegram & Hàng đợi</span>
                  <div
                    className={`mt-1.5 text-[15px] font-bold ${
                      currentDevice.tg_failed > 0
                        ? 'text-[#FCA5A5]'
                        : currentDevice.tg_pending > 0
                          ? 'text-[#FCD34D]'
                          : 'text-[#34D399]'
                    }`}
                  >
                    {currentDevice.tg_pending} chờ · {currentDevice.tg_failed} lỗi
                  </div>
                  <div className="mt-0.5 text-[11px] text-[#64748B]">
                    {currentDevice.tg_chat_masked
                      ? `Group ${currentDevice.tg_chat_masked}`
                      : 'Chưa cấu hình trên máy'}
                  </div>
                </div>
              </div>
            )}

            {/* Accounts Section */}
            {devAccounts.length === 0 ? (
              <div className="rounded-2xl border border-[#243044] bg-[#131A26] p-8 text-center">
                <div className="mx-auto max-w-md space-y-3">
                  <h2 className="text-[15px] font-bold text-[#F1F5F9]">
                    {devices.length === 0
                      ? 'Chưa kết nối thiết bị Android nào'
                      : 'Thiết bị chưa đồng bộ tài khoản game nào'}
                  </h2>
                  <p className="text-[12.5px] text-[#94A3B8]">
                    {devices.length === 0
                      ? 'Tạo thiết bị đầu tiên để lấy Device Token, sau đó dán vào app Fbot Bridge (Cài đặt → Đồng bộ Website) để đồng bộ tài khoản và timer 4 lò.'
                      : 'Mở app Fbot Bridge trên điện thoại, vào Cài đặt → Đồng bộ Website (Cloud), dán URL + Device Token rồi bấm Lưu & Sync ngay.'}
                  </p>
                  {devices.length === 0 && (
                    <button
                      type="button"
                      onClick={() => setShowAddDevice(true)}
                      className="inline-flex cursor-pointer items-center gap-1.5 rounded-xl bg-[#10B981] px-4 py-2 text-[13px] font-bold text-[#0B0F17] hover:bg-[#34D399]"
                    >
                      <Plus size={15} />
                      Thêm thiết bị đầu tiên
                    </button>
                  )}
                </div>
              </div>
            ) : (
              <>
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="flex flex-wrap items-center gap-2">
                    <h2 className="text-[15px] font-bold text-[#F1F5F9]">
                      Tất cả tài khoản ({devAccounts.length})
                    </h2>
                    {(
                      [
                        ['all', `Tất cả (${devAccounts.length})`],
                        ['active', `Bật (${activeList.length})`],
                        ['paused', `Tạm 4h (${pausedList.length})`],
                        ['disabled', `Tắt (${disabledList.length})`],
                      ] as Array<[AccFilter, string]>
                    ).map(([k, lbl]) => (
                      <button
                        key={k}
                        type="button"
                        onClick={() => setFilter(k)}
                        className={`cursor-pointer rounded-full border px-3 py-1 text-[11.5px] font-semibold transition ${
                          filter === k
                            ? 'border-[#0EA5E9] bg-[#0C2D42] text-[#38BDF8]'
                            : 'border-[#243044] bg-[#131A26] text-[#94A3B8] hover:text-[#F1F5F9]'
                        }`}
                      >
                        {lbl}
                      </button>
                    ))}
                  </div>
                  <span className="inline-flex items-center gap-1 text-[11.5px] text-[#64748B]">
                    <Lock size={12} />
                    Thêm/sửa mật khẩu Garena trực tiếp trên app điện thoại
                  </span>
                </div>

                {visibleAccounts.length === 0 ? (
                  <div className="rounded-2xl border border-[#243044] bg-[#131A26] p-8 text-center text-[13px] text-[#94A3B8]">
                    Không có tài khoản nào trong bộ lọc này.
                  </div>
                ) : (
                  <div className="grid grid-cols-1 gap-4 md:grid-cols-2 xl:grid-cols-3">
                    {visibleAccounts.map((acc) => (
                      <AccountCard
                        key={acc.id}
                        account={acc}
                        nowMs={nowMs}
                        busy={busyKey === acc.id}
                        showOwnerRibbon
                        onToggle={(next) => toggleAcc(acc, next)}
                        onResume={() => resumeAcc(acc)}
                        onAssignOwnerClick={() => setAssigningAcc(acc)}
                      />
                    ))}
                  </div>
                )}
              </>
            )}

            {/* Sync Footer */}
            {currentDevice && (
              <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-[#243044] bg-[#131A26] px-4 py-2.5 text-[11.5px]">
                <span className="text-[#94A3B8]">
                  Mọi thao tác gạt bật/tắt trên Web được đồng bộ xuống điện thoại trong tối đa 60s hoặc ngay trước mỗi lượt báo thức mở game.
                </span>
                <span className="font-mono text-[#34D399]">
                  desired_version: v{currentDevice.desired_version} · applied: v{currentDevice.applied_version}
                </span>
              </div>
            )}
          </div>
        ) : (
          /* TAB 2: ADMIN SETTINGS & RBAC (Web 04) */
          <div className="space-y-5">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div>
                <h1 className="text-[20px] font-bold text-[#F1F5F9]">Cài đặt thiết bị & Phân quyền User</h1>
                <p className="text-[12px] text-[#94A3B8]">
                  Quản lý cấu hình toàn cục và quyền truy cập từng tài khoản Web
                </p>
              </div>
              <div className="flex flex-wrap items-center gap-2.5">
                {!currentDevice && (
                  <button
                    type="button"
                    onClick={() => setShowAddDevice(true)}
                    className="inline-flex cursor-pointer items-center gap-1.5 rounded-xl border border-[#0EA5E9] bg-[#0C2D42] px-4 py-2 text-[13px] font-bold text-[#38BDF8] hover:bg-[#103953]"
                  >
                    <Plus size={15} />
                    Thêm thiết bị
                  </button>
                )}
                <button
                  type="button"
                  onClick={() => setShowCreateUser(true)}
                  className="inline-flex cursor-pointer items-center gap-1.5 rounded-xl bg-[#10B981] px-4 py-2 text-[13px] font-bold text-[#0B0F17] hover:bg-[#34D399]"
                >
                  <Plus size={15} />
                  Tạo User Web
                </button>
              </div>
            </div>

            <div className={currentDevice ? 'grid grid-cols-1 gap-5 xl:grid-cols-12' : 'space-y-4'}>
              {/* Left: Device Config + Token (hidden completely when no device exists) */}
              {currentDevice && (
                <div className="space-y-4 xl:col-span-5">
                  <div className="rounded-2xl border border-[#243044] bg-[#131A26] p-4 space-y-3">
                    <h2 className="text-[15px] font-bold text-[#F1F5F9]">
                      Cấu hình thiết bị · {currentDevice.name}
                    </h2>

                    <SettingSwitchRow
                      title="Tự động đúc đồ"
                      sub="Đánh thức theo lịch nhóm lò"
                      on={currentDevice.automation_enabled}
                      onToggle={() =>
                        updateSettings({ automation_enabled: !currentDevice.automation_enabled })
                      }
                    />
                    <div className="h-px bg-[#243044]" />
                    <SettingSwitchRow
                      title="Auto bán giáp"
                      sub="Tự bấm LIST sau khi nhận giáp"
                      on={currentDevice.auto_sell}
                      onToggle={() => updateSettings({ auto_sell: !currentDevice.auto_sell })}
                    />
                    <div className="h-px bg-[#243044]" />
                    <SettingSwitchRow
                      title="Scan skin & Báo cáo 21:00"
                      sub={`Tài khoản: ${currentDevice.skin_account} · Tắt luôn báo cáo ngày`}
                      on={currentDevice.skin_enabled}
                      onToggle={() => updateSettings({ skin_enabled: !currentDevice.skin_enabled })}
                    />
                    <div className="h-px bg-[#243044]" />
                    <SettingSwitchRow
                      title="Tự thêm skin yêu thích"
                      sub={
                        currentDevice.skin_enabled
                          ? 'Tự đánh dấu yêu thích các skin khớp ngưỡng'
                          : 'Đang tắt theo công tắc Scan skin'
                      }
                      on={currentDevice.skin_enabled && currentDevice.skin_add_favorites}
                      muted={!currentDevice.skin_enabled}
                      onToggle={() => {
                        if (!currentDevice.skin_enabled) return;
                        updateSettings({ skin_add_favorites: !currentDevice.skin_add_favorites });
                      }}
                    />
                    <div className="h-px bg-[#243044]" />
                    <div className="flex items-center justify-between gap-2">
                      <div>
                        <div className="text-[13px] font-semibold text-[#F1F5F9]">Gom lò thông minh</div>
                        <div className="text-[11px] text-[#94A3B8]">
                          Nhận + đúc các lò gần nhau trong 1 lượt
                        </div>
                      </div>
                      <select
                        value={currentDevice.group_window_min}
                        onChange={(e) =>
                          updateSettings({ group_window_min: Number(e.target.value) })
                        }
                        className="rounded-lg border border-[#243044] bg-[#1A2332] px-2.5 py-1 text-[12px] font-semibold text-[#F1F5F9] outline-none"
                      >
                        {[5, 10, 15, 20, 30, 45, 60].map((m) => (
                          <option key={m} value={m}>
                            {m} phút
                          </option>
                        ))}
                      </select>
                    </div>
                  </div>

                  <div className="rounded-2xl border border-[#243044] bg-[#131A26] p-4 space-y-2">
                    <div className="flex items-center justify-between">
                      <h3 className="text-[14px] font-bold text-[#F1F5F9]">
                        Kết nối API điện thoại (X-Device-Token)
                      </h3>
                      <button
                        type="button"
                        onClick={handleRotateToken}
                        className="inline-flex cursor-pointer items-center gap-1 rounded-lg border border-[#334155] bg-[#1A2332] px-2.5 py-1 text-[11px] font-semibold text-[#F1F5F9] hover:border-[#38BDF8]"
                      >
                        <KeyRound size={12} />
                        Tạo lại token
                      </button>
                    </div>
                    <div className="font-mono text-[12px] text-[#38BDF8]">
                      Device ID: {currentDevice.id} · Token: {currentDevice.token_hint}
                    </div>
                    <p className="text-[11px] text-[#64748B]">
                      Nhập URL website này cùng Device Token vào tab Cài đặt → Đồng bộ Website trên app Android (hoặc dùng <code>scripts/Sync-Cloud.ps1</code>).
                    </p>
                  </div>
                </div>
              )}

              {/* Right: Users Table + Audit Logs (expands full width when no device exists) */}
              <div className={currentDevice ? 'space-y-4 xl:col-span-7' : 'space-y-4'}>
                <div className="rounded-2xl border border-[#243044] bg-[#131A26] p-4 space-y-2.5">
                  <div className="flex items-center justify-between">
                    <h2 className="text-[15px] font-bold text-[#F1F5F9]">
                      Danh sách User Web & Phân quyền ({users.length})
                    </h2>
                    <span className="text-[11px] text-[#64748B]">
                      Đồng bộ tự động khi thêm acc trên app đt
                    </span>
                  </div>
                  <div className="h-px bg-[#243044]" />

                  <div className="space-y-2">
                    {users.map((u) => {
                      const owned = accounts.filter((a) => a.owner_user_id === u.id);
                      const scopeText =
                        u.role === 'admin'
                          ? `Toàn quyền (${devices.length} thiết bị · ${accounts.length} acc)`
                          : owned.length > 0
                            ? `Chỉ điều khiển: ${owned
                                .map((a) => `${a.label} · ${a.display_name}`)
                                .join(', ')}`
                            : 'Chưa gán tài khoản game nào';
                      return (
                        <div
                          key={u.id}
                          className="flex flex-wrap items-center justify-between gap-2 rounded-[10px] border border-[#243044] bg-[#1A2332] px-3 py-2.5"
                        >
                          <div>
                            <div className="flex items-center gap-2 text-[13px] font-semibold text-[#F1F5F9]">
                              <span>@{u.username}</span>
                              {!u.active && <StatusBadge variant="error" label="Đã khóa" />}
                            </div>
                            <div className="text-[11px] text-[#94A3B8]">{scopeText}</div>
                          </div>
                          <div className="flex items-center gap-2">
                            <StatusBadge
                              variant={u.role === 'admin' ? 'active' : 'brand'}
                              label={u.role === 'admin' ? 'Admin' : 'Member'}
                            />
                            <button
                              type="button"
                              onClick={() => {
                                setEditingUser(u);
                                setEditUserRole(u.role);
                                setEditUserActive(u.active);
                                setEditUserPw('');
                              }}
                              className="cursor-pointer rounded-lg border border-[#334155] bg-[#131A26] px-2.5 py-1 text-[11px] font-semibold text-[#F1F5F9] hover:border-[#38BDF8]"
                            >
                              Sửa quyền / Pass
                            </button>
                          </div>
                        </div>
                      );
                    })}
                  </div>
                </div>

                {/* Audit Logs */}
                <div className="rounded-2xl border border-[#243044] bg-[#131A26] p-4 space-y-2">
                  <h2 className="text-[15px] font-bold text-[#F1F5F9]">
                    Nhật ký thao tác (Audit Log)
                  </h2>
                  <div className="h-px bg-[#243044]" />
                  {logs.length === 0 ? (
                    <div className="py-3 text-[12px] text-[#64748B]">Chưa có nhật ký nào.</div>
                  ) : (
                    <div className="max-h-60 space-y-2 overflow-y-auto pr-1">
                      {logs.map((l) => (
                        <div
                          key={l.id}
                          className="flex items-center justify-between gap-2 text-[11.5px]"
                        >
                          <div className="flex min-w-0 items-center gap-2">
                            <span className="shrink-0 font-mono text-[#64748B]">
                              {formatShortTime(l.created_at, nowMs)}
                            </span>
                            <span className="shrink-0 font-semibold text-[#38BDF8]">
                              {l.actor_label}
                            </span>
                            <span className="truncate text-[#94A3B8]">
                              {l.target} — {l.detail}
                            </span>
                          </div>
                        </div>
                      ))}
                    </div>
                  )}
                </div>
              </div>
            </div>
          </div>
        )}
      </main>

      {/* Modal: Add Device */}
      {showAddDevice && (
        <Modal title="Thêm điện thoại mới" onClose={() => setShowAddDevice(false)}>
          <form onSubmit={handleCreateDevice} className="space-y-3">
            <div>
              <label className="mb-1 block text-[11.5px] font-semibold text-[#94A3B8]">
                Tên thiết bị
              </label>
              <input
                type="text"
                required
                placeholder="vd: Xiaomi (Máy chính)"
                value={newDevName}
                onChange={(e) => setNewDevName(e.target.value)}
                className="w-full rounded-[10px] border border-[#243044] bg-[#1A2332] px-3 py-2 text-[13px] text-[#F1F5F9] outline-none focus:border-[#38BDF8]"
              />
            </div>
            <button
              type="submit"
              className="w-full cursor-pointer rounded-xl bg-[#10B981] py-2.5 text-[13px] font-bold text-[#0B0F17]"
            >
              Tạo thiết bị & Lấy Token
            </button>
          </form>
        </Modal>
      )}

      {/* Modal: Show One-Time Device Token */}
      {newTokenModal && (
        <Modal title={newTokenModal.title} onClose={() => setNewTokenModal(null)}>
          <div className="space-y-3">
            <p className="text-[12px] text-[#FCD34D]">
              Token này chỉ hiển thị 1 lần duy nhất. Hãy sao chép và dán vào app Android (Cài đặt → Đồng bộ Website) hoặc file <code>cloud.json</code>.
            </p>
            <div className="rounded-xl border border-[#0EA5E9] bg-[#0C2D42] p-3 font-mono text-[12px] break-all text-[#38BDF8]">
              {newTokenModal.token}
            </div>
            <button
              type="button"
              onClick={() => {
                navigator.clipboard?.writeText(newTokenModal.token);
                flash('Đã sao chép Device Token.', 'success');
              }}
              className="inline-flex w-full cursor-pointer items-center justify-center gap-1.5 rounded-xl bg-[#10B981] py-2.5 text-[13px] font-bold text-[#0B0F17]"
            >
              <Copy size={14} />
              Sao chép Token
            </button>
          </div>
        </Modal>
      )}

      {/* Modal: Create User */}
      {showCreateUser && (
        <Modal title="Tạo User Web mới" onClose={() => setShowCreateUser(false)}>
          <form onSubmit={handleCreateUser} className="space-y-3">
            <input
              type="text"
              required
              placeholder="Username Web (vd: colleague_1)"
              value={newUserForm.username}
              onChange={(e) => setNewUserForm({ ...newUserForm, username: e.target.value })}
              className="w-full rounded-[10px] border border-[#243044] bg-[#1A2332] px-3 py-2 text-[13px] text-[#F1F5F9] outline-none"
            />
            <input
              type="text"
              placeholder="Tên hiển thị"
              value={newUserForm.display_name}
              onChange={(e) => setNewUserForm({ ...newUserForm, display_name: e.target.value })}
              className="w-full rounded-[10px] border border-[#243044] bg-[#1A2332] px-3 py-2 text-[13px] text-[#F1F5F9] outline-none"
            />
            <input
              type="password"
              required
              minLength={6}
              placeholder="Mật khẩu Web (tối thiểu 6 ký tự)"
              value={newUserForm.password}
              onChange={(e) => setNewUserForm({ ...newUserForm, password: e.target.value })}
              className="w-full rounded-[10px] border border-[#243044] bg-[#1A2332] px-3 py-2 text-[13px] text-[#F1F5F9] outline-none"
            />
            <select
              value={newUserForm.role}
              onChange={(e) =>
                setNewUserForm({ ...newUserForm, role: e.target.value as UserRole })
              }
              className="w-full rounded-[10px] border border-[#243044] bg-[#1A2332] px-3 py-2 text-[13px] text-[#F1F5F9] outline-none"
            >
              <option value="member">Member (chỉ bật/tắt acc được gán)</option>
              <option value="admin">Admin (toàn quyền)</option>
            </select>
            <button
              type="submit"
              className="w-full cursor-pointer rounded-xl bg-[#10B981] py-2.5 text-[13px] font-bold text-[#0B0F17]"
            >
              Tạo tài khoản Web
            </button>
          </form>
        </Modal>
      )}

      {/* Modal: Edit User Role / Password */}
      {editingUser && (
        <Modal title={`Chỉnh sửa @${editingUser.username}`} onClose={() => setEditingUser(null)}>
          <form onSubmit={handleUpdateUser} className="space-y-3">
            <div>
              <label className="mb-1 block text-[11.5px] font-semibold text-[#94A3B8]">Quyền</label>
              <select
                value={editUserRole}
                onChange={(e) => setEditUserRole(e.target.value as UserRole)}
                className="w-full rounded-[10px] border border-[#243044] bg-[#1A2332] px-3 py-2 text-[13px] text-[#F1F5F9]"
              >
                <option value="member">Member</option>
                <option value="admin">Admin</option>
              </select>
            </div>
            <div className="flex items-center justify-between rounded-[10px] border border-[#243044] bg-[#1A2332] px-3 py-2">
              <span className="text-[13px] text-[#F1F5F9]">Cho phép đăng nhập</span>
              <TogglePill
                state={editUserActive ? 'on' : 'off'}
                onClick={() => setEditUserActive((v) => !v)}
              />
            </div>
            <div>
              <label className="mb-1 block text-[11.5px] font-semibold text-[#94A3B8]">
                Đặt lại mật khẩu Web (để trống nếu giữ nguyên)
              </label>
              <input
                type="password"
                minLength={6}
                placeholder="••••••••••••"
                value={editUserPw}
                onChange={(e) => setEditUserPw(e.target.value)}
                className="w-full rounded-[10px] border border-[#243044] bg-[#1A2332] px-3 py-2 text-[13px] text-[#F1F5F9]"
              />
            </div>
            <button
              type="submit"
              className="w-full cursor-pointer rounded-xl bg-[#10B981] py-2.5 text-[13px] font-bold text-[#0B0F17]"
            >
              Lưu thay đổi
            </button>
          </form>
        </Modal>
      )}

      {/* Modal: Assign Account Owner */}
      {assigningAcc && (
        <Modal
          title={`Gán chủ sở hữu cho ${assigningAcc.label} · ${assigningAcc.display_name}`}
          onClose={() => setAssigningAcc(null)}
        >
          <div className="space-y-2">
            <button
              type="button"
              onClick={() => handleAssignOwner(null)}
              className="w-full cursor-pointer rounded-[10px] border border-[#243044] bg-[#1A2332] px-3 py-2 text-left text-[12.5px] text-[#94A3B8] hover:border-[#38BDF8]"
            >
              Bỏ gán (chỉ Admin quản lý)
            </button>
            {users.map((u) => (
              <button
                key={u.id}
                type="button"
                onClick={() => handleAssignOwner(u.id)}
                className={`flex w-full cursor-pointer items-center justify-between rounded-[10px] border px-3 py-2 text-left text-[13px] ${
                  assigningAcc.owner_user_id === u.id
                    ? 'border-[#059669] bg-[#0A2A22] text-[#34D399]'
                    : 'border-[#243044] bg-[#1A2332] text-[#F1F5F9] hover:border-[#38BDF8]'
                }`}
              >
                <span>
                  @{u.username} ({u.display_name})
                </span>
                <StatusBadge
                  variant={u.role === 'admin' ? 'active' : 'brand'}
                  label={u.role === 'admin' ? 'Admin' : 'Member'}
                />
              </button>
            ))}
          </div>
        </Modal>
      )}

      <ToastViewport toasts={toasts} onDismiss={dismissToast} />
    </div>
  );
}

function SettingSwitchRow({
  title,
  sub,
  on,
  muted,
  onToggle,
}: {
  title: string;
  sub: string;
  on: boolean;
  muted?: boolean;
  onToggle: () => void;
}) {
  return (
    <div className="flex items-center justify-between gap-2">
      <div>
        <div className={`text-[13px] font-semibold ${muted ? 'text-[#64748B]' : 'text-[#F1F5F9]'}`}>
          {title}
        </div>
        <div className={`text-[11px] ${muted ? 'text-[#64748B]' : 'text-[#94A3B8]'}`}>{sub}</div>
      </div>
      <TogglePill state={on ? 'on' : 'off'} disabled={muted} onClick={onToggle} />
    </div>
  );
}

function Modal({
  title,
  onClose,
  children,
}: {
  title: string;
  onClose: () => void;
  children: React.ReactNode;
}) {
  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4">
      <div className="w-full max-w-md rounded-2xl border border-[#334155] bg-[#131A26] p-5 shadow-2xl">
        <div className="mb-4 flex items-center justify-between">
          <h3 className="text-[16px] font-bold text-[#F1F5F9]">{title}</h3>
          <button
            type="button"
            onClick={onClose}
            className="cursor-pointer rounded-full bg-[#1A2332] p-1.5 text-[#94A3B8] hover:text-[#F1F5F9]"
          >
            <X size={15} />
          </button>
        </div>
        {children}
      </div>
    </div>
  );
}
