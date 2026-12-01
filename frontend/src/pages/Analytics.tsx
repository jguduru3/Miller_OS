import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { useAuth } from '../auth/auth';
import { Card, Skeleton } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import type { MessageKey } from '../i18n/messages';
import { num } from '../lib/format';
import { PageHead, usePlant } from '../shell/Shell';

type Week = { week: string; arrivals_mt: number; paddy_cost_per_qtl: number | null; milled_mt: number; head_yield_pct: number | null; dispatch_value: number;
  rice_price_per_qtl: number | null; kwh_per_mt: number | null };
interface Fc { arrivals: { enough: boolean; weeksOfHistory: number; trendPerWeek: number; note: string; points: { week: string; arrivals_mt: number; low: number; high: number }[] };
  paddyStockMt: number; dailyMilledMt: number; daysOfCover: number | null }
interface PerfRow { name: string; lots: number; input_mt: number; head_yield_pct: number | null; mt_per_hour: number | null }
const istDay = (o = 0) => new Date(Date.now() + 5.5 * 3600e3 + o * 864e5).toISOString().slice(0, 10);

/** A small line chart in SVG: the series, gaps where a week has no value, and an optional shaded range after it. */
function Line({ values, band, height = 70 }: { values: (number | null)[]; band?: { low: number; high: number; v: number }[]; height?: number }) {
  const all = [...values.filter((v): v is number => v != null), ...(band ?? []).flatMap((b) => [b.low, b.high])];
  if (all.length === 0) return <div className="muted" style={{ height, fontSize: 12 }}>—</div>;
  const n = values.length + (band?.length ?? 0), w = 300, max = Math.max(...all), min = Math.min(0, ...all), span = max - min || 1;
  const x = (i: number) => (i * w) / Math.max(1, n - 1), y = (v: number) => height - 4 - ((v - min) * (height - 8)) / span;
  let d = '', pen = false;
  values.forEach((v, i) => { if (v == null) { pen = false; return; } d += `${pen ? 'L' : 'M'}${x(i).toFixed(1)},${y(v).toFixed(1)} `; pen = true; });
  const off = values.length;
  const area = band?.length ? `M${band.map((b, i) => `${x(off + i).toFixed(1)},${y(b.high).toFixed(1)}`).join(' L')} L${[...band].reverse().map((b, i) => `${x(off + band.length - 1 - i).toFixed(1)},${y(b.low).toFixed(1)}`).join(' L')} Z` : '';
  const fline = band?.length ? band.map((b, i) => `${i ? 'L' : 'M'}${x(off + i).toFixed(1)},${y(b.v).toFixed(1)}`).join(' ') : '';
  return (
    <svg viewBox={`0 0 ${w} ${height}`} width="100%" height={height} role="img" preserveAspectRatio="none">
      {area && <path d={area} fill="var(--blue-050)" />}
      <path d={d} fill="none" stroke="var(--blue)" strokeWidth="2" vectorEffect="non-scaling-stroke" />
      {fline && <path d={fline} fill="none" stroke="var(--blue)" strokeWidth="2" strokeDasharray="4 3" vectorEffect="non-scaling-stroke" />}
    </svg>);
}

const SERIES: [keyof Week, MessageKey, string][] = [['arrivals_mt', 'Paddy arrivals', 'MT'], ['milled_mt', 'Paddy milled', 'MT'], ['head_yield_pct', 'Head rice yield', '%'],
  ['paddy_cost_per_qtl', 'Paddy cost', '₹/qtl'], ['rice_price_per_qtl', 'Rice selling price', '₹/qtl'], ['kwh_per_mt', 'Energy per tonne', 'kWh/MT']];

