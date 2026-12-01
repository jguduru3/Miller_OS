import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import type { AttendanceRow, LabourRoster, PieceRow, WageSheet, WageSheetRow } from '../api/types';
import { useAuth } from '../auth/auth';
import { Card, Chip, Drawer, Skeleton, useToast } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import type { MessageKey } from '../i18n/messages';
import { can } from '../lib/access';
import { date, inr, num, rupees } from '../lib/format';
import { PageHead, usePlant } from '../shell/Shell';

const KIND_LABEL: Record<string, MessageKey> = { PERMANENT: 'Permanent', CASUAL: 'Casual', HAMALI: 'Hamali' };
const ACT_LABEL: Record<string, MessageKey> = { UNLOAD: 'Unloading', LOAD: 'Loading', STACK: 'Stacking', OTHER: 'Other' };
const STATUS_TONE = { DRAFT: 'warn', APPROVED: 'info', PAID: 'ok' } as const;
const STATUS_LABEL: Record<string, MessageKey> = { DRAFT: 'Waiting for approval', APPROVED: 'Approved', PAID: 'Paid' };
const day = (n = 0) => new Date(Date.now() + 5.5 * 3600e3 + n * 864e5).toISOString().slice(0, 10);

function usePost(keys: string[]) {
  const { api } = useAuth();
  const { ts } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  return useMutation({ mutationFn: ({ path, body }: { path: string; body: unknown }) => api.post<Record<string, unknown>>(path, body),
    onSuccess: () => keys.forEach((k) => qc.invalidateQueries({ queryKey: [k] })), onError: (e: Error) => toast(ts(e.message), true) });
}

export function Labour() {
  const { t } = useI18n();
  const tabs: [string, MessageKey][] = [['attendance', 'Attendance'], ['hamali', 'Hamali work'], ['wages', 'Wage sheets'], ['workers', 'Workers']];
  const [tab, setTab] = useState('attendance');
  return (
    <>
      <PageHead eyebrow={t('Operations')} title={t('Labour')} sub={t('Attendance, hamali bags checked against the gate, and wage sheets approved by a second person')}
        actions={<div className="segctl" role="group" aria-label={t('Section')}>{tabs.map(([k, l]) => <button key={k} className={tab === k ? 'on' : ''} aria-pressed={tab === k} onClick={() => setTab(k)}>{t(l)}</button>)}</div>} />
      {tab === 'attendance' && <Attendance />}
      {tab === 'hamali' && <Hamali />}
      {tab === 'wages' && <Wages />}
      {tab === 'workers' && <Workers />}
    </>
  );
}

function Attendance() {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const [d, setD] = useState(day());
  const q = useQuery({ queryKey: ['attendance', plantId, d], queryFn: () => api.get<AttendanceRow[]>(`/api/v1/labour/plants/${plantId}/attendance?date=${d}`), enabled: !!plantId });
  const [marks, setMarks] = useState<Record<string, string>>({});
  useEffect(() => { setMarks(Object.fromEntries((q.data ?? []).filter((r) => r.status).map((r) => [r.workerId, r.status as string]))); }, [q.data]);
  const post = usePost(['attendance', 'wage-sheets']);
  const rows = q.data ?? [];
  const locked = rows.some((r) => r.locked);
  const work = can(me.roles, 'LABOUR', 'CREATE') && !locked;
  const present = Object.values(marks).filter((s) => s === 'P').length, half = Object.values(marks).filter((s) => s === 'H').length;
  return (
    <Card title={t('Attendance')} sub={t('Present: {p} · half day: {h}', { p: present, h: half })}
      right={<input type="date" aria-label={t('Date')} value={d} max={day()} onChange={(e) => setD(e.target.value)} style={{ width: 'auto' }} />}>
      {locked && <div className="notice">{t('This day is in an approved wage sheet and can no longer be changed.')}</div>}
      {q.isError ? <div className="notice bad">{ts((q.error as Error).message)}</div> : q.isLoading ? <Skeleton /> : rows.length === 0 ? <p className="muted">{t('No workers yet. Add them under Workers.')}</p> : (<>
        <div className="tblwrap"><table className="tbl">
          <tbody>{rows.map((r) => (
            <tr key={r.workerId}><td><b>{r.name}</b> <span className="muted">{r.code}</span><div className="muted" style={{ fontSize: 12 }}>{t(KIND_LABEL[r.kind])}{r.gangName ? ` · ${r.gangName}` : ''}</div></td>
              <td style={{ width: 1, whiteSpace: 'nowrap' }}><div className="segctl" role="group" aria-label={t('Attendance for {name}', { name: r.name })}>
                {(['P', 'H', 'A'] as const).map((s) => <button key={s} type="button" disabled={!work} className={marks[r.workerId] === s ? 'on' : ''} aria-pressed={marks[r.workerId] === s}
                  title={t(s === 'P' ? 'Present' : s === 'H' ? 'Half day' : 'Absent')} onClick={() => setMarks({ ...marks, [r.workerId]: s })}>{s}</button>)}</div></td></tr>))}</tbody>
        </table></div>
        {work && <div className="actions mt"><button className="btn primary" disabled={post.isPending || Object.keys(marks).length === 0}
          onClick={() => post.mutate({ path: '/api/v1/labour/attendance', body: { plantId, date: d, marks: Object.entries(marks).map(([workerId, status]) => ({ workerId, status })) } },
            { onSuccess: (r) => toast(t('Attendance saved: {n}', { n: Number(r.marked) })) })}>{t('Save attendance')}</button></div>}
      </>)}
    </Card>
  );
}

