import React, { useEffect, useState } from 'react';
import { api, type User } from './api';
import { AdminDashboard } from './pages/AdminDashboard';
import { LoginPage } from './pages/LoginPage';
import { MemberDashboard } from './pages/MemberDashboard';

export function App() {
  const [loading, setLoading] = useState(true);
  const [needsBootstrap, setNeedsBootstrap] = useState(false);
  const [user, setUser] = useState<User | null>(null);

  useEffect(() => {
    let alive = true;
    (async () => {
      try {
        const boot = await api.bootstrapStatus();
        if (!alive) return;
        setNeedsBootstrap(boot.needs_bootstrap);
        if (!boot.needs_bootstrap) {
          const me = await api.me().catch(() => null);
          if (alive && me?.user) setUser(me.user);
        }
      } finally {
        if (alive) setLoading(false);
      }
    })();
    return () => {
      alive = false;
    };
  }, []);

  if (loading) {
    return (
      <div className="flex min-h-screen items-center justify-center bg-[#0B0F17] text-[13px] text-[#94A3B8]">
        Đang kết nối Fbot Bridge API...
      </div>
    );
  }

  if (!user) {
    return (
      <LoginPage
        needsBootstrap={needsBootstrap}
        onSuccess={(u) => {
          setNeedsBootstrap(false);
          setUser(u);
        }}
      />
    );
  }

  async function handleLogout() {
    await api.logout().catch(() => {});
    setUser(null);
  }

  if (user.role === 'admin') {
    return <AdminDashboard user={user} onLogout={handleLogout} />;
  }

  return (
    <MemberDashboard
      user={user}
      onUserUpdated={(u) => setUser(u)}
      onLogout={handleLogout}
    />
  );
}

export default App;
