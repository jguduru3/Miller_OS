import { createContext, useCallback, useContext, useMemo, useState, type ReactNode } from 'react';
import { createClient, type Api } from '../api/client';

const KEY = 'millos.token';
interface AuthState { token: string | null; api: Api; signIn(token: string): void; signOut(): void }
const Ctx = createContext<AuthState | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [token, setToken] = useState<string | null>(() => { try { return localStorage.getItem(KEY); } catch { return null; } });
  const signOut = useCallback(() => { try { localStorage.removeItem(KEY); } catch { /* storage unavailable */ } setToken(null); }, []);
  const signIn = useCallback((t: string) => { try { localStorage.setItem(KEY, t); } catch { /* storage unavailable */ } setToken(t); }, []);
  const api = useMemo(() => createClient({ token: () => token, fetch: (u, i) => fetch(u, i), onUnauthorized: signOut }), [token, signOut]);
  return <Ctx.Provider value={{ token, api, signIn, signOut }}>{children}</Ctx.Provider>;
}

export function useAuth(): AuthState {
  const c = useContext(Ctx);
  if (!c) throw new Error('useAuth outside AuthProvider');
  return c;
}
