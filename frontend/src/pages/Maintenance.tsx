import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import type { BreakdownRow, MachineRow, MaintTaskRow, ReliabilityRow } from '../api/types';
import { useAuth } from '../auth/auth';
import { Card, Chip, Skeleton, useToast } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import type { MessageKey } from '../i18n/messages';
import { can } from '../lib/access';
import { date, dateTime, inr, num } from '../lib/format';
import { PageHead, usePlant } from '../shell/Shell';

const KINDS = ['PRECLEANER', 'DESTONER', 'HUSKER', 'SEPARATOR', 'WHITENER', 'POLISHER', 'GRADER', 'SORTER', 'DRYER', 'BOILER', 'PARBOILING', 'ELEVATOR', 'CONVEYOR', 'GENERATOR', 'WEIGHBRIDGE', 'COMPRESSOR', 'OTHER'];
const KIND_LABEL: Record<string, MessageKey> = { PRECLEANER: 'Pre-cleaner', DESTONER: 'Destoner', HUSKER: 'Husker', SEPARATOR: 'Paddy separator', WHITENER: 'Whitener', POLISHER: 'Polisher',
  GRADER: 'Grader', SORTER: 'Colour sorter', DRYER: 'Dryer', BOILER: 'Boiler', PARBOILING: 'Parboiling plant', ELEVATOR: 'Elevator', CONVEYOR: 'Conveyor', GENERATOR: 'Generator',
  WEIGHBRIDGE: 'Weighbridge', COMPRESSOR: 'Compressor', OTHER: 'Other' };
const DUE_TONE = { OK: 'ok', DUE_SOON: 'warn', OVERDUE: 'bad' } as const;
const DUE_LABEL: Record<string, MessageKey> = { OK: 'On schedule', DUE_SOON: 'Due soon', OVERDUE: 'Overdue' };
const day = (n = 0) => new Date(Date.now() + 5.5 * 3600e3 + n * 864e5).toISOString().slice(0, 10);
/** Downtime as people say it: minutes under an hour, hours after. */
const hours = (min: number | null) => (min == null ? '–' : min < 60 ? `${Math.round(min)} min` : `${num(min / 60, 1)} h`);

export function Maintenance() {
  const { me } = usePlant();
  const { t } = useI18n();
  const maint = can(me.roles, 'MAINTENANCE', 'VIEW');
  const tabs: [string, MessageKey][] = [['machines', 'Machines'], ...(maint ? [['due', 'Due work']] as [string, MessageKey][] : []), ['breakdowns', 'Breakdowns'],
    ...(can(me.roles, 'MAINTENANCE', 'APPROVE') ? [['register', 'Register']] as [string, MessageKey][] : [])];
  const [tab, setTab] = useState(maint ? 'due' : 'machines');
  return (
    <>
      <PageHead eyebrow={t('Operations')} title={t('Maintenance')} sub={t('Machines, scheduled and statutory upkeep, and breakdowns with downtime')}
        actions={<div className="segctl" role="group" aria-label={t('Section')}>{tabs.map(([k, l]) => <button key={k} className={tab === k ? 'on' : ''} aria-pressed={tab === k} onClick={() => setTab(k)}>{t(l)}</button>)}</div>} />
      {tab === 'machines' && <Machines />}
      {tab === 'due' && <DueWork />}
      {tab === 'breakdowns' && <Breakdowns />}
      {tab === 'register' && <Register />}
    </>
  );
}

function usePost(keys: string[]) {
  const { api } = useAuth();
  const { ts } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  return useMutation({ mutationFn: ({ path, body }: { path: string; body: unknown }) => api.post<Record<string, unknown>>(path, body),
    onSuccess: () => keys.forEach((k) => qc.invalidateQueries({ queryKey: [k] })), onError: (e: Error) => toast(ts(e.message), true) });
}