export function Analytics() {
  const { api } = useAuth();
  const { plantId } = usePlant();
  const { t } = useI18n();
  const [period, setPeriod] = useState({ from: istDay(-30), to: istDay(0) });
  const trends = useQuery({ queryKey: ['an-trends', plantId], queryFn: () => api.get<Week[]>(`/api/v1/analytics/plants/${plantId}/trends?weeks=26`) });
  const fc = useQuery({ queryKey: ['an-forecast', plantId], queryFn: () => api.get<Fc>(`/api/v1/analytics/plants/${plantId}/forecast`) });
  const perf = useQuery({ queryKey: ['an-perf', plantId, period], queryFn: () => api.get<{ byShift: PerfRow[]; byMachine: PerfRow[] }>(`/api/v1/analytics/plants/${plantId}/performance?from=${period.from}&to=${period.to}`) });
  const weeks = trends.data ?? [];
  const recent = weeks.slice(-12).map((w) => Number(w.arrivals_mt));
  const table = (rows: PerfRow[], label: MessageKey) => (
    <div className="tblwrap"><table className="tbl"><thead><tr><th>{t(label)}</th><th className="num">{t('Lots')}</th><th className="num">MT</th><th className="num">{t('Head rice yield')}</th><th className="num">{t('MT per hour')}</th></tr></thead>
      <tbody>{rows.map((r) => <tr key={r.name} data-testid={`perf-${r.name}`}><td>{label === 'Shift' ? t('Shift {s}', { s: r.name }) : r.name}</td><td className="num">{r.lots}</td><td className="num">{num(Number(r.input_mt), 1)}</td>
        <td className="num">{r.head_yield_pct != null ? `${num(Number(r.head_yield_pct), 1)}%` : '—'}</td><td className="num">{r.mt_per_hour != null ? num(Number(r.mt_per_hour), 2) : '—'}</td></tr>)}</tbody></table></div>);
  return (
    <>
      <PageHead eyebrow={t('Overview')} title={t('Analytics')} sub={t('Trends, forecasts and performance from what the mill already records. Weeks run Monday to Sunday.')} />
      <div className="grid2">
        <Card title={t('Paddy arrivals: next 4 weeks')} sub={t('Forecast from your own weekly arrivals, with an 80% range; the dashed line is the forecast.')}>
          {!fc.data ? <Skeleton /> : !fc.data.arrivals.enough ? <div className="notice" data-testid="forecast-note">{fc.data.arrivals.note} ({t('Weeks of history: {n}', { n: String(fc.data.arrivals.weeksOfHistory) })})</div> : <>
            <Line values={recent} band={fc.data.arrivals.points.map((p) => ({ low: p.low, high: p.high, v: p.arrivals_mt }))} height={110} />
            <table className="tbl mt"><tbody>{fc.data.arrivals.points.map((p) => <tr key={p.week}><td>{t('Week of {date}', { date: p.week })}</td>
              <td className="num"><b>{num(p.arrivals_mt, 1)} MT</b></td><td className="num muted">{num(p.low, 1)}–{num(p.high, 1)}</td></tr>)}</tbody></table></>}
        </Card>
        <Card title={t('Paddy cover')} sub={t('How long the paddy in stock lasts at the last 14 days’ milling. Custody (CMR) paddy is not counted.')}>
          {!fc.data ? <Skeleton /> : <div data-testid="cover">
            <div style={{ fontSize: 34, fontWeight: 600 }}>{fc.data.daysOfCover != null ? t('{n} days', { n: num(fc.data.daysOfCover, 1) }) : '—'}</div>
            <div className="muted">{t('{stock} MT in stock, milling {rate} MT a day', { stock: num(Number(fc.data.paddyStockMt), 1), rate: num(fc.data.dailyMilledMt, 1) })}</div></div>}
        </Card>
      </div>
      <Card className="mt" title={t('Weekly trends')} sub={t('The last 26 weeks; the figure is the latest week against the 4 weeks before it.')}>
        {!trends.data ? <Skeleton /> : <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(260px, 1fr))', gap: 16 }}>
          {SERIES.map(([k, label, unit]) => {
            const vals = weeks.map((w) => (w[k] == null ? null : Number(w[k]))), last = [...vals].reverse().find((v) => v != null) ?? null;
            const prev = vals.slice(-5, -1).filter((v): v is number => v != null), avg = prev.length ? prev.reduce((a, b) => a + b, 0) / prev.length : null;
            return <div key={k} data-testid={`trend-${k}`}><div className="muted" style={{ fontSize: 12 }}>{t(label)}</div>
              <div><b>{last != null ? `${num(last, unit === '₹/qtl' ? 0 : 1)} ${unit}` : '—'}</b>{last != null && avg ? <span className="muted" style={{ fontSize: 12 }}> · {t('4-week average {v}', { v: num(avg, unit === '₹/qtl' ? 0 : 1) })}</span> : null}</div>
              <Line values={vals} /></div>;
          })}</div>}
      </Card>
      <Card className="mt" title={t('Performance')} right={<div className="actions"><input type="date" aria-label={t('From')} value={period.from} onChange={(e) => setPeriod({ ...period, from: e.target.value })} style={{ width: 'auto' }} />
        <input type="date" aria-label={t('To')} value={period.to} onChange={(e) => setPeriod({ ...period, to: e.target.value })} style={{ width: 'auto' }} /></div>}
        sub={t('Closed milling lots: shift by the time the lot opened (A 06–14, B 14–22, C 22–06); machine as recorded on the lot.')}>
        {!perf.data ? <Skeleton /> : perf.data.byShift.length === 0 ? <p className="muted">{t('No milling lots closed in this period.')}</p> : <div className="grid2">{table(perf.data.byShift, 'Shift')}{table(perf.data.byMachine, 'Machine')}</div>}
      </Card>
    </>
  );
}
