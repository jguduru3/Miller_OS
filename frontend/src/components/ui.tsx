import { createContext, useCallback, useContext, useEffect, useState, type ReactNode } from 'react';
import { segments, signedPct } from '../lib/format';
import { useI18n } from '../i18n/i18n';
import { Icon, type IconName } from './Icon';

export function Card({ title, sub, right, children, className = '' }: { title?: ReactNode; sub?: ReactNode; right?: ReactNode; children: ReactNode; className?: string }) {
  return (
    <section className={`card ${className}`}>
      {(title || right) && <div className="head"><div>{title && <h3>{title}</h3>}{sub && <div className="sub">{sub}</div>}</div>{right}</div>}
      {children}
    </section>
  );
}

/** Segmented "loading bar" meter: outlined frame of square blocks, the target or previous block outlined. */
export function SegBar({ value, max, target, colour, n = 10, label }: { value: number; max: number; target: number | null; colour?: string; n?: number; label?: string }) {
  const { filled, targetIndex } = segments(value, max, target, n);
  return (
    <>
      <div className="seg" style={{ ['--n' as string]: n, ['--fill' as string]: colour }} role="meter" aria-valuenow={value} aria-valuemin={0} aria-valuemax={max} aria-label={label}>
        {Array.from({ length: n }, (_, i) => <b key={i} className={`${i < filled ? 'on' : ''} ${i === targetIndex ? 'tg' : ''}`} />)}
      </div>
    </>
  );
}

export function Kpi({ label, value, unit, icon, change, goodWhen = 'up', foot, meter }: {
  label: string; value: ReactNode; unit?: string; icon?: IconName; change?: number | null; goodWhen?: 'up' | 'down'; foot?: ReactNode;
  meter?: { value: number; max: number; target: number | null; caption: string; colour?: string };
}) {
  const good = change == null ? null : goodWhen === 'up' ? change >= 0 : change <= 0;
  return (
    <div className="kpi">
      <div className="lbl">{icon && <Icon name={icon} />}<span>{label}</span></div>
      <div className="val">{value}{unit && <small>{unit}</small>}</div>
      {meter && <><SegBar {...meter} label={label} /><div className="seglbl"><span>0</span><span>{meter.caption}</span></div></>}
      <div className="foot">{change != null && <span className={good ? 'up' : 'down'}>{signedPct(change)}</span>}<span>{foot}</span></div>
    </div>
  );
}

export function StatBars({ items, format, legend }: { items: { label: string; value: number; colour?: string; sub?: string; target?: number; parts?: { value: number; colour: string; label: string }[] }[]; format: (v: number) => string; legend?: [string, string][] }) {
  const max = Math.max(1, ...items.map((i) => Math.max(i.value, i.target ?? 0))) * 1.08;
  return (
    <div>
      <div className="sbars">
        {items.map((i) => (
          <div key={i.label}>
            <div className="sbh"><span>{i.label}</span><b>{format(i.value)}{i.sub && <small> {i.sub}</small>}</b></div>
            <div className="sbt">
              {i.parts ? i.parts.map((p) => <i key={p.label} title={`${p.label}: ${format(p.value)}`} style={{ width: `${(p.value / max) * 100}%`, background: p.colour }} />)
                : <i style={{ width: `${(i.value / max) * 100}%`, background: i.colour ?? 'var(--c1)' }} />}
              {i.target != null && <em style={{ left: `${(i.target / max) * 100}%` }} title={format(i.target)} />}
            </div>
          </div>
        ))}
      </div>
      {legend && <div className="legend mt">{legend.map(([l, c]) => <span key={l}><i style={{ background: c }} />{l}</span>)}</div>}
    </div>
  );
}

