import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useAuth } from '../auth/auth';
import { Card, Skeleton, useToast } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import type { MessageKey } from '../i18n/messages';
import { applyBranding, contrastWithWhite, type Branding as B } from '../lib/brand';
import { PageHead } from '../shell/Shell';

const TILE_LABEL: Record<string, MessageKey> = { paddyMilled: 'Paddy milled', headRiceYield: 'Head rice yield', brokenInPack: 'Broken in pack',
  packedRice: 'Packed rice', dispatchValue: 'Dispatch value', energyIntensity: 'Energy intensity' };
const SWATCHES = ['#1c69d4', '#0f5132', '#7c2d12', '#b45309', '#6d28d9', '#be123c', '#0e7490', '#262626'];

export function Branding() {
  const { api } = useAuth();
  const { t, ts } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['branding'], queryFn: () => api.get<B>('/api/v1/branding') });
  const [f, setF] = useState<{ displayName: string; primaryColor: string; tiles: string[] } | null>(null);
  useEffect(() => { if (q.data && !f) setF({ displayName: q.data.displayName ?? '', primaryColor: q.data.primaryColor ?? '#1c69d4', tiles: q.data.dashboardTiles }); }, [q.data, f]);
  useEffect(() => () => { applyBranding(q.data?.primaryColor ?? null); }, [q.data]);   // leaving without saving restores the saved colour
  const save = useMutation({
    mutationFn: () => api.put<B>('/api/v1/branding', { displayName: f!.displayName || null, primaryColor: f!.primaryColor, dashboardTiles: f!.tiles }),
    onSuccess: (b) => { qc.setQueryData(['branding'], b); qc.invalidateQueries({ queryKey: ['branding-shell'] }); toast(t('Branding saved')); },
    onError: (e: Error) => toast(ts(e.message), true),
  });
  if (!q.data || !f) return <Skeleton />;
  const valid = /^#[0-9a-f]{6}$/i.test(f.primaryColor);
  const ratio = valid ? contrastWithWhite(f.primaryColor.toLowerCase()) : 0;
  const pick = (c: string) => { setF({ ...f, primaryColor: c }); if (/^#[0-9a-f]{6}$/i.test(c)) applyBranding(c.toLowerCase()); };
  const move = (i: number, d: number) => { const x = [...f.tiles]; const [it] = x.splice(i, 1); x.splice(i + d, 0, it); setF({ ...f, tiles: x }); };
  const toggle = (k: string) => setF({ ...f, tiles: f.tiles.includes(k) ? f.tiles.filter((x) => x !== k) : [...f.tiles, k] });
  return (
    <>
      <PageHead eyebrow={t('Settings')} title={t('Branding')} sub={t('Your mill’s name on screen, its colour and what the dashboard shows. Everyone in the mill sees it.')} />
      <div className="grid2">
        <Card title={t('Name and colour')}>
          <label className="f">{t('Name on screen')}<input value={f.displayName} maxLength={40} placeholder={q.data.millName} onChange={(e) => setF({ ...f, displayName: e.target.value })} /></label>
          <div className="f" style={{ marginTop: 12 }}><span>{t('Colour')}</span>
            <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap', alignItems: 'center', marginTop: 6 }}>
              {SWATCHES.map((c) => <button key={c} type="button" aria-label={c} title={c} onClick={() => pick(c)}
                style={{ width: 30, height: 30, borderRadius: 6, background: c, border: f.primaryColor.toLowerCase() === c ? '3px solid var(--ink)' : '1px solid var(--line)' }} />)}
              <input type="color" aria-label={t('Any colour')} value={valid ? f.primaryColor.toLowerCase() : '#1c69d4'} onChange={(e) => pick(e.target.value)} />
              <input aria-label={t('Colour code')} value={f.primaryColor} onChange={(e) => pick(e.target.value.trim())} style={{ width: 110 }} />
            </div>
          </div>
          <div className={`notice ${ratio >= 4.5 ? '' : 'bad'}`} style={{ marginTop: 12 }}>
            {!valid ? t('A colour code looks like #1c69d4.') : ratio >= 4.5 ? t('White text reads well on this colour (contrast {r}:1).', { r: ratio.toFixed(1) })
              : t('White text is hard to read on this colour (contrast {r}:1, needs 4.5:1). Choose a darker shade.', { r: ratio.toFixed(1) })}
          </div>
          <div className="actions" style={{ marginTop: 12 }}><button className="btn primary" type="button">{t('Preview button')}</button><span className="chip">{t('Preview')}</span></div>
        </Card>
        <Card title={t('Dashboard tiles')} sub={t('Tick the tiles to show; the arrows set their order.')}>
          {f.tiles.map((k, i) => (
            <div key={k} style={{ display: 'flex', alignItems: 'center', gap: 8, padding: '6px 0', borderBottom: '1px solid var(--line)' }}>
              <label style={{ flex: 1 }}><input type="checkbox" checked onChange={() => toggle(k)} /> {t(TILE_LABEL[k])}</label>
              <button className="btn" type="button" aria-label={t('Move up') + ' ' + t(TILE_LABEL[k])} disabled={i === 0} onClick={() => move(i, -1)}>↑</button>
              <button className="btn" type="button" aria-label={t('Move down') + ' ' + t(TILE_LABEL[k])} disabled={i === f.tiles.length - 1} onClick={() => move(i, 1)}>↓</button>
            </div>))}
          {q.data.allTiles.filter((k) => !f.tiles.includes(k)).map((k) => (
            <div key={k} style={{ padding: '6px 0' }}><label className="muted"><input type="checkbox" checked={false} onChange={() => toggle(k)} /> {t(TILE_LABEL[k])}</label></div>))}
        </Card>
      </div>
      <div className="actions mt">
        <button className="btn primary" disabled={save.isPending || !valid || ratio < 4.5 || f.tiles.length === 0} onClick={() => save.mutate()}>{t('Save branding')}</button>
        <button className="btn" onClick={() => { setF({ displayName: '', primaryColor: '#1c69d4', tiles: q.data.allTiles }); applyBranding('#1c69d4'); }}>{t('Back to standard')}</button>
      </div>
    </>
  );
}
