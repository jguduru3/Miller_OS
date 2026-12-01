import { Attachments } from '../components/Attachments';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import type { CmrAgreementRow, BoardCard, PurchaseBill, Stage, TokenDetail, TokenView } from '../api/types';
import { useAuth } from '../auth/auth';
import { Icon, type IconName } from '../components/Icon';
import { Chip, Drawer, Kpi, Skeleton, useToast } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import type { MessageKey } from '../i18n/messages';
import { STAGE_LABEL } from '../i18n/translate';
import { can } from '../lib/access';
import { num, rupees, time } from '../lib/format';
import { useOffline } from '../offline/OfflineProvider';
import { PageHead, usePlant } from '../shell/Shell';
import { WeighbridgePanel, type Capture } from './Weighbridge';

const STAGES: { stage: Stage; icon: IconName }[] = [
  { stage: 'GATE_ENTRY', icon: 'enter' }, { stage: 'QUALITY', icon: 'flask' }, { stage: 'GROSS_WEIGHT', icon: 'scale' }, { stage: 'UNLOADING', icon: 'unload' },
  { stage: 'TARE_WEIGHT', icon: 'truck' }, { stage: 'BILLING', icon: 'bill' }, { stage: 'GATE_PASS', icon: 'exit' },
];
const PURCHASE_TYPES = ['DIRECT', 'BROKER', 'CMR', 'JOB_WORK'] as const;
const GODOWNS = ['Silo 1', 'Silo 2', 'Silo 3', 'Godown A', 'Godown B', 'Yard'];
const EVENT_LABEL: Record<string, MessageKey> = {
  'token.opened': 'Opened', 'token.open': 'Opened', 'token.sent_to_quality': 'Sent to quality', 'token.quality': 'Sent to quality',
  'quality.accepted': 'Quality accepted', 'token.gross_weight': 'Quality accepted', 'token.rejected': 'Rejected', 'weighment.gross': 'Gross weight captured',
  'token.unloading': 'Gross weight captured', 'token.unloaded': 'Unloaded', 'token.tare_weight': 'Unloaded', 'weighment.tare': 'Tare weight captured',
  'token.billing': 'Tare weight captured', 'token.billed': 'Bill generated', 'token.gate_pass': 'Bill generated', 'token.exited': 'Vehicle exited',
  'token.cancelled': 'Cancelled', 'weighment.manual_approved': 'Manual weight approved',
};
const waitTone = (m: number) => (m > 45 ? 'bad' : m > 20 ? 'warn' : 'ok');

