import { useEffect, useState } from 'react';
import { useI18n } from '../i18n/i18n';
import { num } from '../lib/format';

/** URL of the mill's edge gateway (GET /weight). Configure with VITE_EDGE_URL. */
export const EDGE_URL = (import.meta.env.VITE_EDGE_URL as string | undefined) ?? 'http://localhost:7070';

/** Signed by the edge gateway for one token; the desk relays it unchanged and the API verifies it. */
export interface SignedReading { device: string; token: string; kg: number; signedAt: number; nonce: string; signature: string }
export interface LiveWeight { kg: number | null; stable: boolean; connected: boolean; reading?: SignedReading }
export interface Capture { manual: boolean; reading?: SignedReading; mt?: number; reason?: string }

export function useLiveWeight(active: boolean, token?: string): LiveWeight {
  const [w, setW] = useState<LiveWeight>({ kg: null, stable: false, connected: false });
  useEffect(() => {
    if (!active) return;
    let stop = false;
    const tick = async () => {
      try {
        const r = await fetch(`${EDGE_URL}/weight${token ? `?token=${encodeURIComponent(token)}` : ''}`);
        if (!r.ok) throw new Error(String(r.status));
        const j = (await r.json()) as Partial<LiveWeight>;
        if (!stop) setW({ kg: typeof j.kg === 'number' ? j.kg : null, stable: !!j.stable, connected: j.connected !== false, reading: j.reading });
      } catch { if (!stop) setW({ kg: null, stable: false, connected: false }); }
    };
    void tick();
    const id = setInterval(tick, 500);
    return () => { stop = true; clearInterval(id); };
  }, [active, token]);
  return w;
}

export function WeighbridgePanel({ kind, onCapture, busy, belowKg, tokenId }: { kind: 'Gross' | 'Tare'; busy: boolean; belowKg?: number; tokenId: string; onCapture: (w: Capture) => void }) {
  const { t } = useI18n();
  const live = useLiveWeight(true, tokenId);
  const [manual, setManual] = useState(false);
  const [kg, setKg] = useState('');
  const [reason, setReason] = useState('');
  const tooHeavy = belowKg != null && live.kg != null && live.kg >= belowKg;
  const manualTooHeavy = belowKg != null && kg !== '' && Number(kg) >= belowKg;
  const sim = (path: string) => fetch(`${EDGE_URL}${path}`, { method: 'POST' }).catch(() => undefined);
  const title = kind === 'Gross' ? t('Weighbridge · gross weight') : t('Weighbridge · tare weight');

  return (
    <div className="card" style={{ padding: 18 }}>
      <div className="eyebrow">{title}</div>
      {!manual ? (
        <>
          <div style={{ display: 'flex', alignItems: 'baseline', gap: 12, flexWrap: 'wrap' }}>
            <span className="weight" aria-live="polite">{live.kg == null ? '—' : num(live.kg)}</span><span className="muted">kg</span>
            <span className={`chip ${!live.connected ? 'mute' : live.stable ? 'ok' : 'warn'}`}>{!live.connected ? t('Indicator not connected') : live.stable ? t('Stable') : t('Settling')}</span>
          </div>
          {tooHeavy && live.stable && <div className="notice">{t('Reading is not below the gross weight ({kg} kg). Wait for the empty vehicle.', { kg: num(belowKg!) })}</div>}
          <div className="actions mt">
            <button className="btn primary" disabled={!live.stable || !live.reading || !live.kg || live.kg <= 0 || tooHeavy || busy} onClick={() => live.reading && onCapture({ manual: false, reading: live.reading })}>
              {kind === 'Gross' ? t('Capture gross weight') : t('Capture tare weight')}</button>
            <button className="btn" onClick={() => setManual(true)}>{t('Manual entry')}</button>
          </div>
          <div className="muted mt" style={{ fontSize: 12.5 }}>
            {t('Capture unlocks only on a stable reading. No indicator? With the edge gateway in simulator mode:')}{' '}
            <button className="btn sm" onClick={() => sim(`/sim/load?kg=${kind === 'Gross' ? 28000 + Math.round(Math.random() * 4000) : 9000 + Math.round(Math.random() * 1500)}`)}>{t('Drive a vehicle on')}</button>{' '}
            <button className="btn sm" onClick={() => sim('/sim/unload')}>{t('Clear platform')}</button>
          </div>
        </>
      ) : (
        <form className="formgrid" onSubmit={(e) => { e.preventDefault(); if (!manualTooHeavy) onCapture({ mt: Number(kg) / 1000, manual: true, reason: reason.trim() }); }}>
          <label className="f">{t('Weight (kg)')}<input required type="number" min="1" step="1" value={kg} onChange={(e) => setKg(e.target.value)} /></label>
          <label className="f">{t('Reason (required, audited)')}<input required value={reason} onChange={(e) => setReason(e.target.value)} placeholder={t('e.g. indicator display fault')} /></label>
          {manualTooHeavy && <div className="notice" style={{ gridColumn: '1 / -1' }}>{t('Reading is not below the gross weight ({kg} kg). Wait for the empty vehicle.', { kg: num(belowKg!) })}</div>}
          <div className="actions"><button className="btn primary" disabled={busy || manualTooHeavy || !reason.trim()}>{t('Save manual weight')}</button><button type="button" className="btn" onClick={() => setManual(false)}>{t('Back to live')}</button></div>
        </form>
      )}
    </div>
  );
}
