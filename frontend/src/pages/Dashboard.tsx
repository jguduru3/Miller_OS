import type { Branding } from '../lib/brand';
import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Link } from 'react-router-dom';
import type { Dashboard as D, Kpi as K } from '../api/types';
import { useAuth } from '../auth/auth';
import { Icon } from '../components/Icon';
import { Card, Chip, Donut, Kpi, Skeleton, StatBars } from '../components/ui';
import type { AlertRow } from '../api/types';
import { ALERT_TITLE } from './Reports';
import { useI18n } from '../i18n/i18n';
import type { MessageKey } from '../i18n/messages';
import { inr, num } from '../lib/format';
import { PageHead, usePlant } from '../shell/Shell';

const MAX: Record<string, number> = { headRiceYield: 60, brokenInPack: 7, energyIntensity: 70 };
type I = ReturnType<typeof useI18n>;

function meterFor(k: K, tl: I['tl'], t: I['t']) {
  if (k.value == null) return undefined;
  if (k.target != null) {
    const ok = k.goodWhen === 'up' ? k.value >= k.target : k.value <= k.target;
    return { value: k.value, max: MAX[k.key] ?? k.target * 1.25, target: k.target, caption: `${tl(k.targetLabel ?? 'Target')} ${num(k.target)}${k.unit === '%' ? '%' : ''}`, colour: ok ? 'var(--blue)' : 'var(--warn)' };
  }
  const prev = k.previous ?? k.value;
  return { value: k.value, max: Math.max(k.value, prev, 1e-9) * 1.15, target: prev, caption: t('Previous {value}', { value: k.unit === 'INR' ? inr(prev) : num(prev) }), colour: 'var(--blue)' };
}

function valueOf(k: K) {
  if (k.value == null) return { v: '–', u: '' };
  if (k.unit === 'INR') return { v: inr(k.value), u: '' };
  return { v: num(k.value, k.unit === '%' ? 2 : k.unit === 'kWh/MT' ? 1 : 0), u: k.unit };
}

const PERIODS: [number, MessageKey][] = [[1, 'Today'], [7, '7D'], [30, '30D']];