export function Gate() {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t } = useI18n();
  const [open, setOpen] = useState<string | null>(null);
  const [creating, setCreating] = useState(false);
  const board = useQuery({ queryKey: ['board', plantId], queryFn: () => api.get<BoardCard[]>(`/api/v1/gate/plants/${plantId}/board`), enabled: !!plantId, refetchInterval: 10_000 });
  const cards = board.data ?? [];
  const longest = cards.reduce<BoardCard | null>((a, c) => (!a || c.waitingMinutes > a.waitingMinutes ? c : a), null);

  return (
    <>
      <PageHead eyebrow={t('Inward flow · live')} title={t('Gate & weighbridge')} sub={t('Every vehicle carries a token through gate, quality, weighbridge, unloading, billing and gate pass')}
        actions={can(me.roles, 'GATE', 'CREATE') && <button className="btn primary" onClick={() => setCreating(true)}><Icon name="plus" />{t('New gate entry')}</button>} />
      <div className="grid g4">
        <Kpi icon="inbox" label={t('In yard now')} value={num(cards.length)} foot={t('not yet exited')} />
        <Kpi icon="clock" label={t('Avg wait at desk')} value={num(cards.length ? cards.reduce((a, c) => a + c.waitingMinutes, 0) / cards.length : 0)} unit={t('min')} foot={t('current stage')} />
        <Kpi icon="warn" label={t('Bottleneck')} value={longest ? t(STAGE_LABEL[longest.stage]) : '–'} foot={longest ? t('longest wait {min} min', { min: longest.waitingMinutes }) : t('none')} />
        <Kpi icon="truck" label={t('Bags in yard')} value={num(cards.reduce((a, c) => a + (c.bags || 0), 0))} foot={t('declared')} />
      </div>
      {board.isError && <div className="notice bad mt">{(board.error as Error).message}</div>}
      {board.isLoading ? <Skeleton height={300} /> : (
        <div className="kanban mt">
          {STAGES.map((s) => {
            const col = cards.filter((c) => c.stage === s.stage);
            return (
              <div className="col" key={s.stage}>
                <h4><span><Icon name={s.icon} />{t(STAGE_LABEL[s.stage])}</span><span>{col.length}</span></h4>
                {col.map((c) => (
                  <button key={c.id} className="kc" onClick={() => setOpen(c.id)}>
                    <div style={{ display: 'flex', justifyContent: 'space-between', gap: 6, flexWrap: 'wrap' }}><span className="fi strong" style={{ marginTop: 0 }}><Icon name="hash" />{c.tokenNo}</span><Chip tone={waitTone(c.waitingMinutes)}>{t('{min} min', { min: c.waitingMinutes })}</Chip></div>
                    <div className="fi strong"><Icon name="truck" />{c.vehicleNo}</div>
                    <div className="fi"><Icon name="user" />{c.party}</div>
                    <div className="fi"><Icon name="grid" />{c.variety ?? '–'} · {t('{n} bags', { n: c.bags })}</div>
                    <div className="fi"><Icon name="tag" />{purchaseType(t, c.purchaseType)}</div>
                  </button>))}
                {col.length === 0 && <p className="muted" style={{ fontSize: 12 }}>{t('Empty')}</p>}
              </div>);
          })}
        </div>)}
      {open && <TokenDrawer id={open} onClose={() => setOpen(null)} />}
      {creating && <NewToken onClose={() => setCreating(false)} onCreated={(id) => { setCreating(false); setOpen(id); }} />}
    </>
  );
}

type T = ReturnType<typeof useI18n>['t'];
const PT_LABEL: Record<string, MessageKey> = { DIRECT: 'Direct', BROKER: 'Broker', CMR: 'CMR', JOB_WORK: 'Job work' };
export const purchaseType = (t: T, code: string) => (PT_LABEL[code] ? t(PT_LABEL[code]) : code);

