import React, { useState } from 'react';
import { Eye, EyeOff, Lock, ShieldCheck } from 'lucide-react';
import { api, type User } from '../api';
import { BrandEmblem } from '../components/UiKit';

export function LoginPage({
  needsBootstrap,
  onSuccess,
}: {
  needsBootstrap: boolean;
  onSuccess: (user: User) => void;
}) {
  const [username, setUsername] = useState('');
  const [displayName, setDisplayName] = useState('');
  const [password, setPassword] = useState('');
  const [showPw, setShowPw] = useState(false);
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(false);

  async function handleSubmit(e: React.FormEvent) {
    e.preventDefault();
    setError('');
    setLoading(true);
    try {
      const res = needsBootstrap
        ? await api.bootstrap({ username, display_name: displayName || undefined, password })
        : await api.login(username, password);
      onSuccess(res.user);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Đăng nhập thất bại.');
    } finally {
      setLoading(false);
    }
  }

  return (
    <div className="flex min-h-screen items-center justify-center bg-[#0B0F17] p-4">
      <div className="w-full max-w-[420px] rounded-2xl border border-[#334155] bg-[#131A26] p-6 shadow-2xl">
        <div className="flex items-center gap-3">
          <BrandEmblem size={42} />
          <div>
            <h1 className="text-[19px] font-bold leading-6 text-[#F1F5F9]">Fbot Bridge Web</h1>
            <p className="text-[12px] text-[#94A3B8]">
              {needsBootstrap
                ? 'Khởi tạo tài khoản Admin đầu tiên'
                : 'Điều khiển tự động đúc đồ từ xa'}
            </p>
          </div>
        </div>

        <div className="mt-4 flex items-start gap-2 rounded-[10px] border border-[#0EA5E9] bg-[#0C2D42] px-3 py-2.5 text-[11.5px] leading-4 text-[#38BDF8]">
          {needsBootstrap ? (
            <ShieldCheck size={15} className="mt-0.5 shrink-0" />
          ) : (
            <Lock size={15} className="mt-0.5 shrink-0" />
          )}
          <span>
            {needsBootstrap
              ? 'Database chưa có Admin. Tạo tài khoản Admin đầu tiên để quản lý thiết bị và phân quyền thành viên.'
              : 'Đăng nhập bằng tài khoản Web đã đồng bộ từ app điện thoại — không dùng mật khẩu Garena.'}
          </span>
        </div>

        <form onSubmit={handleSubmit} className="mt-4 space-y-3.5">
          <div>
            <label className="mb-1.5 block text-[11.5px] font-semibold text-[#94A3B8]">
              Tên đăng nhập (Username Web)
            </label>
            <input
              type="text"
              required
              autoComplete="username"
              placeholder={needsBootstrap ? 'vd: admin_nam' : 'vd: mxg_user'}
              value={username}
              onChange={(e) => setUsername(e.target.value)}
              className="w-full rounded-[10px] border border-[#243044] bg-[#1A2332] px-3 py-2.5 text-[13.5px] text-[#F1F5F9] placeholder-[#64748B] outline-none focus:border-[#38BDF8]"
            />
          </div>

          {needsBootstrap && (
            <div>
              <label className="mb-1.5 block text-[11.5px] font-semibold text-[#94A3B8]">
                Tên hiển thị
              </label>
              <input
                type="text"
                placeholder="vd: Admin Nam"
                value={displayName}
                onChange={(e) => setDisplayName(e.target.value)}
                className="w-full rounded-[10px] border border-[#243044] bg-[#1A2332] px-3 py-2.5 text-[13.5px] text-[#F1F5F9] placeholder-[#64748B] outline-none focus:border-[#38BDF8]"
              />
            </div>
          )}

          <div>
            <label className="mb-1.5 block text-[11.5px] font-semibold text-[#94A3B8]">
              Mật khẩu Web
            </label>
            <div className="flex items-center rounded-[10px] border border-[#243044] bg-[#1A2332] pr-2 focus-within:border-[#38BDF8]">
              <input
                type={showPw ? 'text' : 'password'}
                required
                minLength={6}
                autoComplete={needsBootstrap ? 'new-password' : 'current-password'}
                placeholder="••••••••••••"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                className="w-full bg-transparent px-3 py-2.5 text-[13.5px] text-[#F1F5F9] placeholder-[#64748B] outline-none"
              />
              <button
                type="button"
                onClick={() => setShowPw((v) => !v)}
                className="cursor-pointer p-1.5 text-[#94A3B8] hover:text-[#F1F5F9]"
              >
                {showPw ? <Eye size={17} /> : <EyeOff size={17} />}
              </button>
            </div>
          </div>

          {error && (
            <div className="rounded-lg border border-[#B91C1C] bg-[#2E1216] px-3 py-2 text-[12px] text-[#FCA5A5]">
              {error}
            </div>
          )}

          <button
            type="submit"
            disabled={loading}
            className="w-full cursor-pointer rounded-xl bg-[#10B981] py-2.5 text-[13.5px] font-bold text-[#0B0F17] transition hover:bg-[#34D399] disabled:opacity-60"
          >
            {loading
              ? 'Đang xử lý...'
              : needsBootstrap
                ? 'Tạo Admin & Vào Dashboard'
                : 'Đăng nhập'}
          </button>
        </form>

        <div className="mt-5 flex items-center justify-between border-t border-[#243044] pt-3 text-[11px]">
          <span className="text-[#64748B]">Cloudflare Workers · Rust API</span>
          <span className="text-[#34D399]">PBKDF2 · HttpOnly Session</span>
        </div>
      </div>
    </div>
  );
}
