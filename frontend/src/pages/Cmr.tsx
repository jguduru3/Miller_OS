import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import type { CmrAgreementRow, CmrDeliveryRow, LotRow, StockRow } from '../api/types';
import { useAuth } from '../auth/auth';
import { Card, Chip, Drawer, Kpi, Skeleton, useToast } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import type { MessageKey } from '../i18n/messages';
import { can } from '../lib/access';
import { date, num } from '../lib/format';
import { PageHead, usePlant } from '../shell/Shell';

const RISK_TONE = { LOW: 'ok', MEDIUM: 'warn', HIGH: 'bad' } as const;
const RISK_LABEL: Record<string, MessageKey> = { LOW: 'Low risk', MEDIUM: 'Medium risk', HIGH: 'High risk' };
const RESULT_TONE = { PENDING: 'warn', ACCEPTED: 'ok', REJECTED: 'bad', REDELIVERED: 'info' } as const;
const RESULT_LABEL: Record<string, MessageKey> = { PENDING: 'At the depot', ACCEPTED: 'Accepted', REJECTED: 'Rejected', REDELIVERED: 'Re-delivered' };
const RICE_LABEL: Record<string, MessageKey> = { RAW: 'Raw rice', BOILED: 'Boiled rice' };

export function Cmr() {
  const { api } = useAuth();
  const { me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['cmr-agreements'], queryFn: () => api.get<CmrAgreementRow[]>('/api/v1/cmr/agreements') });
  const manage = can(me.roles, 'CMR', 'APPROVE');
  const [open, setOpen] = useState<string | null>(null);
  const [f, setF] = useState({ season: '', agency: '', riceType: 'RAW', paddyAllottedMt: '', outturnPct: '67', frkRiceKgPerKernelKg: '100', deadline: '', openingReceivedMt: '' });
  const create = useMutation({
    mutationFn: () => api.post('/api/v1/cmr/agreements', { ...f, paddyAllottedMt: Number(f.paddyAllottedMt), outturnPct: Number(f.outturnPct),
      frkRiceKgPerKernelKg: f.frkRiceKgPerKernelKg ? Number(f.frkRiceKgPerKernelKg) : null, openingReceivedMt: f.openingReceivedMt ? Number(f.openingReceivedMt) : null }),
    onSuccess: () => { toast(t('Agreement saved')); qc.invalidateQueries({ queryKey: ['cmr-agreements'] }); setF({ ...f, season: '', agency: '', paddyAllottedMt: '', deadline: '', openingReceivedMt: '' }); },
    onError: (e: Error) => toast(ts(e.message), true),
  });
  const rows = q.data ?? [];
  const active = rows.filter((a) => a.status === 'OPEN');
  return (
    <>
      <PageHead eyebrow={t('Custom milling for the state')} title={t('CMR control tower')} sub={t('Paddy received from the weighbridge, rice owed at the agreed outturn, deliveries with FRK, and the depot’s result for each note')} />
      {q.isError && <div className="notice bad">{ts((q.error as Error).message)}</div>}
      {q.isLoading ? <Skeleton /> : active.length === 0 && <Card><p className="muted">{t('No CMR agreements.')}</p></Card>}
      {active.map((a) => {
        const due = Number(a.riceDueMt);
        return (
          <Card key={a.id} className="mt" title={`${t(RICE_LABEL[a.riceType] ?? 'Raw rice')} · ${a.season}`} sub={`${a.agency} · ${t('deadline {date}', { date: date(a.deadline) })}`}
            right={<div style={{ display: 'flex', gap: 8, alignItems: 'center' }}>{a.risk && <Chip tone={RISK_TONE[a.risk]}>{t(RISK_LABEL[a.risk])}</Chip>}
              <button className="btn sm" onClick={() => setOpen(a.id)}>{t('Deliveries')}</button></div>}>
            <div className="grid g4">
              <Kpi label={t('Paddy received')} value={num(Number(a.receivedMt), 1)} unit="MT" foot={t('of {mt} MT allotted', { mt: num(Number(a.allottedMt)) })}
                meter={{ value: Number(a.receivedMt), max: Number(a.allottedMt), target: null, caption: t('{pct}% received', { pct: num((Number(a.receivedMt) / Number(a.allottedMt)) * 100) }) }} />
              <Kpi label={t('Rice due')} value={num(due, 1)} unit="MT" foot={t('{paddy} MT paddy × {pct}%', { paddy: num(Number(a.receivedMt)), pct: num(Number(a.outturnPct)) })} />
              <Kpi label={t('Accepted at depot')} value={num(Number(a.acceptedMt), 1)} unit="MT" foot={Number(a.pendingMt) > 0 ? t('{mt} MT waiting for the depot', { mt: num(Number(a.pendingMt), 1) }) : t('nothing waiting at the depot')}
                meter={{ value: Number(a.acceptedMt), max: Math.max(due, 1e-9), target: null, caption: t('{pct}% of due', { pct: due > 0 ? num((Number(a.acceptedMt) / due) * 100) : '–' }) }} />
              <Kpi label={t('Balance')} value={num(Number(a.balanceMt), 1)} unit="MT" foot={a.daysLeft != null ? (a.daysLeft >= 0 ? t('{days} days left', { days: a.daysLeft }) : t('Deadline passed')) : ''} />
            </div>
            {Number(a.projectedShortfallMt ?? 0) > 0 && <div className="notice bad mt">{t('At current capacity the mill will be {mt} MT short on the deadline. Add a milling shift, prioritise this agreement, or ask the agency for an extension now.', { mt: num(Number(a.projectedShortfallMt), 1) })}</div>}
            {Number(a.rejectedToRedeliver) > 0 && <div className="notice mt">{t('Rejected notes waiting to be re-delivered: {n}', { n: a.rejectedToRedeliver })}</div>}
          </Card>);
      })}
      {rows.some((a) => a.status === 'CLOSED') && (
        <Card className="mt" title={t('Closed agreements')}>
          <div className="tblwrap"><table className="tbl"><tbody>{rows.filter((a) => a.status === 'CLOSED').map((a) => (
            <tr key={a.id}><td><b>{a.season}</b> · {a.agency} · {t(RICE_LABEL[a.riceType] ?? 'Raw rice')}</td><td className="num">{num(Number(a.acceptedMt), 1)} / {num(Number(a.riceDueMt), 1)} MT</td>
              <td className="muted">{a.closeReason ?? ''}</td><td><button className="btn sm" onClick={() => setOpen(a.id)}>{t('Deliveries')}</button></td></tr>))}</tbody></table></div>
        </Card>)}
      {manage && (
        <Card className="mt" title={t('New CMR agreement')}>
          <form className="formgrid" onSubmit={(e) => { e.preventDefault(); create.mutate(); }}>
            <label className="f">{t('Season')}<input required value={f.season} onChange={(e) => setF({ ...f, season: e.target.value })} placeholder="Kharif 2026-27" /></label>
            <label className="f">{t('Agency')}<input required value={f.agency} onChange={(e) => setF({ ...f, agency: e.target.value })} placeholder="TSCSC / FCI" /></label>
            <label className="f">{t('Rice type')}<select value={f.riceType} onChange={(e) => setF({ ...f, riceType: e.target.value, outturnPct: e.target.value === 'BOILED' ? '68' : '67' })}>
              <option value="RAW">{t('Raw rice')}</option><option value="BOILED">{t('Boiled rice')}</option></select></label>
            <label className="f">{t('Paddy allotted (MT)')}<input required type="number" min="1" step="0.001" value={f.paddyAllottedMt} onChange={(e) => setF({ ...f, paddyAllottedMt: e.target.value })} /></label>
            <label className="f">{t('Outturn (%)')}<input required type="number" min="50" max="75" step="0.01" value={f.outturnPct} onChange={(e) => setF({ ...f, outturnPct: e.target.value })} /></label>
            <label className="f">{t('FRK: kg rice per kg kernels (empty if none)')}<input type="number" min="10" step="1" value={f.frkRiceKgPerKernelKg} onChange={(e) => setF({ ...f, frkRiceKgPerKernelKg: e.target.value })} /></label>
            <label className="f">{t('Delivery deadline')}<input required type="date" value={f.deadline} onChange={(e) => setF({ ...f, deadline: e.target.value })} /></label>
            <label className="f">{t('Paddy already received before MillOS (MT)')}<input type="number" min="0" step="0.001" value={f.openingReceivedMt} onChange={(e) => setF({ ...f, openingReceivedMt: e.target.value })} /></label>
            <div style={{ alignSelf: 'end' }}><button className="btn primary" disabled={create.isPending}>{t('Save agreement')}</button></div>
          </form>
        </Card>)}
      {open && <AgreementDrawer agreement={rows.find((a) => a.id === open)!} onClose={() => setOpen(null)} />}
    </>
  );
}