function NewToken({ onClose, onCreated }: { onClose: () => void; onCreated: (id: string) => void }) {
  const { api } = useAuth();
  const { plantId } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  const [f, setF] = useState({ vehicleNo: '', tempVehicle: false, driverName: '', driverPhone: '', partyName: '', purchaseType: 'DIRECT', variety: 'BPT5204', bags: '', cmrAgreementId: '' });
  const agreements = useQuery({ queryKey: ['cmr-agreements'], queryFn: () => api.get<CmrAgreementRow[]>('/api/v1/cmr/agreements'), enabled: f.purchaseType === 'CMR' });
  const m = useMutation({
    mutationFn: () => api.post<TokenView>('/api/v1/gate/tokens', { ...f, plantId, bags: Number(f.bags), cmrAgreementId: f.purchaseType === 'CMR' ? f.cmrAgreementId || null : null }),
    onSuccess: (tk) => { toast(t('Token #{n} opened', { n: tk.tokenNo })); qc.invalidateQueries({ queryKey: ['board'] }); onCreated(tk.id); },
    onError: (e: Error) => toast(ts(e.message), true),
  });
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement>) => setF({ ...f, [k]: e.target.type === 'checkbox' ? (e.target as HTMLInputElement).checked : e.target.value });
  return (
    <Drawer title={t('New gate entry')} eyebrow={t('Gate desk')} onClose={onClose}>
      <form className="formgrid" onSubmit={(e) => { e.preventDefault(); m.mutate(); }}>
        <label className="f">{t('Vehicle number')}<input required value={f.vehicleNo} onChange={set('vehicleNo')} placeholder="TS 05 UB 1234" /></label>
        <label className="f" style={{ flexDirection: 'row', alignItems: 'center', gap: 8, alignSelf: 'end' }}><input type="checkbox" style={{ width: 18, height: 18 }} checked={f.tempVehicle} onChange={set('tempVehicle')} />{t('Temporary number')}</label>
        <label className="f">{t('Driver name')}<input required value={f.driverName} onChange={set('driverName')} /></label>
        <label className="f">{t('Driver mobile')}<input required pattern="\d{10}" inputMode="numeric" title={t('10 digits')} value={f.driverPhone} onChange={set('driverPhone')} placeholder={t('10 digits')} /></label>
        <label className="f">{t('Party (farmer / supplier)')}<input required value={f.partyName} onChange={set('partyName')} /></label>
        <label className="f">{t('Purchase type')}<select value={f.purchaseType} onChange={set('purchaseType')}>{PURCHASE_TYPES.map((p) => <option key={p} value={p}>{purchaseType(t, p)}</option>)}</select></label>
        {f.purchaseType === 'CMR' && (
          <label className="f">{t('CMR agreement')}<select required value={f.cmrAgreementId} onChange={set('cmrAgreementId')}><option value="">{t('Choose…')}</option>
            {(agreements.data ?? []).filter((a) => a.status === 'OPEN' && Number(a.receivedMt) < Number(a.allottedMt)).map((a) => (
              <option key={a.id} value={a.id}>{a.season} · {a.agency} · {a.riceType} · {t('{mt} MT left to receive', { mt: num(Number(a.allottedMt) - Number(a.receivedMt), 1) })}</option>))}</select></label>)}
        <label className="f">{t('Variety')}<input value={f.variety} onChange={set('variety')} /></label>
        <label className="f">{t('Bags (declared)')}<input required type="number" min="1" value={f.bags} onChange={set('bags')} /></label>
        <div className="actions"><button className="btn primary" disabled={m.isPending}>{t('Create token')}</button><button type="button" className="btn" onClick={onClose}>{t('Cancel')}</button></div>
      </form>
    </Drawer>
  );
}