function Machines() {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const q = useQuery({ queryKey: ['machines', plantId], queryFn: () => api.get<MachineRow[]>(`/api/v1/maintenance/plants/${plantId}/machines`), enabled: !!plantId });
  const post = usePost(['machines', 'maint-tasks', 'breakdowns', 'alerts']);
  const [reading, setReading] = useState<{ id: string; code: string; hours: string } | null>(null);
  const [report, setReport] = useState<{ id: string; code: string; severity: string; description: string } | null>(null);
  const work = can(me.roles, 'MAINTENANCE', 'CREATE') || can(me.roles, 'PRODUCTION', 'CREATE');
  const rows = (q.data ?? []).filter((m) => m.status === 'ACTIVE');
  return (
    <Card title={t('Machines')}>
      {q.isError ? <div className="notice bad">{ts((q.error as Error).message)}</div> : q.isLoading ? <Skeleton /> : rows.length === 0 ? <p className="muted">{t('No machines registered yet.')}</p> : (
        <div className="tblwrap"><table className="tbl">
          <thead><tr><th>{t('Machine')}</th><th>{t('State')}</th><th className="num">{t('Hour meter')}</th><th>{t('Upkeep')}</th><th /></tr></thead>
          <tbody>{rows.map((m) => (
            <tr key={m.id}><td><b>{m.code}</b> · {m.name}<div className="muted" style={{ fontSize: 12 }}>{t(KIND_LABEL[m.kind] ?? 'Other')}{m.line ? ` · ${m.line}` : ''}</div></td>
              <td>{m.openBreakdownId ? <><Chip tone={m.openSeverity === 'STOPPED' ? 'bad' : 'warn'}>{t(m.openSeverity === 'STOPPED' ? 'Stopped' : 'Running degraded')}</Chip>
                <div className="muted" style={{ fontSize: 12 }}>{t('since {time}', { time: dateTime(m.openSince!) })} · {m.openDescription}</div></> : <Chip tone="ok">{t('Running')}</Chip>}</td>
              <td className="num">{m.meterHours != null ? `${num(Number(m.meterHours), 1)} h` : '–'}</td>
              <td>{Number(m.overdue) > 0 && <Chip tone="bad">{t('Overdue: {n}', { n: m.overdue })}</Chip>} {Number(m.dueSoon) > 0 && <Chip tone="warn">{t('Due soon: {n}', { n: m.dueSoon })}</Chip>}
                {Number(m.overdue) + Number(m.dueSoon) === 0 && <span className="muted">{t('On schedule')}</span>}</td>
              <td style={{ whiteSpace: 'nowrap' }}>{work && <>
                <button className="btn sm" onClick={() => setReading({ id: m.id, code: m.code, hours: '' })}>{t('Meter')}</button>{' '}
                {!m.openBreakdownId && <button className="btn sm danger" onClick={() => setReport({ id: m.id, code: m.code, severity: 'STOPPED', description: '' })}>{t('Report breakdown')}</button>}</>}</td></tr>))}</tbody>
        </table></div>)}
      {reading && (
        <form className="formgrid mt" onSubmit={(e) => { e.preventDefault(); post.mutate({ path: `/api/v1/maintenance/machines/${reading.id}/readings`, body: { hours: Number(reading.hours) } },
          { onSuccess: () => { toast(t('Meter reading saved for {code}', { code: reading.code })); setReading(null); } }); }}>
          <label className="f">{t('Hour meter for {code} (h)', { code: reading.code })}<input autoFocus required type="number" min="0" step="0.1" value={reading.hours} onChange={(e) => setReading({ ...reading, hours: e.target.value })} /></label>
          <div className="actions" style={{ alignSelf: 'end' }}><button className="btn primary" disabled={post.isPending}>{t('Save')}</button><button type="button" className="btn" onClick={() => setReading(null)}>{t('Cancel')}</button></div>
        </form>)}
      {report && (
        <form className="formgrid mt" onSubmit={(e) => { e.preventDefault(); post.mutate({ path: '/api/v1/maintenance/breakdowns', body: { machineId: report.id, severity: report.severity, description: report.description } },
          { onSuccess: () => { toast(t('Breakdown reported on {code}', { code: report.code })); setReport(null); } }); }}>
          <label className="f">{t('State')}<select value={report.severity} onChange={(e) => setReport({ ...report, severity: e.target.value })}>
            <option value="STOPPED">{t('Stopped')}</option><option value="DEGRADED">{t('Running degraded')}</option></select></label>
          <label className="f" style={{ gridColumn: 'span 2' }}>{t('What is wrong with {code}?', { code: report.code })}<input autoFocus required minLength={5} value={report.description} onChange={(e) => setReport({ ...report, description: e.target.value })} /></label>
          <div className="actions" style={{ alignSelf: 'end' }}><button className="btn danger" disabled={post.isPending}>{t('Report breakdown')}</button><button type="button" className="btn" onClick={() => setReport(null)}>{t('Cancel')}</button></div>
        </form>)}
    </Card>
  );
}

