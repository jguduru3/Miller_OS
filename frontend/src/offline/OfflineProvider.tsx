import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { ApiError } from '../api/client';
import { useAuth } from '../auth/auth';
import { useToast } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import { OfflineQueue, type QueuedCommand } from './queue';

function deviceId(): string {
  try {
    let id = localStorage.getItem('millos.device');
    if (!id) { id = `desk-${Math.random().toString(36).slice(2, 8)}`; localStorage.setItem('millos.device', id); }
    return id;
  } catch { return 'desk-volatile'; }
}

interface OfflineState { online: boolean; pending: QueuedCommand[]; submit(c: { path: string; body: unknown; label: string }): Promise<'sent' | 'queued'>; flush(): Promise<void> }
const Ctx = createContext<OfflineState | null>(null);

/** Desk commands go through the queue: sent at once when online, kept and retried when the connection drops. */
export function OfflineProvider({ children }: { children: ReactNode }) {
  const { api } = useAuth();
  const toast = useToast();
  const { ts } = useI18n();
  const qc = useQueryClient();
  const queue = useMemo(() => new OfflineQueue(window.localStorage, deviceId()), []);
  const [pending, setPending] = useState(queue.pending());
  const [online, setOnline] = useState(navigator.onLine);
  const busy = useRef(false);

  const flush = useCallback(async () => {
    if (busy.current) return;
    busy.current = true;
    try {
      const r = await queue.flush(async (c) => {
        try { await api.post(c.path, c.body, { idempotencyKey: c.idempotencyKey }); return { kind: 'applied' }; }
        catch (e) {
          if (e instanceof ApiError && (e.offline || e.status >= 500 || e.status === 401)) { setOnline(false); return { kind: 'offline' }; }
          return { kind: 'rejected', message: e instanceof Error ? e.message : String(e) };
        }
      });
      if (r.applied) { setOnline(true); qc.invalidateQueries(); }
      r.rejected.forEach((x) => toast(`${x.label}: ${ts(x.message)}`, true));
    } finally { busy.current = false; setPending(queue.pending()); }
  }, [api, qc, queue, toast, ts]);

  useEffect(() => {
    const on = () => { setOnline(true); void flush(); };
    const off = () => setOnline(false);
    window.addEventListener('online', on); window.addEventListener('offline', off);
    const timer = setInterval(() => { if (queue.pending().length) void flush(); }, 5000);
    return () => { window.removeEventListener('online', on); window.removeEventListener('offline', off); clearInterval(timer); };
  }, [flush, queue]);

  const submit = useCallback(async (c: { path: string; body: unknown; label: string }) => {
    queue.enqueue(c);
    setPending(queue.pending());
    await flush();
    return queue.pending().some((p) => p.path === c.path && p.label === c.label) ? 'queued' as const : 'sent' as const;
  }, [flush, queue]);

  return <Ctx.Provider value={{ online, pending, submit, flush }}>{children}</Ctx.Provider>;
}

export function useOffline(): OfflineState {
  const c = useContext(Ctx);
  if (!c) throw new Error('useOffline outside OfflineProvider');
  return c;
}