function AgreementDrawer({ agreement: a, onClose }: { agreement: CmrAgreementRow; onClose: () => void }) {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['cmr-deliveries', a.id], queryFn: () => api.get<CmrDeliveryRow[]>(`/api/v1/cmr/agreements/${a.id}/deliveries`) });
  const stock = useQuery({ queryKey: ['stock', plantId], queryFn: () => api.get<StockRow[]>(`/api/v1/stock/plants/${plantId}/balance`), enabled: !!plantId });
  const lots = useQuery({ queryKey: ['lots', plantId, ''], queryFn: () => api.get<LotRow[]>(`/api/v1/production/plants/${plantId}/lots`), enabled: !!plantId && can(me.roles, 'PRODUCTION', 'VIEW') });
  const work = can(me.roles, 'CMR', 'CREATE') || can(me.roles, 'INVENTORY', 'CREATE');
  const refresh = () => ['cmr-deliveries', 'cmr-agreements', 'stock', 'alerts'].forEach((k) => qc.invalidateQueries({ queryKey: [k] }));
  const post = useMutation({ mutationFn: ({ path, body }: { path: string; body: unknown }) => api.post<unknown>(path, body), onSuccess: refresh, onError: (e: Error) => toast(ts(e.message), true) });
  const blank = { ackNo: '', depot: '', lorryNo: '', bags: '', riceMt: '', stockKey: '', lotId: '', frkKg: '', frkLocation: '', redeliveryOf: '' };
  const [d, setD] = useState(blank);
  const [reject, setReject] = useState<{ id: string; ack: string; reason: string } | null>(null);
  const [closing, setClosing] = useState<string | null>(null);
  const rice = (stock.data ?? []).filter((s) => s.item.startsWith('CUSTODY-RICE-') && Number(s.qty_mt) > 0);
  const frk = (stock.data ?? []).filter((s) => s.item === 'FRK' && Number(s.qty_mt) > 0);
  const suggestFrk = (mt: string) => (a.frkRatio && Number(mt) > 0 ? String(Math.round((Number(mt) * 1000) / Number(a.frkRatio) * 1000) / 1000) : '');
  const toRedeliver = (q.data ?? []).filter((x) => x.result === 'REJECTED' && !x.redeliveredAs);
  return (
    <Drawer eyebrow={`${a.agency} · ${a.season}`} title={t('Deliveries to the depot')} onClose={onClose}>
      {q.isError ? <div className="notice bad">{ts((q.error as Error).message)}</div> : !q.data ? <Skeleton /> : (
        <div style={{ display: 'grid', gap: 16 }}>
          <div className="kv">
            <div><small>{t('Rice due')}</small>{num(Number(a.riceDueMt), 3)} MT</div><div><small>{t('Accepted at depot')}</small>{num(Number(a.acceptedMt), 3)} MT</div>
            <div><small>{t('At the depot')}</small>{num(Number(a.pendingMt), 3)} MT</div><div><small>{t('Balance')}</small>{num(Number(a.balanceMt), 3)} MT</div>
          </div>
          {work && a.status === 'OPEN' && (
            <form className="formgrid" onSubmit={(e) => { e.preventDefault(); const sep = d.stockKey.indexOf('|');
              post.mutate({ path: '/api/v1/cmr/deliveries', body: { agreementId: a.id, plantId, ackNo: d.ackNo, depot: d.depot, lorryNo: d.lorryNo, bags: Number(d.bags), riceMt: Number(d.riceMt),
                location: d.stockKey.slice(0, sep), item: d.stockKey.slice(sep + 1), lotId: d.lotId || null, frkKg: d.frkKg ? Number(d.frkKg) : null, frkLocation: d.frkLocation || null, redeliveryOf: d.redeliveryOf || null } },
                { onSuccess: () => { toast(t('{ack} recorded; waiting for the depot', { ack: d.ackNo })); setD(blank); } }); }}>
              <div className="eyebrow" style={{ gridColumn: '1 / -1' }}>{t('Record a delivery')}</div>
              <label className="f">{t('ACK number')}<input required value={d.ackNo} onChange={(e) => setD({ ...d, ackNo: e.target.value })} /></label>
              <label className="f">{t('Depot')}<input required value={d.depot} onChange={(e) => setD({ ...d, depot: e.target.value })} /></label>
              <label className="f">{t('Lorry number')}<input required value={d.lorryNo} onChange={(e) => setD({ ...d, lorryNo: e.target.value })} placeholder="TS 05 UB 8812" /></label>
              <label className="f">{t('Bags')}<input required type="number" min="1" value={d.bags} onChange={(e) => setD({ ...d, bags: e.target.value })} /></label>
              <label className="f">{t('Load from')}<select required value={d.stockKey} onChange={(e) => setD({ ...d, stockKey: e.target.value })}><option value="">{t('Choose…')}</option>
                {rice.map((s) => <option key={s.location + s.item} value={`${s.location}|${s.item}`}>{s.location} · {s.item} · {num(Number(s.qty_mt), 3)} MT</option>)}</select></label>
              <label className="f">{t('Lot (QC released)')}<select required value={d.lotId} onChange={(e) => setD({ ...d, lotId: e.target.value })}><option value="">{t('Choose…')}</option>
                {(lots.data ?? []).filter((l) => l.custody).map((l) => <option key={l.id} value={l.id}>{l.lotNo}{l.variety ? ` · ${l.variety}` : ''}</option>)}</select></label>
              <label className="f">{t('Rice (MT)')}<input required type="number" min="0.001" step="0.001" value={d.riceMt} onChange={(e) => setD({ ...d, riceMt: e.target.value, frkKg: suggestFrk(e.target.value) })} /></label>
              {a.frkRatio != null && <>
                <label className="f">{t('FRK kernels (kg)')}<input required type="number" min="0" step="0.001" value={d.frkKg} onChange={(e) => setD({ ...d, frkKg: e.target.value })} /></label>
                <label className="f">{t('FRK taken from')}<select required value={d.frkLocation} onChange={(e) => setD({ ...d, frkLocation: e.target.value })}><option value="">{t('Choose…')}</option>
                  {frk.map((s) => <option key={s.location} value={s.location}>{s.location} · {num(Number(s.qty_mt) * 1000, 0)} kg</option>)}</select></label></>}
              {toRedeliver.length > 0 && <label className="f">{t('Re-delivery of')}<select value={d.redeliveryOf} onChange={(e) => setD({ ...d, redeliveryOf: e.target.value })}><option value="">{t('No, a new delivery')}</option>
                {toRedeliver.map((x) => <option key={x.id} value={x.id}>{x.ackNo} · {num(Number(x.riceMt), 3)} MT</option>)}</select></label>}
              <div className="actions" style={{ alignSelf: 'end' }}><button className="btn primary" disabled={post.isPending}>{t('Record delivery')}</button></div>
            </form>)}
          {q.data.length === 0 ? <p className="muted">{t('No deliveries yet.')}</p> : (
            <div className="tblwrap"><table className="tbl">
              <thead><tr><th>{t('ACK')}</th><th className="num">MT</th><th className="num">{t('FRK kernels (kg)')}</th><th>{t('Result')}</th><th /></tr></thead>
              <tbody>{q.data.map((x) => (
                <tr key={x.id}><td><b>{x.ackNo}</b><div className="muted" style={{ fontSize: 12 }}>{date(x.deliveredOn)} · {x.depot} · {x.lorryNo}{x.lotNo ? ` · ${x.lotNo}` : ''}</div>
                  {x.redeliveryOfAck && <div className="muted" style={{ fontSize: 12 }}>{t('Re-delivery of {ack}', { ack: x.redeliveryOfAck })}</div>}</td>
                  <td className="num">{num(Number(x.riceMt), 3)}</td><td className="num">{x.frkKg != null ? num(Number(x.frkKg), 1) : '–'}</td>
                  <td><Chip tone={RESULT_TONE[x.result]}>{t(RESULT_LABEL[x.result])}</Chip>{x.resultReason && <div className="muted" style={{ fontSize: 12 }}>{x.resultReason}</div>}
                    {x.redeliveredAs && <div className="muted" style={{ fontSize: 12 }}>{t('Re-delivered as {ack}', { ack: x.redeliveredAs })}</div>}</td>
                  <td style={{ whiteSpace: 'nowrap' }}>{work && x.result === 'PENDING' && <>
                    <button className="btn sm primary" disabled={post.isPending} onClick={() => post.mutate({ path: `/api/v1/cmr/deliveries/${x.id}/result`, body: { result: 'ACCEPTED' } }, { onSuccess: () => toast(t('{ack} accepted', { ack: x.ackNo })) })}>{t('Accepted')}</button>{' '}
                    <button className="btn sm" onClick={() => setReject({ id: x.id, ack: x.ackNo, reason: '' })}>{t('Rejected')}</button></>}</td></tr>))}</tbody>
            </table></div>)}
          {reject && (
            <div className="formgrid">
              <label className="f" style={{ gridColumn: '1 / -1' }}>{t('Depot’s reason for rejecting {ack}', { ack: reject.ack })}<input autoFocus value={reject.reason} onChange={(e) => setReject({ ...reject, reason: e.target.value })} /></label>
              <div className="actions"><button className="btn danger" disabled={post.isPending || reject.reason.trim().length < 5}
                onClick={() => post.mutate({ path: `/api/v1/cmr/deliveries/${reject.id}/result`, body: { result: 'REJECTED', reason: reject.reason.trim() } }, { onSuccess: () => { toast(t('{ack} rejected; the rice is back in stock', { ack: reject.ack })); setReject(null); } })}>{t('Record rejection')}</button>
                <button className="btn" onClick={() => setReject(null)}>{t('Cancel')}</button></div>
            </div>)}
          {can(me.roles, 'CMR', 'APPROVE') && a.status === 'OPEN' && (closing == null
            ? <div className="actions"><button className="btn" onClick={() => setClosing('')}>{t('Close agreement')}</button></div>
            : <div className="formgrid">
                <label className="f" style={{ gridColumn: '1 / -1' }}>{t('Reason for closing (needed while rice is still owed)')}<input value={closing} onChange={(e) => setClosing(e.target.value)} /></label>
                <div className="actions"><button className="btn danger" disabled={post.isPending} onClick={() => post.mutate({ path: `/api/v1/cmr/agreements/${a.id}/close`, body: { reason: closing || null } }, { onSuccess: () => { toast(t('Agreement closed')); onClose(); } })}>{t('Close agreement')}</button>
                  <button className="btn" onClick={() => setClosing(null)}>{t('Cancel')}</button></div>
              </div>)}
        </div>)}
    </Drawer>
  );
}
