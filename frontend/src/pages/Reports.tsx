import { useQuery } from '@tanstack/react-query';
import { Fragment, useState } from 'react';
import { Link } from 'react-router-dom';
import type { AlertRow, DailySummaryView, LotMarginRow } from '../api/types';
import { useAuth } from '../auth/auth';
import { Card, Chip, Kpi, Skeleton, useToast } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import type { MessageKey } from '../i18n/messages';
import { can, navFor, type Page } from '../lib/access';
import { date, inr, num, rupees } from '../lib/format';
import { PageHead, usePlant } from '../shell/Shell';

/** Titles read the same for one or many; the count and amount are shown beside them. */
export const ALERT_TITLE: Record<string, MessageKey> = {
  RECEIVABLE_OVER_90: 'Invoices unpaid for over 90 days', RECEIVABLE_61_90: 'Invoices unpaid for 61–90 days', CREDIT_OVER_LIMIT: 'Customers over their credit limit',
  PAYMENTS_PENDING: 'Payments waiting for approval', COUNTS_PENDING: 'Stock counts waiting for approval', MANUAL_WEIGHTS_PENDING: 'Manual weights waiting for approval',
  QUOTATIONS_WAITING: 'Quotations waiting more than 2 days', QC_HOLDS: 'Lots on QC hold', MASS_BALANCE_EXCEPTIONS: 'Lots closed outside mass balance this week',
  WEIGHBRIDGE_SILENT: 'Weighbridges with no signed reading in 24 hours', STOCK_OVER_180: 'Stock older than 180 days', BELOW_MINIMUM: 'Items below minimum stock',
  CMR_AT_RISK: 'CMR agreements at risk of missing the deadline', CMR_RESULTS_PENDING: 'CMR notes without the depot’s result after a week',
  STATUTORY_OVERDUE: 'Statutory certificates expired or missing (boiler, weighbridge)', STATUTORY_DUE_SOON: 'Statutory certificates expiring within a week',
  MAINTENANCE_OVERDUE: 'Machine upkeep overdue', MACHINES_STOPPED: 'Machines stopped now',
  ENERGY_UNUSUAL_DAY: 'Unusual energy use yesterday', ENERGY_METERS_NOT_READ: 'Energy meters not read',
  WAGE_SHEETS_TO_APPROVE: 'Wage sheets waiting for approval', NOTES_TO_APPROVE: 'Credit and debit notes waiting for approval',
};
const SEV_TONE = { HIGH: 'bad', MEDIUM: 'warn', LOW: 'mute' } as const;
const SEV_LABEL: Record<string, MessageKey> = { HIGH: 'Urgent', MEDIUM: 'Attention', LOW: 'For information' };
const today = () => new Date(Date.now() + 5.5 * 3600e3).toISOString().slice(0, 10);

export function AlertList({ alerts, limit }: { alerts: AlertRow[]; limit?: number }) {
  const { t } = useI18n();
  const { me } = usePlant();
  const open = navFor(me.roles);
  if (alerts.length === 0) return <p className="muted">{t('Nothing needs your attention.')}</p>;
  return (
    <div className="tblwrap"><table className="tbl">
      <tbody>{alerts.slice(0, limit ?? alerts.length).map((a) => (
        <tr key={a.code}><td style={{ width: 110 }}><Chip tone={SEV_TONE[a.severity]}>{t(SEV_LABEL[a.severity])}</Chip></td>
          <td><b>{t(ALERT_TITLE[a.code] ?? 'Attention')}</b></td>
          <td className="num">{a.quantityMt != null ? `${num(Number(a.quantityMt), 1)} MT · ` : ''}{num(a.count)}</td>
          <td className="num">{a.amount != null && Number(a.amount) > 0 ? inr(Number(a.amount)) : ''}</td>
          <td style={{ width: 1, whiteSpace: 'nowrap' }}>{open.includes(a.page as Page) && <Link className="btn sm" to={`/${a.page}`}>{t('Open')}</Link>}</td></tr>))}</tbody>
    </table></div>
  );
}

interface GradeYield { variety: string; lots: number; inputKg: number; grades: { item: string; name: string | null; grade: string | null; fraction: string; kg: number; pct: number }[] }

