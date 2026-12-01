import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import type { Fraction, LotDetail, LotRow, LotView, QcLotStatus, StockRow } from '../api/types';
import { useAuth } from '../auth/auth';
import { Card, Chip, Drawer, Kpi, Skeleton, StatBars, useToast } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import type { MessageKey } from '../i18n/messages';
import { can } from '../lib/access';
import { dateTime, num } from '../lib/format';
import { PageHead, usePlant } from '../shell/Shell';
import { STATE_LABEL, STATE_TONE } from './Qc';

const KINDS: { kind: string; label: MessageKey }[] = [
  { kind: 'MILLING', label: 'Milling' }, { kind: 'PARBOIL', label: 'Parboiling' }, { kind: 'SORTEX', label: 'Sortex' }, { kind: 'PACKING', label: 'Packing' },
];
const KIND_LABEL: Record<string, MessageKey> = Object.fromEntries(KINDS.map((k) => [k.kind, k.label]));
interface CatalogueItem { code: string; name: string; kind: string; variety: string | null; active: boolean }
/** Which catalogue kind records each fraction (as OutputItems.fits on the server). */
const GRADE_KIND: Partial<Record<Fraction, string>> = { HEAD_RICE: 'RICE', BROKEN: 'BROKEN', REJECTION: 'BROKEN', BRAN: 'BYPRODUCT', HUSK: 'BYPRODUCT', OTHER: 'OTHER' };
const FRACTIONS: { f: Fraction; label: MessageKey; colour: string }[] = [
  { f: 'HEAD_RICE', label: 'Head rice', colour: 'var(--c1)' }, { f: 'BROKEN', label: 'Broken', colour: 'var(--c2)' },
  { f: 'REJECTION', label: 'Rejection', colour: 'var(--c3)' }, { f: 'BRAN', label: 'Bran', colour: 'var(--c4)' },
  { f: 'HUSK', label: 'Husk', colour: 'var(--c5)' }, { f: 'MOISTURE_LOSS', label: 'Moisture loss', colour: 'var(--c6)' }, { f: 'OTHER', label: 'Other', colour: 'var(--muted)' },
];
const FRACTION_LABEL: Record<string, MessageKey> = Object.fromEntries(FRACTIONS.map((x) => [x.f, x.label]));
const MOVE_LABEL: Record<string, MessageKey> = { INPUT: 'Input', OUTPUT: 'Output', REVERSAL: 'Reversal' };
const STORES = ['Godown A', 'Godown B', 'Godown C', 'Silo 1', 'Silo 2', 'Yard'];
const mt = (kg: number | null | undefined) => num(Number(kg ?? 0) / 1000, 3);