function DueWork() {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const q = useQuery({ queryKey: ['maint-tasks', plantId], queryFn: () => api.get<MaintTaskRow[]>(`/api/v1/maintenance/plants/${plantId}/tasks`), enabled: !!plantId });
  const post = usePost(['maint-tasks', 'machines', 'alerts']);
  const blank = { meterHours: '', notes: '', certificateNo: '', certificateValidTo: '', costInr: '', doneOn: day() };
  const [done, setDone] = useState<(MaintTaskRow & { f: typeof blank }) | null>(null);
  const work = can(me.roles, 'MAINTENANCE', 'CREATE');
  const rows = q.data ?? [];
  const when = (r: MaintTaskRow) => (r.statutory ? (r.dueOn ? t('certificate valid to {date}', { date: date(r.dueOn) }) : t('no certificate recorded'))
    : r.intervalHours != null ? t('at {h} h (now {now} h)', { h: num(Number(r.dueAtHours ?? 0), 0), now: r.meterHours != null ? num(Number(r.meterHours), 0) : '–' }) : t('on {date}', { date: date(r.dueOn!) }));
  return (
    <Card title={t('Due work')} sub={t('Statutory certificates first: running a boiler without a valid certificate is not allowed')}>
      {q.isError ? <div className="notice bad">{ts((q.error as Error).message)}</div> : q.isLoading ? <Skeleton /> : rows.length === 0 ? <p className="muted">{t('No upkeep scheduled yet.')}</p> : (
        <div className="tblwrap"><table className="tbl">
          <thead><tr><th>{t('Task')}</th><th>{t('Due')}</th><th>{t('Last done')}</th><th /></tr></thead>
          <tbody>{rows.map((r) => (
            <tr key={r.id}><td><b>{r.title}</b>{r.statutory && <> <Chip tone="info">{t('Statutory')}</Chip></>}<div className="muted" style={{ fontSize: 12 }}>{r.machineCode} · {r.machineName}</div></td>
              <td><Chip tone={DUE_TONE[r.status]}>{t(DUE_LABEL[r.status])}</Chip><div className="muted" style={{ fontSize: 12 }}>{when(r)}</div></td>
              <td className="muted">{r.lastDoneOn ? `${date(r.lastDoneOn)} · ${r.lastDoneBy}${r.certificateNo ? ` · ${r.certificateNo}` : ''}` : t('never')}</td>
              <td>{work && <button className="btn sm primary" onClick={() => setDone({ ...r, f: { ...blank, meterHours: r.meterHours != null ? String(r.meterHours) : '' } })}>{t('Done')}</button>}</td></tr>))}</tbody>
        </table></div>)}
      {done && (
        <form className="formgrid mt" onSubmit={(e) => { e.preventDefault(); const f = done.f;
          post.mutate({ path: `/api/v1/maintenance/tasks/${done.id}/done`, body: { doneOn: f.doneOn, meterHours: f.meterHours ? Number(f.meterHours) : null, notes: f.notes || null,
            certificateNo: f.certificateNo || null, certificateValidTo: f.certificateValidTo || null, costInr: f.costInr ? Number(f.costInr) : null } },
            { onSuccess: () => { toast(t('{task} recorded', { task: done.title })); setDone(null); } }); }}>
          <div className="eyebrow" style={{ gridColumn: '1 / -1' }}>{done.machineCode} · {done.title}</div>
          <label className="f">{t('Date done')}<input required type="date" max={day()} value={done.f.doneOn} onChange={(e) => setDone({ ...done, f: { ...done.f, doneOn: e.target.value } })} /></label>
          {done.intervalHours != null && <label className="f">{t('Hour meter at the time (h)')}<input required type="number" min="0" step="0.1" value={done.f.meterHours} onChange={(e) => setDone({ ...done, f: { ...done.f, meterHours: e.target.value } })} /></label>}
          {done.statutory && <>
            <label className="f">{t('Certificate number')}<input required value={done.f.certificateNo} onChange={(e) => setDone({ ...done, f: { ...done.f, certificateNo: e.target.value } })} /></label>
            <label className="f">{t('Certificate valid to')}<input required type="date" min={day(1)} value={done.f.certificateValidTo} onChange={(e) => setDone({ ...done, f: { ...done.f, certificateValidTo: e.target.value } })} /></label></>}
          <label className="f">{t('Cost (₹)')}<input type="number" min="0" step="1" value={done.f.costInr} onChange={(e) => setDone({ ...done, f: { ...done.f, costInr: e.target.value } })} /></label>
          <label className="f" style={{ gridColumn: 'span 2' }}>{t('Notes')}<input value={done.f.notes} onChange={(e) => setDone({ ...done, f: { ...done.f, notes: e.target.value } })} /></label>
          <div className="actions" style={{ alignSelf: 'end' }}><button className="btn primary" disabled={post.isPending}>{t('Record work')}</button><button type="button" className="btn" onClick={() => setDone(null)}>{t('Cancel')}</button></div>
        </form>)}
    </Card>
  );
}