export function Reports() {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const [day, setDay] = useState(today());
  const [period, setPeriod] = useState({ from: today().slice(0, 8) + '01', to: today() });
  const daily = useQuery({ queryKey: ['daily', plantId, day], queryFn: () => api.get<{ summary: DailySummaryView; text: string }>(`/api/v1/reports/plants/${plantId}/daily?date=${day}`), enabled: !!plantId });
  const gradeYield = useQuery({ queryKey: ['grade-yield', plantId, period.from, period.to], queryFn: () => api.get<GradeYield[]>(`/api/v1/reports/plants/${plantId}/grade-yield?from=${period.from}&to=${period.to}`) });
  const margins = useQuery({ queryKey: ['lot-margins', plantId, period.from, period.to], queryFn: () => api.get<LotMarginRow[]>(`/api/v1/reports/plants/${plantId}/lot-margins?from=${period.from}&to=${period.to}`),
    enabled: !!plantId && can(me.roles, 'ACCOUNTS', 'VIEW') });
  const s = daily.data?.summary;
  const copy = async () => { try { await navigator.clipboard.writeText(daily.data?.text ?? ''); toast(t('Message copied')); } catch { toast(t('Copy failed; select the text instead'), true); } };
  const rows = margins.data ?? [];
  const complete = rows.filter((r) => r.complete);
  const totalMargin = complete.reduce((a, r) => a + Number(r.margin), 0), totalInput = complete.reduce((a, r) => a + Number(r.inputQtl), 0);
  return (
    <>
      <PageHead eyebrow={t('Overview')} title={t('Owner’s report')} sub={t('What needs a decision, the day in one message, and what each lot earned')} />
      {daily.isError && <div className="notice bad">{ts((daily.error as Error).message)}</div>}
      <Card title={t('Needs your attention')}>{daily.isLoading ? <Skeleton /> : <AlertList alerts={s?.alerts ?? []} />}</Card>

      <div className="grid g21 mt">
        <Card title={t('The day')} right={<input type="date" aria-label={t('Date')} value={day} max={today()} onChange={(e) => setDay(e.target.value)} style={{ width: 'auto' }} />}>
          {!s ? <Skeleton /> : (
            <div className="grid g3">
              <Kpi icon="truck" label={t('Paddy in')} value={num(Number(s.paddyReceivedMt), 1)} unit="MT" foot={t('Trucks: {n} · {value}', { n: s.trucksIn, value: inr(Number(s.purchaseValue)) })} />
              <Kpi icon="production" label={t('Milled')} value={num(Number(s.paddyMilledMt), 1)} unit="MT" foot={s.headRiceYieldPct != null ? t('Head rice {pct}%', { pct: num(Number(s.headRiceYieldPct), 1) }) : t('Rice {mt} MT', { mt: num(Number(s.riceProducedMt), 1) })} />
              <Kpi icon="stock" label={t('Dispatched')} value={num(Number(s.dispatchedMt), 1)} unit="MT" foot={t('Invoiced {value}', { value: inr(Number(s.invoiced)) })} />
              <Kpi icon="bill" label={t('Received')} value={inr(Number(s.received))} foot={t('Cash {value}', { value: inr(Number(s.cashIn)) })} />
              <Kpi icon="bill" label={t('Paid out')} value={inr(Number(s.paid))} foot={t('Cash {value}', { value: inr(Number(s.cashOut)) })} />
              <Kpi icon="warn" label={t('Waiting for you')} value={num(s.alerts.length)} foot={t('Urgent: {n}', { n: s.alerts.filter((a) => a.severity === 'HIGH').length })} />
            </div>)}
        </Card>
        <Card title={t('Daily message')} sub={t('Copy it, or send it on WhatsApp')}>
          {!daily.data ? <Skeleton /> : (<>
            <pre data-testid="daily-text" style={{ whiteSpace: 'pre-wrap', fontFamily: 'inherit', fontSize: 13, margin: 0, padding: 12, background: 'var(--wash, rgba(0,0,0,.03))', border: '1px solid var(--edge)' }}>{daily.data.text}</pre>
            <div className="actions mt"><button className="btn" onClick={copy}>{t('Copy')}</button>
              <a className="btn primary" href={`https://wa.me/?text=${encodeURIComponent(daily.data.text)}`} target="_blank" rel="noreferrer">{t('Send on WhatsApp')}</a></div>
          </>)}
        </Card>
      </div>

      {can(me.roles, 'ACCOUNTS', 'VIEW') && (
        <Card className="mt" title={t('Margin per milling lot')} sub={t('Outputs at recent selling prices against paddy at recent landed cost, before processing costs')}
          right={<div style={{ display: 'flex', gap: 8 }}>
            <input type="date" aria-label={t('From')} value={period.from} max={period.to} onChange={(e) => setPeriod({ ...period, from: e.target.value })} style={{ width: 'auto' }} />
            <input type="date" aria-label={t('To')} value={period.to} min={period.from} onChange={(e) => setPeriod({ ...period, to: e.target.value })} style={{ width: 'auto' }} /></div>}>
          {margins.isError ? <div className="notice bad">{ts((margins.error as Error).message)}</div> : margins.isLoading ? <Skeleton /> : rows.length === 0 ? <p className="muted">{t('No milling lot closed in this period.')}</p> : (<>
            {complete.length > 0 && <div className="notice">{t('Lots with full prices: {n} · margin {value} ({perQtl} per quintal of paddy)', { n: complete.length, value: rupees(totalMargin), perQtl: rupees(totalInput > 0 ? totalMargin / totalInput : 0) })}</div>}
            <div className="tblwrap mt"><table className="tbl">
              <thead><tr><th>{t('Lot')}</th><th className="num">{t('Paddy (qtl)')}</th><th className="num">{t('Paddy cost')}</th><th className="num">{t('Output value')}</th><th className="num">{t('Margin')}</th><th className="num">%</th><th className="num">{t('Per qtl paddy')}</th></tr></thead>
              <tbody>{rows.map((r) => {
                const missing = r.missingPrices ?? [];
                const partial = !r.custody && !r.complete;
                return (<Fragment key={r.lotId}>
                  <tr style={partial ? { borderBottom: 'none' } : undefined}><td style={{ whiteSpace: 'nowrap' }}><b>{r.lotNo}</b><div className="muted" style={{ fontSize: 12 }}>{r.variety ?? '–'} · {date(r.closedAt)}</div></td>
                    <td className="num">{num(Number(r.inputQtl), 1)}</td>
                    {r.custody ? <td colSpan={5}><Chip tone="mute">{t('Custody paddy: no margin for the mill')}</Chip></td> : (<>
                      <td className="num">{r.paddyCost != null ? rupees(Number(r.paddyCost)) : '–'}</td>
                      <td className="num">{partial ? '–' : rupees(Number(r.outputValue ?? 0))}</td>
                      <td className="num" style={r.margin != null && Number(r.margin) < 0 ? { color: 'var(--bad)', fontWeight: 600 } : undefined}>{r.margin != null ? <b>{rupees(Number(r.margin))}</b> : '–'}</td>
                      <td className="num">{r.marginPct != null ? num(Number(r.marginPct), 2) : '–'}</td>
                      <td className="num">{r.marginPerQtlPaddy != null ? rupees(Number(r.marginPerQtlPaddy)) : '–'}</td></>)}
                  </tr>
                  {partial && <tr><td colSpan={7} style={{ paddingTop: 0 }}>
                    {r.paddyCost == null && <><Chip tone="warn">{t('No recent purchase cost')}</Chip>{' '}</>}
                    {missing.length > 0 && <Chip tone="warn">{t('Needs a price for {items}', { items: missing.join(', ') })}</Chip>}</td></tr>}
                </Fragment>);
              })}</tbody>
            </table></div></>)}
        </Card>)}
        <Card className="mt" title={t('Grade-wise yield')} sub={t('Each output grade as a share of the paddy milled, for milling lots closed in the period.')}>
          {!gradeYield.data ? <Skeleton /> : gradeYield.data.length === 0 ? <p className="muted">{t('No milling lots closed in this period.')}</p> : gradeYield.data.map((v) => (
            <div key={v.variety} className="mt">
              <b>{v.variety}</b> <span className="muted">· {t('{n} lots, {mt} MT paddy', { n: String(v.lots), mt: num(Number(v.inputKg) / 1000, 1) })}</span>
              <div className="tblwrap"><table className="tbl"><tbody>{v.grades.map((g) => (
                <tr key={g.item} data-testid={`grade-${v.variety}-${g.item}`}><td>{g.name ?? g.item}</td>
                  <td style={{ width: '45%' }}><div style={{ background: 'var(--blue-050)', height: 8, borderRadius: 4 }}><div style={{ width: `${Math.min(100, Number(g.pct))}%`, background: 'var(--blue)', height: 8, borderRadius: 4 }} /></div></td>
                  <td className="num">{num(Number(g.pct), 1)}%</td><td className="num muted">{num(Number(g.kg))} kg</td></tr>))}</tbody></table></div>
            </div>))}
        </Card>
    </>
  );
}