function Hamali() {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t } = useI18n();
  const toast = useToast();
  const roster = useQuery({ queryKey: ['roster', plantId], queryFn: () => api.get<LabourRoster>(`/api/v1/labour/plants/${plantId}/roster`), enabled: !!plantId });
  const list = useQuery({ queryKey: ['piece-work', plantId], queryFn: () => api.get<PieceRow[]>(`/api/v1/labour/plants/${plantId}/piece-work?from=${day(-13)}&to=${day()}`), enabled: !!plantId });
  const post = usePost(['piece-work', 'wage-sheets']);
  const [f, setF] = useState({ gangId: '', date: day(), activity: 'UNLOAD', bags: '', ratePerBag: '6', overrideReason: '' });
  const [needReason, setNeedReason] = useState(false);
  return (
    <>
      {can(me.roles, 'LABOUR', 'CREATE') && (
        <Card title={t('Record hamali work')} sub={t('Unloading is checked against the gate, loading against the bags dispatched that day')}>
          <form className="formgrid" onSubmit={(e) => { e.preventDefault(); post.mutate({ path: '/api/v1/labour/piece-work', body: { ...f, bags: Number(f.bags), ratePerBag: Number(f.ratePerBag), overrideReason: f.overrideReason || null } },
            { onSuccess: (r) => { toast(t('{bags} bags recorded: {amount}', { bags: f.bags, amount: rupees(Number(r.amount)) })); setF({ ...f, bags: '', overrideReason: '' }); setNeedReason(false); },
              onError: (e: Error) => { if (/gate recorded|Dispatches recorded/.test(e.message)) setNeedReason(true); } }); }}>
            <label className="f">{t('Gang')}<select required value={f.gangId} onChange={(e) => setF({ ...f, gangId: e.target.value })}><option value="">{t('Choose…')}</option>
              {(roster.data?.gangs ?? []).filter((g) => g.active).map((g) => <option key={g.id} value={g.id}>{g.name}</option>)}</select></label>
            <label className="f">{t('Date')}<input required type="date" max={day()} value={f.date} onChange={(e) => setF({ ...f, date: e.target.value })} /></label>
            <label className="f">{t('Work')}<select value={f.activity} onChange={(e) => setF({ ...f, activity: e.target.value })}>{Object.keys(ACT_LABEL).map((a) => <option key={a} value={a}>{t(ACT_LABEL[a])}</option>)}</select></label>
            <label className="f">{t('Bags')}<input required type="number" min="1" value={f.bags} onChange={(e) => setF({ ...f, bags: e.target.value })} /></label>
            <label className="f">{t('Rate per bag (₹)')}<input required type="number" min="0.01" max="100" step="0.01" value={f.ratePerBag} onChange={(e) => setF({ ...f, ratePerBag: e.target.value })} /></label>
            {needReason && <label className="f" style={{ gridColumn: '1 / -1' }}>{t('Why are more bags claimed than were recorded?')}<input autoFocus required minLength={10} value={f.overrideReason} onChange={(e) => setF({ ...f, overrideReason: e.target.value })} /></label>}
            <div className="actions" style={{ alignSelf: 'end' }}><button className="btn primary" disabled={post.isPending}>{t('Record work')}</button></div>
          </form>
        </Card>)}
      <Card className="mt" title={t('Last two weeks')}>
        {!list.data ? <Skeleton /> : list.data.length === 0 ? <p className="muted">{t('No hamali work recorded yet.')}</p> : (
          <div className="tblwrap"><table className="tbl">
            <thead><tr><th>{t('Date')}</th><th>{t('Gang')}</th><th>{t('Work')}</th><th className="num">{t('Bags')}</th><th className="num">{t('Gate recorded')}</th><th className="num">{t('Amount')}</th></tr></thead>
            <tbody>{list.data.map((p) => (
              <tr key={p.id}><td>{date(p.date)}</td><td>{p.gangName}</td><td>{t(ACT_LABEL[p.activity])}</td><td className="num">{num(p.bags)}</td>
                <td className="num">{p.recordedBags != null ? num(p.recordedBags) : '–'}{p.overrideReason && <div><Chip tone="warn">{t('Over the record')}</Chip><div className="muted" style={{ fontSize: 12 }}>{p.overrideReason}</div></div>}</td>
                <td className="num">{rupees(Number(p.amount))}</td></tr>))}</tbody>
          </table></div>)}
      </Card>
    </>
  );
}