function TokenDrawer({ id, onClose }: { id: string; onClose: () => void }) {
  const { api } = useAuth();
  const { me } = usePlant();
  const { submit, online } = useOffline();
  const { t, ts } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['token', id], queryFn: () => api.get<TokenDetail>(`/api/v1/gate/tokens/${id}`) });
  const [bill, setBill] = useState<PurchaseBill | null>(null);
  const refresh = () => { qc.invalidateQueries({ queryKey: ['token', id] }); qc.invalidateQueries({ queryKey: ['board'] }); qc.invalidateQueries({ queryKey: ['dashboard'] }); qc.invalidateQueries({ queryKey: ['bills'] }); qc.invalidateQueries({ queryKey: ['stock'] }); };
  const act = useMutation({
    mutationFn: ({ path, body }: { path: string; body?: unknown }) => api.post<unknown>(`/api/v1/gate/tokens/${id}/${path}`, body),
    onSuccess: refresh, onError: (e: Error) => toast(ts(e.message), true),
  });
  const [billing, setBilling] = useState(false);
  const d = q.data;
  if (q.isError) return <Drawer title={t('Token')} onClose={onClose}><div className="notice bad">{ts((q.error as Error).message)}</div></Drawer>;
  if (!d) return <Drawer title={t('Loading…')} onClose={onClose}><Skeleton /></Drawer>;

  const weigh = async (w: Capture) => {
    const kind = d.stage === 'GROSS_WEIGHT' ? 'gross' : 'tare';
    const r = await submit({ path: `/api/v1/gate/tokens/${id}/weighments`, body: { ...w, deviceId: 'WB-1' }, label: `Token ${d.tokenNo} ${kind}` });
    if (r === 'sent') toast(t('Weight captured'));
    else if (r === 'queued') toast(t('No connection: weight saved on this desk and will be sent automatically'));
    refresh();
  };
  const gross = d.weighments.find((w) => w.kind === 'GROSS'), tare = d.weighments.find((w) => w.kind === 'TARE');
  const kg = (w: typeof gross) => (w ? `${num(Number(w.kg))} kg${w.manual ? ` · ${t('manual')}` : ''}` : '–');

  return (
    <Drawer eyebrow={`${t('Token')} · ${purchaseType(t, d.purchaseType)}`} title={`#${d.tokenNo} · ${d.vehicleNo}`} onClose={onClose}>
      <div style={{ display: 'flex', gap: 8, alignItems: 'center' }}>
        <Chip tone={d.stage === 'REJECTED' || d.stage === 'CANCELLED' ? 'bad' : d.stage === 'EXITED' ? 'ok' : 'info'}>{t(STAGE_LABEL[d.stage])}</Chip>
        {!online && <Chip tone="warn">{t('Offline')}</Chip>}
      </div>
      {d.rejectReason && <div className="notice bad">{t('Rejected: {reason}', { reason: d.rejectReason })}</div>}
      {d.cancelReason && <div className="notice bad">{t('Cancelled')}: {d.cancelReason}</div>}
      {d.manualPending && !['EXITED', 'REJECTED', 'CANCELLED'].includes(d.stage) && <div className="notice">{t('Manual weight waiting for approval by the owner or mill manager')}
        {can(me.roles, 'GATE', 'APPROVE') && <div className="actions mt"><button className="btn primary" disabled={act.isPending} onClick={() => act.mutate({ path: 'approve-manual-weight', body: {} })}>{t('Approve manual weight')}</button></div>}</div>}
      <div className="kv">
        <div><small>{t('Party')}</small>{d.party}</div><div><small>{t('Driver')}</small>{d.driverName ?? '–'} · {d.driverPhone ?? ''}</div>
        <div><small>{t('Variety')} · {t('Bags')}</small>{d.variety ?? '–'} · {d.bags ?? '–'}</div><div><small>{t('Moisture · FM')}</small>{d.moisturePct ?? '–'}% · {d.fmPct ?? '–'}%</div>
        <div><small>{t('Gross')}</small>{kg(gross)}</div><div><small>{t('Tare')}</small>{kg(tare)}</div>
      </div>

      <StageAction d={d} roles={me.roles} busy={act.isPending || billing} act={(path, body) => act.mutate({ path, body })} weigh={weigh}
        bill={async (body) => {
          if (billing) return;
          setBilling(true);
          try { const b = await api.post<PurchaseBill>(`/api/v1/gate/tokens/${id}/bill`, body); setBill(b); refresh(); toast(t('Bill generated')); }
          catch (e) { toast(ts((e as Error).message), true); }
          finally { setBilling(false); }
        }} />

      {(bill || d.bill) && (
        <div className="card" style={{ padding: 16 }}>
          <div className="eyebrow">{t('Purchase bill {no}', { no: d.bill?.billNo ?? '' })}</div>
          {bill ? (
            <table className="tbl"><tbody>
              {([[t('Net weight'), `${num(Number(bill.netWeightMt), 3)} MT`], [t('Less bag weight'), `− ${num(Number(bill.bagWeightMt), 3)} MT`], [t('Moisture deduction'), `${bill.moistureDeductionPct}%`],
                [t('Foreign-matter deduction'), `${bill.foreignMatterDeductionPct}%`], [t('Payable quantity'), `${num(Number(bill.payableQuintals), 2)} ${t('qtl')}`], [t('Paddy value'), rupees(Number(bill.paddyValue))],
                [t('Advance adjusted'), `− ${rupees(Number(bill.advanceAdjusted))}`], [t('Hamali'), rupees(Number(bill.hamali))], [t('Broker commission'), rupees(Number(bill.brokerCommission))],
                [t('Net payable to seller'), rupees(Number(bill.netPayableToSeller))], [t('Landed cost'), `₹${num(Number(bill.landedCostPerQuintal), 2)}/${t('qtl')}`]] as const)
                .map(([k, v]) => <tr key={k}><td>{k}</td><td className="num"><b>{v}</b></td></tr>)}
            </tbody></table>
          ) : <p>{t('{qtl} qtl · value {value} · net payable', { qtl: num(Number(d.bill!.payableQtl), 2), value: rupees(Number(d.bill!.paddyValue)) })} <b>{rupees(Number(d.bill!.netPayable))}</b></p>}
        </div>)}

      <div>
        <div className="eyebrow">{t('Journey')}</div>
        <ul className="timeline">{d.events.map((e, i) => (
          <li key={i}><b>{EVENT_LABEL[e.type] ? t(EVENT_LABEL[e.type]) : e.type}</b> · {e.actor}<small>{time(e.at)}{e.detail ? ` · ${e.detail}` : ''}</small></li>))}</ul>
        {d.events.length === 0 && <p className="muted">{t('No events recorded yet.')}</p>}
      </div>
      <Attachments recordType="GATE_TOKEN" recordId={String(d.tokenNo)} titleHint={t('Weighbridge slip')} />
    </Drawer>
  );
}

