import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { api } from '../api';
import type { AuthStatus, User } from '../types';

interface AuthContextValue {
  user: User | null;
  ready: boolean;
  setupRequired: boolean;
  login: (username: string, password: string) => Promise<void>;
  setup: (username: string, password: string, displayName: string) => Promise<void>;
  logout: () => Promise<void>;
  setUser: (user: User) => void;
  refresh: () => Promise<void>;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUserState] = useState<User | null>(null);
  const [ready, setReady] = useState(false);
  const [setupRequired, setSetupRequired] = useState(false);

  const refresh = useCallback(async () => {
    try {
      const status = await api<AuthStatus>('/auth/status');
      setSetupRequired(status.setup_required);
      setUserState(status.authenticated ? status.user : null);
    } catch {
      setUserState(null);
    } finally {
      setReady(true);
    }
  }, []);

  useEffect(() => {
    void refresh();
  }, [refresh]);

  useEffect(() => {
    const onUnauthorized = () => {
      setUserState(null);
    };
    window.addEventListener('lyra:unauthorized', onUnauthorized);
    return () => window.removeEventListener('lyra:unauthorized', onUnauthorized);
  }, []);

  const login = useCallback(async (username: string, password: string) => {
    const res = await api<{ user: User }>('/auth/login', { body: { username, password } });
    setSetupRequired(false);
    setUserState(res.user);
  }, []);

  const setup = useCallback(async (username: string, password: string, displayName: string) => {
    const res = await api<{ user: User }>('/auth/setup', { body: { username, password, display_name: displayName } });
    setSetupRequired(false);
    setUserState(res.user);
  }, []);

  const logout = useCallback(async () => {
    try {
      await api<void>('/auth/logout', { method: 'POST', body: {} });
    } catch {
      /* clear local state regardless */
    }
    setUserState(null);
  }, []);

  const value = useMemo<AuthContextValue>(() => ({
    user, ready, setupRequired, login, setup, logout, setUser: setUserState, refresh,
  }), [user, ready, setupRequired, login, setup, logout, refresh]);

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error('useAuth must be used inside AuthProvider');
  return ctx;
}