function Wages() {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t } = useI18n();
  const toast = useToast();
  const q = useQuery({ queryKey: ['wage-sheets', plantId], queryFn: () => api.get<WageSheetRow[]>(`/api/v1/labour/plants/${plantId}/wage-sheets`), enabled: !!plantId });
  const post = usePost(['wage-sheets', 'alerts']);
  const [p, setP] = useState({ from: day(-6), to: day() });
  const [open, setOpen] = useState<string | null>(null);
  return (
    <>
      {can(me.roles, 'LABOUR', 'CREATE') && (
        <Card title={t('Prepare a wage sheet')} sub={t('PF, ESI and the minimum wage follow Mill settings; confirm them with your accountant')}>
          <form className="formgrid" onSubmit={(e) => { e.preventDefault(); post.mutate({ path: '/api/v1/labour/wage-sheets', body: { plantId, from: p.from, to: p.to } },
            { onSuccess: (r) => { toast(t('Wage sheet prepared: workers {n}, to pay {net}', { n: Number(r.lines), net: inr(Number(r.net)) })); setOpen(String(r.id)); } }); }}>
            <label className="f">{t('From')}<input required type="date" value={p.from} max={p.to} onChange={(e) => setP({ ...p, from: e.target.value })} /></label>
            <label className="f">{t('To')}<input required type="date" value={p.to} min={p.from} max={day()} onChange={(e) => setP({ ...p, to: e.target.value })} /></label>
            <div className="actions" style={{ alignSelf: 'end' }}><button className="btn primary" disabled={post.isPending}>{t('Prepare')}</button></div>
          </form>
        </Card>)}
      <Card className="mt" title={t('Wage sheets')}>
        {!q.data ? <Skeleton /> : q.data.length === 0 ? <p className="muted">{t('No wage sheets yet.')}</p> : (
          <div className="tblwrap"><table className="tbl">
            <thead><tr><th>{t('Period')}</th><th>{t('Status')}</th><th className="num">{t('Workers')}</th><th className="num">{t('Gross')}</th><th className="num">{t('To pay')}</th><th /></tr></thead>
            <tbody>{q.data.map((s) => (
              <tr key={s.id}><td><b>{date(s.fromDate)} – {date(s.toDate)}</b><div className="muted" style={{ fontSize: 12 }}>{t('prepared by {who}', { who: s.preparedBy })}{s.approvedBy ? ` · ${t('approved by {who}', { who: s.approvedBy })}` : ''}</div></td>
                <td><Chip tone={STATUS_TONE[s.status]}>{t(STATUS_LABEL[s.status])}</Chip>{Number(s.belowMinimum) > 0 && <> <Chip tone="bad">{t('Below minimum wage: {n}', { n: s.belowMinimum })}</Chip></>}</td>
                <td className="num">{s.workers}</td><td className="num">{inr(Number(s.gross))}</td><td className="num"><b>{inr(Number(s.net))}</b></td>
                <td><button className="btn sm" onClick={() => setOpen(s.id)}>{t('Open')}</button></td></tr>))}</tbody>
          </table></div>)}
      </Card>
      {open && <SheetDrawer id={open} onClose={() => setOpen(null)} />}
    </>
  );
}