function StageAction({ d, roles, busy, act, weigh, bill }: {
  d: TokenDetail; roles: string[]; busy: boolean; act: (path: string, body?: unknown) => void;
  weigh: (w: Capture) => void; bill: (b: unknown) => void;
}) {
  const action = <StageActionInner d={d} roles={roles} busy={busy} act={act} weigh={weigh} bill={bill} />;
  return <>{action}<CancelBox d={d} roles={roles} busy={busy} act={act} /></>;
}

/** Approvers can cancel a load that will not complete, up to the tare weight (before its paddy is in stock). */
function CancelBox({ d, roles, busy, act }: { d: TokenDetail; roles: string[]; busy: boolean; act: (path: string, body?: unknown) => void }) {
  const { t } = useI18n();
  const [why, setWhy] = useState('');
  if (!can(roles, 'GATE', 'CANCEL') || !['GATE_ENTRY', 'QUALITY', 'GROSS_WEIGHT', 'UNLOADING', 'TARE_WEIGHT'].includes(d.stage)) return null;
  return (
    <details><summary className="muted">{t('Cancel token')}</summary>
      <div className="formgrid">
        <label className="f" style={{ gridColumn: '1 / -1' }}>{t('Cancellation reason')}<input value={why} onChange={(e) => setWhy(e.target.value)} /></label>
        <div className="actions"><button className="btn danger" disabled={busy || !why.trim()} onClick={() => act('cancel', { reason: why.trim() })}>{t('Cancel token')}</button></div>
      </div>
    </details>);
}

