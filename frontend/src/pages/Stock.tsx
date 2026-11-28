import { useMutation, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import type { StockRow, StockVariance } from '../api/types';
import { useAuth } from '../auth/auth';
import { Card, Chip, Skeleton, StatBars, useToast } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import { can } from '../lib/access';
import { dateTime, inr, num } from '../lib/format';
import { PageHead, usePlant } from '../shell/Shell';

export function Stock() {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const q = useQuery({ queryKey: ['stock', plantId], queryFn: () => api.get<StockRow[]>(`/api/v1/stock/plants/${plantId}/balance`), enabled: !!plantId });
  const rows = q.data ?? [];
  const [form, setForm] = useState({ key: '', physicalMt: '', ratePerQuintal: '2300' });
  const [result, setResult] = useState<StockVariance | null>(null);
  const count = useMutation({
    mutationFn: () => {
      const sep = form.key.indexOf('|');
      return api.post<StockVariance>('/api/v1/stock/counts', { plantId, location: form.key.slice(0, sep), item: form.key.slice(sep + 1), physicalMt: Number(form.physicalMt), ratePerQuintal: Number(form.ratePerQuintal) });
    },
    onSuccess: (r) => setResult(r), onError: (e: Error) => toast(ts(e.message), true),
  });
  const byItem = Object.entries(rows.reduce<Record<string, number>>((a, r) => ({ ...a, [r.item]: (a[r.item] ?? 0) + Number(r.qty_mt) }), {}));
  return (
    <>
      <PageHead eyebrow={t('Stock control')} title={t('Inventory')} sub={t('Book stock is the sum of an append-only ledger; physical counts are reconciled and valued')} />
      {q.isError && <div className="notice bad">{ts((q.error as Error).message)}</div>}
      <div className="grid g21">
        <Card title={t('Stock by location and item')} sub={t('MT, from the ledger')}>
          {q.isLoading ? <Skeleton /> : rows.length === 0 ? <p className="muted">{t('No stock yet.')}</p> : (
            <div className="tblwrap"><table className="tbl"><thead><tr><th>{t('Location')}</th><th>{t('Item')}</th><th className="num">{t('Qty MT')}</th><th className="num">{t('Bags')}</th><th>{t('Last movement')}</th></tr></thead>
              <tbody>{rows.map((r) => <tr key={r.location + '|' + r.item}><td><b>{r.location}</b></td><td>{r.item}</td><td className="num">{num(Number(r.qty_mt), 3)}</td><td className="num">{num(Number(r.bags))}</td><td className="muted">{dateTime(r.last_movement_at)}</td></tr>)}</tbody></table></div>)}
        </Card>
        <Card title={t('By item')} sub="MT">
          <StatBars format={(v) => `${num(v, 1)} MT`} items={byItem.map(([label, value], i) => ({ label, value, colour: `var(--c${(i % 6) + 1})` }))} />
        </Card>
      </div>
      {can(me.roles, 'INVENTORY', 'CREATE') && (
        <Card className="mt" title={t('Physical count')} sub={t('Variance above 0.5% needs owner approval')}>
          <form className="formgrid" onSubmit={(e) => { e.preventDefault(); setResult(null); count.mutate(); }}>
            <label className="f">{t('Location and item')}<select required value={form.key} onChange={(e) => setForm({ ...form, key: e.target.value })}><option value="">{t('Choose…')}</option>{rows.map((r) => <option key={r.location + '|' + r.item} value={`${r.location}|${r.item}`}>{r.location} · {r.item}</option>)}</select></label>
            <label className="f">{t('Physical quantity (MT)')}<input required type="number" step="0.001" min="0" value={form.physicalMt} onChange={(e) => setForm({ ...form, physicalMt: e.target.value })} /></label>
            <label className="f">{t('Value rate (₹ per quintal)')}<input required type="number" min="0" step="0.01" value={form.ratePerQuintal} onChange={(e) => setForm({ ...form, ratePerQuintal: e.target.value })} /></label>
            <div style={{ alignSelf: 'end' }}><button className="btn primary" disabled={count.isPending}>{t('Reconcile')}</button></div>
          </form>
          {result && (
            <div className={`notice mt ${result.needsOwnerApproval ? 'bad' : ''}`}>
              {t('Book {book} MT · physical {physical} MT · variance', { book: num(Number(result.bookMt), 3), physical: num(Number(result.physicalMt), 3) })}{' '}
              <b>{num(Number(result.varianceMt), 3)} MT ({num(Number(result.variancePct), 2)}%)</b> {t('worth')} <b>{inr(Number(result.varianceValue))}</b>{' '}
              {result.needsOwnerApproval ? <Chip tone="bad">{t('Owner approval needed')}</Chip> : <Chip tone="ok">{t('Within tolerance')}</Chip>}
            </div>)}
        </Card>)}
    </>
  );
}