export function Production() {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  const [status, setStatus] = useState<'' | 'OPEN' | 'CLOSED'>('');
  const [openId, setOpenId] = useState<string | null>(null);
  const q = useQuery({ queryKey: ['lots', plantId, status], queryFn: () => api.get<LotRow[]>(`/api/v1/production/plants/${plantId}/lots${status ? `?status=${status}` : ''}`), enabled: !!plantId });
  const lots = q.data ?? [];
  const [form, setForm] = useState({ kind: 'MILLING', variety: '', plannedMt: '', machine: '' });
  const create = useMutation({
    mutationFn: () => api.post<LotView>('/api/v1/production/lots', { plantId, kind: form.kind, variety: form.variety || null, plannedMt: form.plannedMt ? Number(form.plannedMt) : null, machine: form.machine || null }),
    onSuccess: (l) => { toast(t('Lot {lot} opened', { lot: l.lotNo })); setForm({ ...form, variety: '', plannedMt: '', machine: '' }); qc.invalidateQueries({ queryKey: ['lots'] }); setOpenId(l.id); },
    onError: (e: Error) => toast(ts(e.message), true),
  });

  const open = lots.filter((l) => l.status === 'OPEN');
  const closed = lots.filter((l) => l.status === 'CLOSED' && Number(l.inputKg) > 0);
  const hry = closed.length ? closed.reduce((a, l) => a + Number(l.headRiceKg), 0) / closed.reduce((a, l) => a + Number(l.inputKg), 0) * 100 : null;

  return (
    <>
      <PageHead eyebrow={t('Operations')} title={t('Production lots')} sub={t('Material issued in, fractions recorded out, mass balance on close')} />
      {q.isError && <div className="notice bad">{ts((q.error as Error).message)}</div>}
      <div className="grid g4">
        <Kpi icon="production" label={t('Open lots')} value={num(open.length)} />
        <Kpi icon="unload" label={t('Paddy in open lots')} value={num(open.reduce((a, l) => a + Number(l.inputKg), 0) / 1000, 1)} unit="MT" />
        <Kpi icon="chart" label={t('Head rice yield')} value={hry == null ? '–' : num(hry, 1)} unit={hry == null ? undefined : '%'} foot={t('closed lots in this list')} />
        <Kpi icon="warn" label={t('Mass balance exceptions')} value={num(lots.filter((l) => l.massBalanceException).length)} foot={t('closed with a reason')} />
      </div>

      {can(me.roles, 'PRODUCTION', 'CREATE') && (
        <Card className="mt" title={t('New lot')}>
          <form className="formgrid" onSubmit={(e) => { e.preventDefault(); create.mutate(); }}>
            <label className="f">{t('Production step')}<select value={form.kind} onChange={(e) => setForm({ ...form, kind: e.target.value })}>{KINDS.map((k) => <option key={k.kind} value={k.kind}>{t(k.label)}</option>)}</select></label>
            <label className="f">{t('Variety')}<input value={form.variety} onChange={(e) => setForm({ ...form, variety: e.target.value })} placeholder="1121" /></label>
            <label className="f">{t('Planned (MT)')}<input type="number" min="0" step="0.001" value={form.plannedMt} onChange={(e) => setForm({ ...form, plannedMt: e.target.value })} /></label>
            <label className="f">{t('Machine or line')}<input value={form.machine} onChange={(e) => setForm({ ...form, machine: e.target.value })} /></label>
            <div style={{ alignSelf: 'end' }}><button className="btn primary" disabled={create.isPending}>{t('Open lot')}</button></div>
          </form>
        </Card>)}

      <Card className="mt" title={t('Lot register')} right={
        <select aria-label={t('Status')} style={{ width: 'auto', minWidth: 140 }} value={status} onChange={(e) => setStatus(e.target.value as typeof status)}>
          <option value="">{t('All lots')}</option><option value="OPEN">{t('Open')}</option><option value="CLOSED">{t('Closed')}</option>
        </select>}>
        {q.isLoading ? <Skeleton /> : lots.length === 0 ? <p className="muted">{t('No lots yet. Open one to start recording production.')}</p> : (
          <div className="tblwrap"><table className="tbl">
            <thead><tr><th>{t('Lot')}</th><th>{t('Production step')}</th><th>{t('Variety')}</th><th>{t('Status')}</th><th className="num">{t('Input MT')}</th><th className="num">{t('Head rice %')}</th><th>{t('Opened')}</th></tr></thead>
            <tbody>{lots.map((l) => (
              <tr key={l.id} className="click" onClick={() => setOpenId(l.id)} tabIndex={0} onKeyDown={(e) => { if (e.key === 'Enter') setOpenId(l.id); }}>
                <td><b>{l.lotNo}</b>{l.custody && <> <Chip tone="info">{t('Custody')}</Chip></>}</td>
                <td>{KIND_LABEL[l.kind] ? t(KIND_LABEL[l.kind]) : l.kind}</td><td>{l.variety ?? '–'}</td>
                <td><Chip tone={l.status === 'OPEN' ? 'info' : l.massBalanceException ? 'warn' : 'ok'}>{l.status === 'OPEN' ? t('Open') : t('Closed')}</Chip>
                  {l.massBalanceException && <> <Chip tone="bad">{t('Mass balance exception')}</Chip></>}</td>
                <td className="num">{mt(l.inputKg)}</td>
                <td className="num">{Number(l.inputKg) > 0 ? num(Number(l.headRiceKg) / Number(l.inputKg) * 100, 2) : '–'}</td>
                <td className="muted">{dateTime(l.openedAt)}</td>
              </tr>))}</tbody>
          </table></div>)}
      </Card>
      {openId && <LotDrawer id={openId} lots={lots} onClose={() => setOpenId(null)} />}
    </>
  );
}