export function Donut({ items, center, centerSub, size = 150 }: { items: { label: string; value: number; colour: string }[]; center: string; centerSub?: string; size?: number }) {
  const r = size / 2 - 12, c = 2 * Math.PI * r, total = items.reduce((a, b) => a + b.value, 0) || 1;
  let offset = 0;
  return (
    <div className="donut">
      <svg width={size} height={size} viewBox={`0 0 ${size} ${size}`} role="img" aria-label={`${center} ${centerSub ?? ''}`}>
        <g transform={`rotate(-90 ${size / 2} ${size / 2})`}>
          {items.map((it) => { const len = (it.value / total) * c; const el = <circle key={it.label} cx={size / 2} cy={size / 2} r={r} fill="none" stroke={it.colour} strokeWidth={18} strokeDasharray={`${Math.max(len - 2, 0)} ${c}`} strokeDashoffset={-offset} />; offset += len; return el; })}
        </g>
        <text x="50%" y="48%" textAnchor="middle" style={{ font: '600 20px var(--font)', fill: 'var(--ink)' }}>{center}</text>
        {centerSub && <text x="50%" y="62%" textAnchor="middle" style={{ font: '400 11px var(--font)', fill: 'var(--muted)' }}>{centerSub}</text>}
      </svg>
      <div className="legend" style={{ flexDirection: 'column', flex: 1, minWidth: 140 }}>
        {items.map((it) => <span key={it.label} style={{ justifyContent: 'space-between', width: '100%' }}><span><i style={{ background: it.colour }} /> {it.label}</span><b style={{ color: 'var(--ink)' }}>{((it.value / total) * 100).toFixed(1)}%</b></span>)}
      </div>
    </div>
  );
}

export function Chip({ tone, children }: { tone: 'ok' | 'warn' | 'bad' | 'info' | 'mute'; children: ReactNode }) { return <span className={`chip ${tone}`}>{children}</span>; }

export function Drawer({ title, eyebrow, onClose, children }: { title: ReactNode; eyebrow?: ReactNode; onClose: () => void; children: ReactNode }) {
  const { t } = useI18n();
  useEffect(() => { const k = (ev: KeyboardEvent) => { if (ev.key === 'Escape') onClose(); }; window.addEventListener('keydown', k); return () => window.removeEventListener('keydown', k); }, [onClose]);
  return (
    <>
      <div className="scrim" onClick={onClose} />
      <aside className="drawer" role="dialog" aria-modal="true" aria-label={typeof title === 'string' ? title : t('Details')}>
        <div className="dh"><div><small>{eyebrow}</small><h2>{title}</h2></div><button className="iconbtn" onClick={onClose} aria-label={t('Close')}><Icon name="close" /></button></div>
        <div className="db">{children}</div>
      </aside>
    </>
  );
}

type Toast = { id: number; text: string; error?: boolean };
const ToastCtx = createContext<(text: string, error?: boolean) => void>(() => {});
export function ToastProvider({ children }: { children: ReactNode }) {
  const [items, setItems] = useState<Toast[]>([]);
  const push = useCallback((text: string, error = false) => {
    const id = Date.now() + Math.random();
    setItems((s) => [...s, { id, text, error }]);
    setTimeout(() => setItems((s) => s.filter((t) => t.id !== id)), error ? 6000 : 3000);
  }, []);
  return <ToastCtx.Provider value={push}>{children}<div className="toasts" role="status">{items.map((t) => <div key={t.id} className={`toast ${t.error ? 'error' : ''}`}>{t.text}</div>)}</div></ToastCtx.Provider>;
}
export const useToast = () => useContext(ToastCtx);

/** While a screen loads: "LOADING…" over a rounded bar that fills smoothly in the mill's colour, then starts again. */
export function Skeleton({ height = 120 }: { height?: number }) {
  const { t } = useI18n();
  return (
    <div className="loadbar" style={{ minHeight: Math.min(height, 120) }} role="status" aria-live="polite" aria-busy="true">
      <div className="loadbar-text">{t('Loading…')}</div>
      <div className="loadbar-track" aria-hidden="true"><div className="loadbar-fill" /></div>
    </div>
  );
}