function SheetDrawer({ id, onClose }: { id: string; onClose: () => void }) {
  const { api } = useAuth();
  const { me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const q = useQuery({ queryKey: ['wage-sheet', id], queryFn: () => api.get<WageSheet>(`/api/v1/labour/wage-sheets/${id}`) });
  const post = usePost(['wage-sheet', 'wage-sheets', 'alerts', 'roster']);
  const [note, setNote] = useState('');
  const [pay, setPay] = useState<{ workerId: string; name: string; net: number; mode: string; reference: string } | null>(null);
  const s = q.data;
  const below = (s?.lines ?? []).filter((l) => l.belowMinimum).length;
  return (
    <Drawer eyebrow={t('Wage sheet')} title={s ? `${date(s.fromDate)} – ${date(s.toDate)}` : '…'} onClose={onClose}>
      {q.isError ? <div className="notice bad">{ts((q.error as Error).message)}</div> : !s ? <Skeleton /> : (
        <div style={{ display: 'grid', gap: 16 }}>
          <div className="kv"><div><small>{t('Gross')}</small>{inr(Number(s.gross))}</div><div><small>{t('To pay')}</small>{inr(Number(s.net))}</div>
            <div><small>{t('PF (both shares)')}</small>{inr(Number(s.pfTotal))}</div><div><small>{t('ESI (both shares)')}</small>{inr(Number(s.esiTotal))}</div></div>
          <div className="tblwrap"><table className="tbl">
            <thead><tr><th>{t('Worker')}</th><th className="num">{t('Days')}</th><th className="num">{t('Gross')}</th><th className="num">{t('Deductions')}</th><th className="num">{t('Net')}</th><th /></tr></thead>
            <tbody>{s.lines.map((l) => (
              <tr key={l.workerId}><td><b>{l.name}</b> <span className="muted" style={{ whiteSpace: 'nowrap' }}>{l.code}</span>{l.belowMinimum && <div><Chip tone="bad">{t('Below minimum wage')}</Chip></div>}
                {(JSON.parse(l.notes || '[]') as string[]).filter((n) => !/minimum/.test(n)).map((n) => <div key={n} className="muted" style={{ fontSize: 12 }}>{ts(n)}</div>)}</td>
                <td className="num">{num(Number(l.days), 1)}</td>
                <td className="num">{rupees(Number(l.gross))}{Number(l.pieceWages) > 0 && <div className="muted" style={{ fontSize: 12 }}>{t('bags {amount}', { amount: rupees(Number(l.pieceWages)) })}</div>}</td>
                <td className="num">{rupees(Number(l.pfEmployee) + Number(l.esiEmployee) + Number(l.advanceRecovered))}{Number(l.advanceRecovered) > 0 && <div className="muted" style={{ fontSize: 12 }}>{t('advance {amount}', { amount: rupees(Number(l.advanceRecovered)) })}</div>}</td>
                <td className="num"><b>{rupees(Number(l.net))}</b></td>
                <td style={{ whiteSpace: 'nowrap' }}>{l.paidMode ? <><Chip tone="ok">{t('Paid')}</Chip><div className="muted" style={{ fontSize: 12 }}>{t(l.paidMode === 'CASH' ? 'Cash' : 'Bank')}</div></>
                  : s.status !== 'DRAFT' && can(me.roles, 'LABOUR', 'CREATE') && <button className="btn sm primary" onClick={() => setPay({ workerId: l.workerId, name: l.name, net: Number(l.net), mode: Number(l.net) > 10000 ? 'BANK' : 'CASH', reference: '' })}>{t('Pay')}</button>}</td></tr>))}</tbody>
          </table></div>
          {pay && (
            <form className="formgrid" onSubmit={(e) => { e.preventDefault(); post.mutate({ path: `/api/v1/labour/wage-sheets/${id}/pay`, body: { workerId: pay.workerId, mode: pay.mode, reference: pay.reference || null } },
              { onSuccess: () => { toast(t('{name} paid {amount}', { name: pay.name, amount: rupees(pay.net) })); setPay(null); } }); }}>
              <div className="eyebrow" style={{ gridColumn: '1 / -1' }}>{pay.name} · {rupees(pay.net)}</div>
              <label className="f">{t('Paid by')}<select value={pay.mode} onChange={(e) => setPay({ ...pay, mode: e.target.value })}><option value="CASH">{t('Cash')}</option><option value="BANK">{t('Bank')}</option></select></label>
              {pay.mode === 'BANK' && <label className="f">{t('Bank reference (UTR)')}<input required minLength={6} value={pay.reference} onChange={(e) => setPay({ ...pay, reference: e.target.value })} /></label>}
              <div className="actions" style={{ alignSelf: 'end' }}><button className="btn primary" disabled={post.isPending}>{t('Record payment')}</button><button type="button" className="btn" onClick={() => setPay(null)}>{t('Cancel')}</button></div>
            </form>)}
          {s.status === 'DRAFT' && can(me.roles, 'LABOUR', 'APPROVE') && (
            <div className="formgrid">
              {below > 0 && <label className="f" style={{ gridColumn: '1 / -1' }}>{t('Why approve pay below the minimum wage?')}<input value={note} onChange={(e) => setNote(e.target.value)} /></label>}
              <div className="actions"><button className="btn primary" disabled={post.isPending} onClick={() => post.mutate({ path: `/api/v1/labour/wage-sheets/${id}/approve`, body: { note: note || null } },
                { onSuccess: () => toast(t('Wage sheet approved')) })}>{t('Approve')}</button></div>
            </div>)}
          {s.approvalNote && <p className="muted">{t('Approval note')}: {s.approvalNote}</p>}
        </div>)}
    </Drawer>
  );
}

function Workers() {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t } = useI18n();
  const toast = useToast();
  const q = useQuery({ queryKey: ['roster', plantId], queryFn: () => api.get<LabourRoster>(`/api/v1/labour/plants/${plantId}/roster`), enabled: !!plantId });
  const post = usePost(['roster', 'attendance']);
  const blank = { code: '', name: '', kind: 'HAMALI', dailyRate: '', gangId: '', leader: false, uan: '', esiNo: '', mobile: '' };
  const [w, setW] = useState(blank);
  const [gang, setGang] = useState('');
  const [adv, setAdv] = useState<{ id: string; name: string; amount: string; reason: string } | null>(null);
  const hire = can(me.roles, 'LABOUR', 'APPROVE');
  return (
    <>
      <Card title={t('Workers')}>
        {!q.data ? <Skeleton /> : q.data.workers.length === 0 ? <p className="muted">{t('No workers yet.')}</p> : (
          <div className="tblwrap"><table className="tbl">
            <thead><tr><th>{t('Worker')}</th><th>{t('Kind')}</th><th className="num">{t('Daily rate')}</th><th className="num">{t('Advance due')}</th><th /></tr></thead>
            <tbody>{q.data.workers.filter((x) => x.active).map((x) => (
              <tr key={x.id}><td><b>{x.name}</b> <span className="muted" style={{ whiteSpace: 'nowrap' }}>{x.code}</span>{x.leader && <> <Chip tone="info">{t('Gang leader')}</Chip></>}
                <div className="muted" style={{ fontSize: 12 }}>{x.gangName ?? ''}{x.uan ? ` · UAN ${x.uan}` : ''}</div></td>
                <td>{t(KIND_LABEL[x.kind])}</td><td className="num">{x.dailyRate != null ? rupees(Number(x.dailyRate)) : '–'}</td>
                <td className="num">{Number(x.advanceOutstanding) > 0 ? rupees(Number(x.advanceOutstanding)) : '–'}</td>
                <td>{can(me.roles, 'LABOUR', 'CREATE') && <button className="btn sm" onClick={() => setAdv({ id: x.id, name: x.name, amount: '', reason: '' })}>{t('Advance')}</button>}</td></tr>))}</tbody>
          </table></div>)}
        {adv && (
          <form className="formgrid mt" onSubmit={(e) => { e.preventDefault(); post.mutate({ path: '/api/v1/labour/advances', body: { workerId: adv.id, amount: Number(adv.amount), mode: 'CASH', reason: adv.reason } },
            { onSuccess: () => { toast(t('Advance of {amount} to {name} recorded', { amount: rupees(Number(adv.amount)), name: adv.name })); setAdv(null); } }); }}>
            <label className="f">{t('Advance to {name} (₹, cash)', { name: adv.name })}<input autoFocus required type="number" min="1" value={adv.amount} onChange={(e) => setAdv({ ...adv, amount: e.target.value })} /></label>
            <label className="f">{t('Reason')}<input required minLength={3} value={adv.reason} onChange={(e) => setAdv({ ...adv, reason: e.target.value })} /></label>
            <div className="actions" style={{ alignSelf: 'end' }}><button className="btn primary" disabled={post.isPending}>{t('Give advance')}</button><button type="button" className="btn" onClick={() => setAdv(null)}>{t('Cancel')}</button></div>
          </form>)}
      </Card>
      {hire && (
        <div className="grid g2 mt">
          <Card title={t('Add a worker')}>
            <form className="formgrid" onSubmit={(e) => { e.preventDefault(); post.mutate({ path: '/api/v1/labour/workers', body: { plantId, ...w, dailyRate: w.dailyRate ? Number(w.dailyRate) : null, gangId: w.gangId || null,
              uan: w.uan || null, esiNo: w.esiNo || null, mobile: w.mobile || null } }, { onSuccess: (r) => { toast(t('Worker {code} added', { code: String(r.code) })); setW({ ...blank, kind: w.kind, gangId: w.gangId }); } }); }}>
              <label className="f">{t('Code')}<input required value={w.code} onChange={(e) => setW({ ...w, code: e.target.value })} placeholder="W-101" /></label>
              <label className="f">{t('Name')}<input required value={w.name} onChange={(e) => setW({ ...w, name: e.target.value })} /></label>
              <label className="f">{t('Kind')}<select value={w.kind} onChange={(e) => setW({ ...w, kind: e.target.value })}>{Object.keys(KIND_LABEL).map((k) => <option key={k} value={k}>{t(KIND_LABEL[k])}</option>)}</select></label>
              {w.kind === 'HAMALI' ? <label className="f">{t('Gang')}<select required value={w.gangId} onChange={(e) => setW({ ...w, gangId: e.target.value })}><option value="">{t('Choose…')}</option>
                {(q.data?.gangs ?? []).map((g) => <option key={g.id} value={g.id}>{g.name}</option>)}</select></label>
                : <label className="f">{t('Daily rate (₹)')}<input required type="number" min="1" value={w.dailyRate} onChange={(e) => setW({ ...w, dailyRate: e.target.value })} /></label>}
              {w.kind === 'HAMALI' && <label className="f" style={{ flexDirection: 'row', alignItems: 'center', gap: 8, alignSelf: 'end' }}><input type="checkbox" style={{ width: 18, height: 18 }} checked={w.leader} onChange={(e) => setW({ ...w, leader: e.target.checked })} />{t('Gang leader')}</label>}
              <label className="f">{t('UAN (PF), if any')}<input inputMode="numeric" value={w.uan} onChange={(e) => setW({ ...w, uan: e.target.value })} /></label>
              <label className="f">{t('Mobile')}<input inputMode="tel" value={w.mobile} onChange={(e) => setW({ ...w, mobile: e.target.value })} /></label>
              <div className="actions" style={{ alignSelf: 'end' }}><button className="btn primary" disabled={post.isPending}>{t('Add worker')}</button></div>
            </form>
          </Card>
          <Card title={t('Add a gang')}>
            <form className="formgrid" onSubmit={(e) => { e.preventDefault(); post.mutate({ path: '/api/v1/labour/gangs', body: { plantId, name: gang } }, { onSuccess: () => { toast(t('Gang added')); setGang(''); } }); }}>
              <label className="f">{t('Gang name')}<input required value={gang} onChange={(e) => setGang(e.target.value)} placeholder={t('For example, the leader’s name')} /></label>
              <div className="actions" style={{ alignSelf: 'end' }}><button className="btn primary" disabled={post.isPending}>{t('Add gang')}</button></div>
            </form>
          </Card>
        </div>)}
    </>
  );
}
