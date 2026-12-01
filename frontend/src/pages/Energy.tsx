import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import type { EnergyMeterRow, EnergySummary } from '../api/types';
import { useAuth } from '../auth/auth';
import { Card, Chip, Kpi, Skeleton, useToast } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import type { MessageKey } from '../i18n/messages';
import { can } from '../lib/access';
import { date, inr, num, rupees } from '../lib/format';
import { PageHead, usePlant } from '../shell/Shell';

const KIND_LABEL: Record<string, MessageKey> = { GRID: 'Grid', SOLAR: 'Solar', DG: 'Diesel generator' };
const FLAG: Record<string, [MessageKey, 'bad' | 'warn' | 'mute']> = {
  HIGH_INTENSITY: ['Over 20% above the usual kWh per tonne', 'bad'], IDLE_CONSUMPTION: ['Power used with no milling', 'warn'],
  DG_INEFFICIENT: ['Generator below 2.5 kWh per litre', 'warn'], NO_READING: ['No meter reading', 'mute'] };
const day = (n = 0) => new Date(Date.now() + 5.5 * 3600e3 + n * 864e5).toISOString().slice(0, 10);
const PERIODS: [number, MessageKey][] = [[7, '7 days'], [30, '30 days']];

export function Energy() {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  const [days, setDays] = useState(7);
  const s = useQuery({ queryKey: ['energy', plantId, days], queryFn: () => api.get<EnergySummary>(`/api/v1/energy/plants/${plantId}/summary?from=${day(-(days - 1))}&to=${day()}`), enabled: !!plantId });
  const meters = useQuery({ queryKey: ['meters', plantId], queryFn: () => api.get<EnergyMeterRow[]>(`/api/v1/energy/plants/${plantId}/meters`), enabled: !!plantId });
  const post = useMutation({ mutationFn: ({ path, body }: { path: string; body: unknown }) => api.post<Record<string, unknown>>(path, body),
    onSuccess: () => ['energy', 'meters', 'alerts', 'dashboard'].forEach((k) => qc.invalidateQueries({ queryKey: [k] })), onError: (e: Error) => toast(ts(e.message), true) });
  const [read, setRead] = useState<{ m: EnergyMeterRow; date: string; register: string; litres: string } | null>(null);
  const [nm, setNm] = useState({ code: '', kind: 'GRID', consumerNo: '', multiplier: '1', openingKwh: '' });
  const [rep, setRep] = useState<{ m: EnergyMeterRow; reason: string; newCode: string; multiplier: string; openingKwh: string } | null>(null);
  const tot = s.data?.totals;
  const active = (meters.data ?? []).filter((m) => m.status === 'ACTIVE');
  const over = tot?.kwhPerMt != null && Number(tot.kwhPerMt) > Number(tot.targetKwhPerMt);
  return (
    <>
      <PageHead eyebrow={t('Operations')} title={t('Energy')} sub={t('Meter readings, units per tonne of paddy, cost at your tariff, and unusual days')}
        actions={<div className="segctl" role="group" aria-label={t('Period')}>{PERIODS.map(([v, l]) => <button key={v} className={days === v ? 'on' : ''} aria-pressed={days === v} onClick={() => setDays(v)}>{t(l)}</button>)}</div>} />
      {s.isError && <div className="notice bad">{ts((s.error as Error).message)}</div>}
      {(s.data?.metersNotRead ?? []).length > 0 && <div className="notice">{t('Meters not read since before yesterday: {codes}', { codes: s.data!.metersNotRead.map((m) => m.code).join(', ') })}</div>}
      {!tot ? <Skeleton /> : (
        <div className="grid g4">
          <Kpi icon="bolt" label={t('kWh per tonne')} value={tot.kwhPerMt != null ? num(Number(tot.kwhPerMt), 1) : '–'} foot={t('target {n}', { n: num(Number(tot.targetKwhPerMt), 0) })}
            meter={tot.kwhPerMt != null ? { value: Number(tot.kwhPerMt), max: Math.max(Number(tot.kwhPerMt), Number(tot.targetKwhPerMt)) * 1.25, target: Number(tot.targetKwhPerMt), caption: t('target'), colour: over ? 'var(--bad)' : 'var(--blue)' } : undefined} />
          <Kpi icon="bill" label={t('Energy cost')} value={inr(Number(tot.cost.total))} foot={tot.cost.perMt != null ? t('{value} per tonne milled', { value: rupees(Number(tot.cost.perMt)) }) : t('no milling in the period')} />
          <Kpi icon="sun" label={t('Solar share')} value={tot.solarSharePct != null ? `${num(Number(tot.solarSharePct), 1)}%` : '–'} foot={t('{kwh} kWh from solar', { kwh: num(Number(tot.solarKwh), 0) })} />
          <Kpi icon="truck" label={t('Diesel')} value={`${num(Number(tot.dieselLitres), 0)} L`} foot={t('{kwh} kWh from the generator', { kwh: num(Number(tot.dgKwh), 0) })} />
        </div>)}
      {tot && <p className="muted" style={{ fontSize: 12 }}>{t('Cost: grid {grid} + demand charge {demand} + diesel {diesel}', { grid: inr(Number(tot.cost.gridCost)), demand: inr(Number(tot.cost.demandCost)), diesel: inr(Number(tot.cost.dieselCost)) })}</p>}

      <Card className="mt" title={t('Day by day')} sub={t('Unusual days are judged against the mill’s own previous 14 days')}>
        {!s.data ? <Skeleton /> : s.data.days.length === 0 ? <p className="muted">{t('No readings in this period.')}</p> : (
          <div className="tblwrap"><table className="tbl">
            <thead><tr><th>{t('Date')}</th><th className="num">{t('Grid')}</th><th className="num">{t('Solar')}</th><th className="num">{t('Generator')}</th><th className="num">{t('Paddy milled')}</th><th className="num">{t('kWh per tonne')}</th><th /></tr></thead>
            <tbody>{[...s.data.days].reverse().map((d) => (
              <tr key={d.date}><td>{date(d.date)}</td><td className="num">{num(Number(d.gridKwh), 0)}</td><td className="num">{num(Number(d.solarKwh), 0)}</td>
                <td className="num">{Number(d.dgKwh) > 0 ? `${num(Number(d.dgKwh), 0)} · ${num(Number(d.dieselLitres), 0)} L` : '–'}</td>
                <td className="num">{Number(d.milledMt) > 0 ? `${num(Number(d.milledMt), 1)} MT` : '–'}</td>
                <td className="num"><b>{d.kwhPerMt != null ? num(Number(d.kwhPerMt), 1) : '–'}</b></td>
                <td>{d.flags.map((f) => <Chip key={f} tone={FLAG[f]?.[1] ?? 'mute'}>{t(FLAG[f]?.[0] ?? 'Attention')}</Chip>)}</td></tr>))}</tbody>
          </table></div>)}
      </Card>

      <Card className="mt" title={t('Meters')}>
        {!meters.data ? <Skeleton /> : active.length === 0 ? <p className="muted">{t('No meters registered yet.')}</p> : (
          <div className="tblwrap"><table className="tbl">
            <thead><tr><th>{t('Meter')}</th><th className="num">{t('Multiplying factor')}</th><th>{t('Last reading')}</th><th /></tr></thead>
            <tbody>{active.map((m) => (
              <tr key={m.id}><td><b>{m.code}</b> · {t(KIND_LABEL[m.kind])}{m.consumerNo && <div className="muted" style={{ fontSize: 12 }}>{t('Consumer no.')} {m.consumerNo}</div>}</td>
                <td className="num">{num(Number(m.multiplier), Number(m.multiplier) % 1 ? 2 : 0)}</td>
                <td className="muted">{m.lastReadingDate ? `${date(m.lastReadingDate)} · ${num(Number(m.lastRegisterKwh), 1)}` : t('opening {n}', { n: num(Number(m.openingKwh), 1) })}</td>
                <td style={{ whiteSpace: 'nowrap' }}>{can(me.roles, 'ENERGY', 'CREATE') && <button className="btn sm primary" onClick={() => setRead({ m, date: day(), register: '', litres: '' })}>{t('Read')}</button>}{' '}
                  {can(me.roles, 'ENERGY', 'APPROVE') && <button className="btn sm" onClick={() => setRep({ m, reason: '', newCode: `${m.code}B`, multiplier: String(m.multiplier), openingKwh: '' })}>{t('Replace')}</button>}</td></tr>))}</tbody>
          </table></div>)}
        {read && (
          <form className="formgrid mt" onSubmit={(e) => { e.preventDefault(); post.mutate({ path: `/api/v1/energy/meters/${read.m.id}/readings`, body: { readingDate: read.date, registerKwh: Number(read.register), dieselLitres: read.m.kind === 'DG' && read.litres ? Number(read.litres) : null } },
            { onSuccess: (r) => { toast(t('{code}: {kwh} kWh since the last reading', { code: read.m.code, kwh: num(Number(r.kwh), 0) })); setRead(null); } }); }}>
            <div className="eyebrow" style={{ gridColumn: '1 / -1' }}>{read.m.code} · {t(KIND_LABEL[read.m.kind])}</div>
            <label className="f">{t('Date')}<input required type="date" max={day()} value={read.date} onChange={(e) => setRead({ ...read, date: e.target.value })} /></label>
            <label className="f">{t('Register (kWh on the meter)')}<input autoFocus required type="number" min="0" step="0.1" value={read.register} onChange={(e) => setRead({ ...read, register: e.target.value })} /></label>
            {read.m.kind === 'DG' && <label className="f">{t('Diesel used since the last reading (L)')}<input type="number" min="0" step="0.1" value={read.litres} onChange={(e) => setRead({ ...read, litres: e.target.value })} /></label>}
            <div className="actions" style={{ alignSelf: 'end' }}><button className="btn primary" disabled={post.isPending}>{t('Save reading')}</button><button type="button" className="btn" onClick={() => setRead(null)}>{t('Cancel')}</button></div>
          </form>)}
        {rep && (
          <form className="formgrid mt" onSubmit={(e) => { e.preventDefault(); post.mutate({ path: `/api/v1/energy/meters/${rep.m.id}/replace`, body: { reason: rep.reason, newCode: rep.newCode, multiplier: Number(rep.multiplier), openingKwh: rep.openingKwh ? Number(rep.openingKwh) : 0 } },
            { onSuccess: (r) => { toast(t('{old} replaced by {code}', { old: rep.m.code, code: String(r.code) })); setRep(null); } }); }}>
            <label className="f" style={{ gridColumn: '1 / -1' }}>{t('Why is {code} being replaced?', { code: rep.m.code })}<input autoFocus required minLength={10} value={rep.reason} onChange={(e) => setRep({ ...rep, reason: e.target.value })} /></label>
            <label className="f">{t('New meter code')}<input required value={rep.newCode} onChange={(e) => setRep({ ...rep, newCode: e.target.value })} /></label>
            <label className="f">{t('Multiplying factor')}<input required type="number" min="0.001" step="0.001" value={rep.multiplier} onChange={(e) => setRep({ ...rep, multiplier: e.target.value })} /></label>
            <label className="f">{t('Opening register of the new meter')}<input type="number" min="0" step="0.1" value={rep.openingKwh} onChange={(e) => setRep({ ...rep, openingKwh: e.target.value })} /></label>
            <div className="actions" style={{ alignSelf: 'end' }}><button className="btn danger" disabled={post.isPending}>{t('Replace meter')}</button><button type="button" className="btn" onClick={() => setRep(null)}>{t('Cancel')}</button></div>
          </form>)}
      </Card>

      {can(me.roles, 'ENERGY', 'APPROVE') && (
        <Card className="mt" title={t('Add a meter')} sub={t('Tariff, demand charge and target are in Mill settings')}>
          <form className="formgrid" onSubmit={(e) => { e.preventDefault(); post.mutate({ path: '/api/v1/energy/meters', body: { plantId, code: nm.code, kind: nm.kind, consumerNo: nm.consumerNo || null, multiplier: Number(nm.multiplier), openingKwh: nm.openingKwh ? Number(nm.openingKwh) : 0 } },
            { onSuccess: (r) => { toast(t('Meter {code} added', { code: String(r.code) })); setNm({ code: '', kind: nm.kind, consumerNo: '', multiplier: '1', openingKwh: '' }); } }); }}>
            <label className="f">{t('Meter code')}<input required value={nm.code} onChange={(e) => setNm({ ...nm, code: e.target.value })} placeholder="HT-1" /></label>
            <label className="f">{t('Kind')}<select value={nm.kind} onChange={(e) => setNm({ ...nm, kind: e.target.value })}>{(['GRID', 'SOLAR', 'DG'] as const).map((k) => <option key={k} value={k}>{t(KIND_LABEL[k])}</option>)}</select></label>
            <label className="f">{t('Consumer no.')}<input value={nm.consumerNo} onChange={(e) => setNm({ ...nm, consumerNo: e.target.value })} /></label>
            <label className="f">{t('Multiplying factor')}<input required type="number" min="0.001" step="0.001" value={nm.multiplier} onChange={(e) => setNm({ ...nm, multiplier: e.target.value })} /></label>
            <label className="f">{t('Opening register (kWh)')}<input type="number" min="0" step="0.1" value={nm.openingKwh} onChange={(e) => setNm({ ...nm, openingKwh: e.target.value })} /></label>
            <div className="actions" style={{ alignSelf: 'end' }}><button className="btn primary" disabled={post.isPending}>{t('Add meter')}</button></div>
          </form>
        </Card>)}
    </>
  );
}