function Breakdowns() {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const [period] = useState({ from: day(-29), to: day() });
  const q = useQuery({ queryKey: ['breakdowns', plantId, period.from, period.to], queryFn: () => api.get<{ breakdowns: BreakdownRow[]; reliability: ReliabilityRow[] }>(`/api/v1/maintenance/plants/${plantId}/breakdowns?from=${period.from}&to=${period.to}`), enabled: !!plantId });
  const post = usePost(['breakdowns', 'machines', 'alerts']);
  const [closing, setClosing] = useState<{ id: string; code: string; action: string; cause: string; costInr: string } | null>(null);
  const work = can(me.roles, 'MAINTENANCE', 'CREATE');
  return (
    <>
      <Card title={t('Breakdowns in the last 30 days')}>
        {q.isError ? <div className="notice bad">{ts((q.error as Error).message)}</div> : !q.data ? <Skeleton /> : q.data.breakdowns.length === 0 ? <p className="muted">{t('No breakdowns in this period.')}</p> : (
          <div className="tblwrap"><table className="tbl">
            <thead><tr><th>{t('Machine')}</th><th>{t('What happened')}</th><th className="num">{t('Down')}</th><th>{t('Fix')}</th><th /></tr></thead>
            <tbody>{q.data.breakdowns.map((b) => (
              <tr key={b.id}><td><b>{b.machineCode}</b><div className="muted" style={{ fontSize: 12 }}>{dateTime(b.startedAt)} · {b.reportedBy}</div></td>
                <td><Chip tone={b.severity === 'STOPPED' ? 'bad' : 'warn'}>{t(b.severity === 'STOPPED' ? 'Stopped' : 'Running degraded')}</Chip> {b.description}</td>
                <td className="num">{b.endedAt ? hours(b.downtimeMinutes) : <Chip tone="bad">{t('Open')}</Chip>}</td>
                <td>{b.action ?? '–'}{b.cause && <div className="muted" style={{ fontSize: 12 }}>{t('Cause')}: {b.cause}</div>}{b.costInr != null && <div className="muted" style={{ fontSize: 12 }}>{inr(Number(b.costInr))}</div>}</td>
                <td>{work && !b.endedAt && <button className="btn sm primary" onClick={() => setClosing({ id: b.id, code: b.machineCode, action: '', cause: '', costInr: '' })}>{t('Running again')}</button>}</td></tr>))}</tbody>
          </table></div>)}
        {closing && (
          <form className="formgrid mt" onSubmit={(e) => { e.preventDefault(); post.mutate({ path: `/api/v1/maintenance/breakdowns/${closing.id}/close`, body: { action: closing.action, cause: closing.cause || null, costInr: closing.costInr ? Number(closing.costInr) : null } },
            { onSuccess: (r) => { toast(t('{code} running again after {down}', { code: closing.code, down: hours(Number(r.downtimeMinutes)) })); setClosing(null); } }); }}>
            <label className="f" style={{ gridColumn: 'span 2' }}>{t('What was done to fix {code}', { code: closing.code })}<input autoFocus required minLength={10} value={closing.action} onChange={(e) => setClosing({ ...closing, action: e.target.value })} /></label>
            <label className="f">{t('Cause (if known)')}<input value={closing.cause} onChange={(e) => setClosing({ ...closing, cause: e.target.value })} /></label>
            <label className="f">{t('Cost (₹)')}<input type="number" min="0" value={closing.costInr} onChange={(e) => setClosing({ ...closing, costInr: e.target.value })} /></label>
            <div className="actions" style={{ alignSelf: 'end' }}><button className="btn primary" disabled={post.isPending}>{t('Close breakdown')}</button><button type="button" className="btn" onClick={() => setClosing(null)}>{t('Cancel')}</button></div>
          </form>)}
      </Card>
      <Card className="mt" title={t('Reliability, last 30 days')} sub={t('Stoppages only. MTBF: running hours between failures; MTTR: hours to repair')}>
        {!q.data ? <Skeleton /> : (
          <div className="tblwrap"><table className="tbl">
            <thead><tr><th>{t('Machine')}</th><th className="num">{t('Failures')}</th><th className="num">{t('Down')}</th><th className="num">MTBF</th><th className="num">MTTR</th><th className="num">{t('Available')}</th></tr></thead>
            <tbody>{q.data.reliability.map((r) => (
              <tr key={r.machineId}><td><b>{r.machineCode}</b> · {r.machineName}</td><td className="num">{r.failures}</td><td className="num">{num(Number(r.downtimeHours), 1)} h</td>
                <td className="num">{r.mtbfHours != null ? `${num(Number(r.mtbfHours), 0)} h` : '–'}</td><td className="num">{r.mttrHours != null ? `${num(Number(r.mttrHours), 1)} h` : '–'}</td>
                <td className="num" style={r.availabilityPct != null && Number(r.availabilityPct) < 95 ? { color: 'var(--bad)', fontWeight: 600 } : undefined}>{r.availabilityPct != null ? `${num(Number(r.availabilityPct), 1)}%` : '–'}</td></tr>))}</tbody>
          </table></div>)}
      </Card>
    </>
  );
}