export function Dashboard() {
  const brand = useQuery({ queryKey: ['branding-shell'], queryFn: () => api.get<Branding>('/api/v1/branding'), staleTime: 300_000 });
  const { api } = useAuth();
  const { plantId } = usePlant();
  const { t, tl, ts } = useI18n();
  const [days, setDays] = useState(30);
  const q = useQuery({ queryKey: ['dashboard', plantId, days], queryFn: () => api.get<D>(`/api/v1/dashboard?plantId=${plantId}&days=${days}`), enabled: !!plantId, refetchInterval: 60_000 });
  const d = q.data;
  const alerts = useQuery({ queryKey: ['alerts', plantId], queryFn: () => api.get<AlertRow[]>(`/api/v1/reports/plants/${plantId}/alerts`), enabled: !!plantId, refetchInterval: 120_000 });
  const urgent = (alerts.data ?? []).filter((a) => a.severity === 'HIGH').length;

  const tiles: [MessageKey, string | number, MessageKey, string][] = d ? [
    ['Vehicles today', num(d.gate.arrived), 'arrived', '/gate'], ['In yard', num(d.gate.inYard), 'waiting / working', '/gate'], ['Rejected', num(d.gate.rejected), 'at quality', '/gate'],
    ['Unloaded', num(d.gate.unloaded), 'weighed in', '/gate'], ['Exited', num(d.gate.exited), 'gate pass', '/gate'], ['Paddy received', `${num(d.gate.receivedMt, 1)} MT`, 'net today', '/gate'],
    ['Stock value', inr(d.money.stockValue), 'all godowns', '/stock'], ['Payables', inr(d.money.payables), 'paddy bills due', '/purchase'],
  ] : [];

  return (
    <>
      <PageHead eyebrow={t('Plant overview')} title={t('Plant performance')} sub={d ? (days === 1 ? t('Last day against the day before') : t('Last {days} days against the period before', { days })) : undefined}
        actions={<div className="segctl" role="group" aria-label={t('Period')}>{PERIODS.map(([v, l]) => <button key={v} className={days === v ? 'on' : ''} aria-pressed={days === v} onClick={() => setDays(v)}>{t(l)}</button>)}</div>} />
      {q.isError && <div className="notice bad">{ts((q.error as Error).message)}</div>}
      {(alerts.data ?? []).length > 0 && (
        <div className={`notice ${urgent > 0 ? 'bad' : ''}`} style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 12 }}>
          <span>{urgent > 0 ? t('Needs your attention: {n} ({u} urgent)', { n: alerts.data!.length, u: urgent }) : t('Needs your attention: {n}', { n: alerts.data!.length })}
            {' · '}<b>{t(ALERT_TITLE[alerts.data![0].code] ?? 'Attention')}</b></span>
          <Link className="btn sm" to="/reports">{t('Owner’s report')}</Link>
        </div>)}
      {!d ? (!q.isError && <div className="grid g6">{Array.from({ length: 6 }, (_, i) => <Skeleton key={i} />)}</div>) : (
        <>
          <div className="grid g6">
            {(brand.data?.dashboardTiles ? brand.data.dashboardTiles.map((key) => d.kpis.find((k) => k.key === key)).filter((k): k is (typeof d.kpis)[number] => !!k) : d.kpis).map((k) => {
              const { v, u } = valueOf(k);
              const foot = k.target != null ? `${tl(k.targetLabel ?? 'Target').toLowerCase()} ${k.goodWhen === 'down' ? '≤ ' : ''}${num(k.target)}` : t('vs prev');
              return <Kpi key={k.key} label={tl(k.label)} value={v} unit={u} change={k.changePct} goodWhen={k.goodWhen} foot={foot} meter={meterFor(k, tl, t)} />;
            })}
          </div>

          <div className="card mt" style={{ padding: '14px 6px' }}>
            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(120px, 1fr))', rowGap: 10 }}>
              {tiles.map(([l, v, s, to]) => (
                <Link key={l} to={to} style={{ padding: '4px 14px', borderLeft: '1px solid var(--edge)', color: 'inherit' }}>
                  <div className="lbl" style={{ font: '700 10.5px/16px var(--font)', letterSpacing: '.12em', textTransform: 'uppercase', color: 'var(--muted)' }}>{t(l)}</div>
                  <div style={{ font: '600 22px/1.2 var(--font)' }}>{v}</div><div className="muted" style={{ fontSize: 12 }}>{t(s)}</div>
                </Link>
              ))}
            </div>
          </div>

          <div className="grid g21 mt">
            <Card title={t('Needs attention')} sub={t('Exceptions across the plant, most serious first')}>
              {d.attention.length === 0 ? <p className="muted">{t('Nothing needs attention.')}</p> : (
                <div className="list">{[...d.attention].sort((a, b) => (a.severity === b.severity ? 0 : a.severity === 'critical' ? -1 : 1)).map((a, i) => (
                  <Link key={i} to={a.link} className="li" style={{ color: 'inherit' }}>
                    <div style={{ display: 'flex', gap: 10 }}><Icon name={a.severity === 'critical' ? 'alert' : 'warn'} style={{ color: a.severity === 'critical' ? 'var(--bad)' : 'var(--warn)', flex: 'none', marginTop: 2 }} />
                      <div><div className="t">{ts(a.title)}</div><div className="d">{ts(a.detail)}</div></div></div>
                    <Chip tone={a.severity === 'critical' ? 'bad' : 'warn'}>{a.severity === 'critical' ? t('Critical') : t('Attention')}</Chip>
                  </Link>))}</div>)}
            </Card>
            <Card title={t('Stock value')} sub={t('Share by item at current rates')}>
              {d.stock.length === 0 ? <p className="muted">{t('No stock yet.')}</p>
                : <Donut size={140} center={inr(d.money.stockValue)} centerSub={t('total')} items={d.stock.map((s, i) => ({ label: s.item, value: Number(s.value), colour: `var(--c${(i % 6) + 1})` }))} />}
            </Card>
          </div>

          <div className="grid g2 mt">
            <Card title={t('Lots and mass balance')} sub={t('Paddy in = outputs + declared moisture loss; more than 0.5% unaccounted is an exception')}>
              {d.lots.length === 0 ? <p className="muted">{t('No lots in this period.')}</p> : (
                <div className="tblwrap"><table className="tbl"><thead><tr><th>{t('Lot')}</th><th>{t('Status')}</th><th className="num">{t('Head rice %')}</th><th className="num">{t('Outturn %')}</th><th className="num">{t('Unaccounted %')}</th><th /></tr></thead>
                  <tbody>{d.lots.map((l) => <tr key={l.lotNo}><td><b>{l.lotNo}</b></td><td>{l.status === 'OPEN' ? t('Open') : l.status === 'CLOSED' ? t('Closed') : l.status}</td><td className="num">{num(l.headRicePct, 2)}</td><td className="num">{num(l.outturnPct, 2)}</td>
                    <td className="num" style={{ color: l.massBalanceException ? 'var(--bad)' : undefined, fontWeight: l.massBalanceException ? 700 : 400 }}>{num(l.unaccountedPct, 2)}</td>
                    <td>{l.massBalanceException ? <Chip tone="bad">{t('Exception')}</Chip> : <Chip tone="ok">{t('Balanced')}</Chip>}</td></tr>)}</tbody></table></div>)}
            </Card>
            <Card title={t('Stock by item')} sub={t('Book stock from the ledger, MT')}>
              <StatBars format={(v) => `${num(v, 1)} MT`} items={d.stock.map((s, i) => ({ label: s.item, value: Number(s.qtyMt), colour: `var(--c${(i % 6) + 1})` }))} />
            </Card>
          </div>
        </>
      )}
    </>
  );
}
