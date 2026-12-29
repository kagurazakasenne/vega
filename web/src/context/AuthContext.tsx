import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { api } from '../api';
import type { AuthStatus, User } from '../types';

interface AuthCtx {
  loading: boolean;
  setupRequired: boolean;
  user: User | null;
  login: (username: string, password: string) => Promise<void>;
  setup: (username: string, password: string, displayName: string) => Promise<void>;
  logout: () => Promise<void>;
  refresh: () => Promise<void>;
  setUser: (u: User) => void;
}

const Ctx = createContext<AuthCtx | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [loading, setLoading] = useState(true);
  const [setupRequired, setSetupRequired] = useState(false);
  const [user, setUserState] = useState<User | null>(null);

  const refresh = useCallback(async () => {
    try {
      const st = await api<AuthStatus>('/auth/status');
      setSetupRequired(st.setup_required);
      setUserState(st.authenticated ? st.user : null);
    } catch {
      setUserState(null);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void refresh();
  }, [refresh]);

  useEffect(() => {
    const onUnauthorized = () => {
      setUserState(null);
    };
    window.addEventListener('vega:unauthorized', onUnauthorized);
    return () => window.removeEventListener('vega:unauthorized', onUnauthorized);
  }, []);

  const login = useCallback(async (username: string, password: string) => {
    const res = await api<{ user: User }>('/auth/login', { body: { username, password } });
    setSetupRequired(false);
    setUserState(res.user);
  }, []);

  const setup = useCallback(async (username: string, password: string, displayName: string) => {
    const res = await api<{ user: User }>('/auth/setup', {
      body: { username, password, display_name: displayName },
    });
    setSetupRequired(false);
    setUserState(res.user);
  }, []);

  const logout = useCallback(async () => {
    try {
      await api<void>('/auth/logout', { method: 'POST', body: {} });
    } catch {
      /* ignore */
    }
    setUserState(null);
  }, []);

  const setUser = useCallback((u: User) => setUserState(u), []);

  const value = useMemo(
    () => ({ loading, setupRequired, user, login, setup, logout, refresh, setUser }),
    [loading, setupRequired, user, login, setup, logout, refresh, setUser],
  );
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}

export function useAuth(): AuthCtx {
  const v = useContext(Ctx);
  if (!v) throw new Error('useAuth must be used inside AuthProvider');
  return v;
}