function StageActionInner({ d, roles, busy, act, weigh, bill }: {
  d: TokenDetail; roles: string[]; busy: boolean; act: (path: string, body?: unknown) => void;
  weigh: (w: Capture) => void; bill: (b: unknown) => void;
}) {
  const { t } = useI18n();
  const [moist, setMoist] = useState('17.2'); const [fm, setFm] = useState('0.8'); const [reason, setReason] = useState('');
  const [godown, setGodown] = useState('Silo 1'); const [stack, setStack] = useState(''); const [bags, setBags] = useState(String(d.bags ?? ''));
  const [rate, setRate] = useState('2320'); const [advance, setAdvance] = useState('0');
  const gateWork = can(roles, 'GATE', 'CREATE');
  if (d.stage === 'EXITED' || d.stage === 'REJECTED' || d.stage === 'CANCELLED') return null;
  const box = (title: string, body: React.ReactNode) => <div className="card" style={{ padding: 18 }}><div className="eyebrow">{title}</div>{body}</div>;
  const rejectBox = (
    <div className="formgrid">
      <label className="f" style={{ gridColumn: '1 / -1' }}>{t('Reject reason (only if rejecting)')}<input value={reason} onChange={(e) => setReason(e.target.value)} placeholder={t('e.g. moisture above the acceptance limit')} /></label>
      <div className="actions"><button className="btn danger" disabled={busy || !reason.trim()} onClick={() => act('reject', { reason })}>{t('Reject')}</button></div>
    </div>);

  switch (d.stage) {
    case 'GATE_ENTRY':
      return gateWork ? box(t('Gate desk'), <>
        <button className="btn primary" disabled={busy} onClick={() => act('send-to-quality')}>{t('Send to quality desk')}</button>
        <details className="mt"><summary className="muted">{t('Turn the vehicle away at the gate')}</summary>{rejectBox}</details>
      </>) : null;
    case 'QUALITY':
      return (gateWork || can(roles, 'QC', 'CREATE')) ? box(t('Quality desk'), (
        <div className="formgrid">
          <label className="f">{t('Moisture %')}<input type="number" step="0.1" min="0" max="40" value={moist} onChange={(e) => setMoist(e.target.value)} /></label>
          <label className="f">{t('Foreign matter %')}<input type="number" step="0.1" min="0" max="20" value={fm} onChange={(e) => setFm(e.target.value)} /></label>
          <label className="f" style={{ gridColumn: '1 / -1' }}>{t('Reject reason (only if rejecting)')}<input value={reason} onChange={(e) => setReason(e.target.value)} placeholder={t('e.g. moisture above the acceptance limit')} /></label>
          <div className="actions"><button className="btn primary" disabled={busy || moist === '' || fm === ''} onClick={() => act('quality', { moisturePct: Number(moist), foreignMatterPct: Number(fm) })}>{t('Accept')}</button>
            <button className="btn danger" disabled={busy || !reason.trim()} onClick={() => act('reject', { reason })}>{t('Reject')}</button></div>
        </div>)) : null;
    case 'GROSS_WEIGHT':
    case 'TARE_WEIGHT':
      return gateWork ? <WeighbridgePanel kind={d.stage === 'GROSS_WEIGHT' ? 'Gross' : 'Tare'} busy={busy} onCapture={weigh} tokenId={d.id} belowKg={d.stage === 'TARE_WEIGHT' ? Number(d.weighments.find((w) => w.kind === 'GROSS')?.kg) || undefined : undefined} /> : null;
    case 'UNLOADING':
      return (gateWork || can(roles, 'INVENTORY', 'CREATE')) ? box(t('Yard'), (
        <form className="formgrid" onSubmit={(e) => { e.preventDefault(); act('unload', { godown, stack, bags: Number(bags) }); }}>
          <label className="f">{t('Godown / silo')}<select value={godown} onChange={(e) => setGodown(e.target.value)}>{GODOWNS.map((g) => <option key={g}>{g}</option>)}</select></label>
          <label className="f">{t('Stack')}<input value={stack} onChange={(e) => setStack(e.target.value)} placeholder={t('optional')} /></label>
          <label className="f">{t('Bags unloaded')}<input type="number" min="1" required value={bags} onChange={(e) => setBags(e.target.value)} /></label>
          <div className="actions" style={{ alignSelf: 'end' }}><button className="btn primary" disabled={busy}>{t('Unloading complete')}</button></div>
        </form>)) : null;
    case 'BILLING':
      return can(roles, 'PURCHASE', 'CREATE') ? box(t('Office · purchase bill'), (
        <form className="formgrid" onSubmit={(e) => { e.preventDefault(); bill({ ratePerQuintal: Number(rate), advanceOutstanding: Number(advance) }); }}>
          <label className="f">{t('Rate (₹ per quintal)')}<input type="number" min="1" step="0.01" required value={rate} onChange={(e) => setRate(e.target.value)} /></label>
          <label className="f">{t('Advance outstanding (₹)')}<input type="number" min="0" step="0.01" required value={advance} onChange={(e) => setAdvance(e.target.value)} /></label>
          <div className="actions"><button className="btn primary" disabled={busy}>{t('Generate bill')}</button></div>
        </form>)) : <div className="notice">{t('Waiting for the office to generate the bill.')}</div>;
    case 'GATE_PASS':
      return gateWork ? box(t('Gate desk'), <button className="btn primary" disabled={busy} onClick={() => act('exit')}>{t('Issue gate pass · vehicle exits')}</button>) : null;
    default:
      return null;
  }
}