function LotDrawer({ id, lots, onClose }: { id: string; lots: LotRow[]; onClose: () => void }) {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['lot', id], queryFn: () => api.get<LotDetail>(`/api/v1/production/lots/${id}`) });
  const qcState = useQuery({ queryKey: ['qc-lot', id], queryFn: () => api.get<QcLotStatus>(`/api/v1/qc/lots/${id}/status`) });
  const stock = useQuery({ queryKey: ['stock', plantId], queryFn: () => api.get<StockRow[]>(`/api/v1/stock/plants/${plantId}/balance`), enabled: !!plantId });
  const catalogue = useQuery({ queryKey: ['items'], queryFn: () => api.get<CatalogueItem[]>('/api/v1/items') });
  const refresh = () => { qc.invalidateQueries({ queryKey: ['lot', id] }); qc.invalidateQueries({ queryKey: ['lots'] }); qc.invalidateQueries({ queryKey: ['stock'] }); };
  const act = useMutation({
    mutationFn: ({ path, body }: { path: string; body: unknown }) => api.post<LotView>(`/api/v1/production/lots/${id}/${path}`, body),
    onSuccess: (_, v) => { refresh(); toast(t(v.path === 'close' ? 'Lot closed' : v.path === 'reopen' ? 'Lot reopened' : v.path === 'reversals' ? 'Entry reversed' : 'Recorded')); },
    onError: (e: Error) => toast(ts(e.message), true),
  });
  const [issue, setIssue] = useState({ from: '', kg: '', sourceLotId: '' });
  const [output, setOutput] = useState({ fraction: 'HEAD_RICE' as Fraction, kg: '', location: 'Godown A', item: '' });
  const [closeReason, setCloseReason] = useState('');
  const [reopenReason, setReopenReason] = useState('');
  const [reverse, setReverse] = useState<{ id: number; reason: string } | null>(null);

  const d = q.data;
  if (q.isError) return <Drawer title={t('Lot')} onClose={onClose}><div className="notice bad">{ts((q.error as Error).message)}</div></Drawer>;
  if (!d) return <Drawer title={t('Loading…')} onClose={onClose}><Skeleton /></Drawer>;
  const work = can(me.roles, 'PRODUCTION', 'CREATE') && d.status === 'OPEN';
  const approver = can(me.roles, 'PRODUCTION', 'APPROVE');
  const reversed = new Set(d.movements.filter((m) => m.reverses != null).map((m) => m.reverses));
  const sources = (stock.data ?? []).filter((r) => Number(r.qty_mt) > 0);
  const b = d.balance;

  return (
    <Drawer eyebrow={`${t('Lot')} · ${KIND_LABEL[d.kind] ? t(KIND_LABEL[d.kind]) : d.kind}`} title={d.lotNo} onClose={onClose}>
      <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
        <Chip tone={d.status === 'OPEN' ? 'info' : 'ok'}>{d.status === 'OPEN' ? t('Open') : t('Closed')}</Chip>
        {d.custody && <Chip tone="info">{t('Custody (government) material')}</Chip>}
        {qcState.data && <Chip tone={STATE_TONE[qcState.data.state]}>{t(STATE_LABEL[qcState.data.state])}</Chip>}
        {d.closeResult?.exception && <Chip tone="bad">{t('Mass balance exception')}</Chip>}
      </div>
      {d.closeReason && <div className="notice">{t('Closed with reason: {reason}', { reason: d.closeReason })}</div>}
      <div className="kv">
        <div><small>{t('Variety')}</small>{d.variety ?? '–'}</div><div><small>{t('Machine or line')}</small>{d.machine ?? '–'}</div>
        <div><small>{t('Input MT')}</small>{mt(d.inputKg)}</div><div><small>{t('Planned (MT)')}</small>{d.plannedMt == null ? '–' : num(Number(d.plannedMt), 3)}</div>
        <div><small>{t('Head rice %')}</small>{b ? num(Number(b.headRiceYieldPct), 2) : '–'}</div><div><small>{t('Outturn %')}</small>{b ? num(Number(b.totalRiceOutturnPct), 2) : '–'}</div>
        <div><small>{t('Unaccounted %')}</small>{b ? <span style={b.exception ? { color: 'var(--bad)', fontWeight: 600 } : undefined}>{num(Number(b.unaccountedPct), 2)}</span> : '–'}</div>
        <div><small>{t('Opened')}</small>{dateTime(d.openedAt)}{d.openedBy ? ` · ${d.openedBy}` : ''}</div>
      </div>

      {Number(d.inputKg) > 0 && (
        <div className="card" style={{ padding: 16 }}>
          <div className="eyebrow">{t('Outputs against input')}</div>
          <StatBars format={(v) => `${num(v / 1000, 3)} MT`} items={[{ label: t('Input'), value: Number(d.inputKg), colour: 'var(--ink)' },
            ...FRACTIONS.filter((x) => d.outputsKg[x.f]).map((x) => ({ label: t(x.label), value: Number(d.outputsKg[x.f]), colour: x.colour, sub: `${num(Number(d.outputsKg[x.f]) / Number(d.inputKg) * 100, 1)}%` }))]} />
        </div>)}

      {work && (
        <div className="card" style={{ padding: 16 }}>
          <div className="eyebrow">{t('Issue material')}</div>
          <form className="formgrid" onSubmit={(e) => { e.preventDefault(); const sep = issue.from.indexOf('|');
            act.mutate({ path: 'inputs', body: { location: issue.from.slice(0, sep), item: issue.from.slice(sep + 1), kg: Number(issue.kg), sourceLotId: issue.sourceLotId || null } }, { onSuccess: () => setIssue({ from: '', kg: '', sourceLotId: '' }) }); }}>
            <label className="f">{t('From stock')}<select required value={issue.from} onChange={(e) => setIssue({ ...issue, from: e.target.value })}>
              <option value="">{t('Choose…')}</option>{sources.map((r) => <option key={r.location + '|' + r.item} value={`${r.location}|${r.item}`}>{r.location} · {r.item} · {num(Number(r.qty_mt), 3)} MT</option>)}</select></label>
            <label className="f">{t('Quantity (kg)')}<input required type="number" min="1" step="1" value={issue.kg} onChange={(e) => setIssue({ ...issue, kg: e.target.value })} /></label>
            <label className="f">{t('From lot (optional)')}<select value={issue.sourceLotId} onChange={(e) => setIssue({ ...issue, sourceLotId: e.target.value })}>
              <option value="">–</option>{lots.filter((l) => l.id !== d.id).map((l) => <option key={l.id} value={l.id}>{l.lotNo}</option>)}</select></label>
            <div style={{ alignSelf: 'end' }}><button className="btn primary" disabled={act.isPending}>{t('Issue to lot')}</button></div>
          </form>
        </div>)}

      {work && Number(d.inputKg) > 0 && (
        <div className="card" style={{ padding: 16 }}>
          <div className="eyebrow">{t('Record output')}</div>
          <form className="formgrid" onSubmit={(e) => { e.preventDefault();
            act.mutate({ path: 'outputs', body: { fraction: output.fraction, kg: Number(output.kg), location: output.fraction === 'MOISTURE_LOSS' ? null : output.location, item: output.item || null } }, { onSuccess: () => setOutput({ ...output, kg: '' }) }); }}>
            <label className="f">{t('Fraction')}<select value={output.fraction} onChange={(e) => setOutput({ ...output, fraction: e.target.value as Fraction, item: '' })}>{FRACTIONS.map((x) => <option key={x.f} value={x.f}>{t(x.label)}</option>)}</select></label>
            <label className="f">{t('Quantity (kg)')}<input required type="number" min="1" step="1" value={output.kg} onChange={(e) => setOutput({ ...output, kg: e.target.value })} /></label>
            {output.fraction !== 'MOISTURE_LOSS' && <label className="f">{t('Stored at')}<select value={output.location} onChange={(e) => setOutput({ ...output, location: e.target.value })}>{STORES.map((s) => <option key={s}>{s}</option>)}</select></label>}
            {(() => { const grades = (catalogue.data ?? []).filter((c) => c.active && c.kind === GRADE_KIND[output.fraction] && (!c.variety || c.variety === (d.variety ?? '').toUpperCase()));
              return !d.custody && grades.length > 0 && <label className="f">{t('Grade')}<select value={output.item} onChange={(e) => setOutput({ ...output, item: e.target.value })}>
                <option value="">{t('Standard item')}</option>{grades.map((g) => <option key={g.code} value={g.code}>{g.name}</option>)}</select></label>; })()}
            <div style={{ alignSelf: 'end' }}><button className="btn primary" disabled={act.isPending}>{t('Record')}</button></div>
          </form>
        </div>)}

      {work && Number(d.inputKg) > 0 && (
        <div className="card" style={{ padding: 16 }}>
          <div className="eyebrow">{t('Close lot')}</div>
          <div className="formgrid">
            <label className="f" style={{ gridColumn: '1 / -1' }}>{t('Reason (needed when the loss is outside tolerance)')}<input value={closeReason} onChange={(e) => setCloseReason(e.target.value)} /></label>
            <div className="actions"><button className="btn primary" disabled={act.isPending} onClick={() => act.mutate({ path: 'close', body: { reason: closeReason.trim() || null } })}>{t('Close lot')}</button></div>
          </div>
        </div>)}

      {d.status === 'CLOSED' && approver && (
        <details><summary className="muted">{t('Reopen lot')}</summary>
          <div className="formgrid">
            <label className="f" style={{ gridColumn: '1 / -1' }}>{t('Reason for reopening')}<input value={reopenReason} onChange={(e) => setReopenReason(e.target.value)} /></label>
            <div className="actions"><button className="btn" disabled={act.isPending || !reopenReason.trim()} onClick={() => act.mutate({ path: 'reopen', body: { reason: reopenReason.trim() } })}>{t('Reopen lot')}</button></div>
          </div>
        </details>)}

      <div>
        <div className="eyebrow">{t('Journal')}</div>
        {d.movements.length === 0 ? <p className="muted">{t('Nothing recorded yet.')}</p> : (
          <div className="tblwrap"><table className="tbl">
            <thead><tr><th>{t('Entry')}</th><th className="num">kg</th><th>{t('Where')}</th><th>{t('By')}</th><th /></tr></thead>
            <tbody>{d.movements.map((m) => (
              <tr key={m.id}>
                <td><b>{t(MOVE_LABEL[m.kind])}</b>{m.fraction && m.fraction !== 'INPUT' ? ` · ${FRACTION_LABEL[m.fraction] ? t(FRACTION_LABEL[m.fraction]) : m.fraction}` : ''}
                  {m.reason && <div className="muted" style={{ fontSize: 12 }}>{m.reason}</div>}</td>
                <td className="num">{m.kind === 'REVERSAL' ? '− ' : ''}{num(Number(m.kg))}</td>
                <td className="muted">{m.location ? `${m.location} · ${m.item}` : '–'}</td>
                <td className="muted">{m.actor}<div style={{ fontSize: 12 }}>{dateTime(m.at)}</div></td>
                <td>{approver && d.status === 'OPEN' && m.kind !== 'REVERSAL' && !reversed.has(m.id)
                  ? <button className="btn sm" onClick={() => setReverse({ id: m.id, reason: '' })}>{t('Reverse')}</button>
                  : reversed.has(m.id) ? <Chip tone="mute">{t('Reversed')}</Chip> : null}</td>
              </tr>))}</tbody>
          </table></div>)}
        {reverse && (
          <div className="formgrid mt">
            <label className="f" style={{ gridColumn: '1 / -1' }}>{t('Reason for reversal')}<input autoFocus value={reverse.reason} onChange={(e) => setReverse({ ...reverse, reason: e.target.value })} /></label>
            <div className="actions">
              <button className="btn danger" disabled={act.isPending || !reverse.reason.trim()} onClick={() => act.mutate({ path: 'reversals', body: { movementId: reverse.id, reason: reverse.reason.trim() } }, { onSuccess: () => setReverse(null) })}>{t('Reverse')}</button>
              <button className="btn" onClick={() => setReverse(null)}>{t('Cancel')}</button>
            </div>
          </div>)}
      </div>

      {(d.upstream.length > 0 || d.downstream.length > 0) && (
        <div className="kv">
          <div><small>{t('Comes from')}</small>{d.upstream.length ? d.upstream.join(', ') : '–'}</div>
          <div><small>{t('Goes to')}</small>{d.downstream.length ? d.downstream.join(', ') : '–'}</div>
        </div>)}
    </Drawer>
  );
}