function Register() {
  const { api } = useAuth();
  const { plantId } = usePlant();
  const { t } = useI18n();
  const toast = useToast();
  const machines = useQuery({ queryKey: ['machines', plantId], queryFn: () => api.get<MachineRow[]>(`/api/v1/maintenance/plants/${plantId}/machines`), enabled: !!plantId });
  const post = usePost(['machines', 'maint-tasks']);
  const [m, setM] = useState({ code: '', name: '', kind: 'HUSKER', line: '', installedOn: '' });
  const [tk, setTk] = useState({ machineId: '', title: '', by: 'days', every: '' });
  return (
    <div className="grid g2">
      <Card title={t('Add a machine')}>
        <form className="formgrid" onSubmit={(e) => { e.preventDefault(); post.mutate({ path: '/api/v1/maintenance/machines', body: { plantId, code: m.code, name: m.name, kind: m.kind, line: m.line || null, installedOn: m.installedOn || null } },
          { onSuccess: (r) => { toast(t('Machine {code} added', { code: String(r.code) })); setM({ code: '', name: '', kind: m.kind, line: m.line, installedOn: '' }); } }); }}>
          <label className="f">{t('Code')}<input required value={m.code} onChange={(e) => setM({ ...m, code: e.target.value })} placeholder="HUSK-1" /></label>
          <label className="f">{t('Name')}<input required value={m.name} onChange={(e) => setM({ ...m, name: e.target.value })} /></label>
          <label className="f">{t('Kind')}<select value={m.kind} onChange={(e) => setM({ ...m, kind: e.target.value })}>{KINDS.map((k) => <option key={k} value={k}>{t(KIND_LABEL[k])}</option>)}</select></label>
          <label className="f">{t('Line')}<input value={m.line} onChange={(e) => setM({ ...m, line: e.target.value })} placeholder="Line 1" /></label>
          <label className="f">{t('Installed on')}<input type="date" max={day()} value={m.installedOn} onChange={(e) => setM({ ...m, installedOn: e.target.value })} /></label>
          <div className="actions" style={{ alignSelf: 'end' }}><button className="btn primary" disabled={post.isPending}>{t('Add machine')}</button></div>
        </form>
      </Card>
      <Card title={t('Schedule upkeep')}>
        <form className="formgrid" onSubmit={(e) => { e.preventDefault(); post.mutate({ path: `/api/v1/maintenance/machines/${tk.machineId}/tasks`, body: { title: tk.title, statutory: tk.by === 'certificate',
          intervalDays: tk.by === 'days' ? Number(tk.every) : null, intervalHours: tk.by === 'hours' ? Number(tk.every) : null } }, { onSuccess: () => { toast(t('Upkeep scheduled')); setTk({ ...tk, title: '', every: '' }); } }); }}>
          <label className="f">{t('Machine')}<select required value={tk.machineId} onChange={(e) => setTk({ ...tk, machineId: e.target.value })}><option value="">{t('Choose…')}</option>
            {(machines.data ?? []).filter((x) => x.status === 'ACTIVE').map((x) => <option key={x.id} value={x.id}>{x.code} · {x.name}</option>)}</select></label>
          <label className="f">{t('Task')}<input required value={tk.title} onChange={(e) => setTk({ ...tk, title: e.target.value })} placeholder={t('Change husker rubber rolls')} /></label>
          <label className="f">{t('Falls due')}<select value={tk.by} onChange={(e) => setTk({ ...tk, by: e.target.value })}>
            <option value="days">{t('Every so many days')}</option><option value="hours">{t('Every so many running hours')}</option><option value="certificate">{t('When the certificate expires (statutory)')}</option></select></label>
          {tk.by !== 'certificate' && <label className="f">{tk.by === 'days' ? t('Days') : t('Running hours')}<input required type="number" min="1" value={tk.every} onChange={(e) => setTk({ ...tk, every: e.target.value })} /></label>}
          <div className="actions" style={{ alignSelf: 'end' }}><button className="btn primary" disabled={post.isPending}>{t('Schedule')}</button></div>
        </form>
      </Card>
    </div>
  );
}
