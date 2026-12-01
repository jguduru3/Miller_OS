import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useAuth } from '../auth/auth';
import { Card, Chip, Skeleton, useToast } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import type { MessageKey } from '../i18n/messages';
import { can } from '../lib/access';
import { num } from '../lib/format';
import { PageHead, usePlant } from '../shell/Shell';

interface Plan { id: string; plan_date: string; shift: string; variety: string; planned_paddy_mt: number; target_yield_pct: number; line: string | null; note: string | null;
  actual_paddy_mt: number; actual_head_rice_mt: number; lots: number; status: string; adherence_pct: number; yield_pct: number | null; yield_low: boolean; editable: boolean }
const SHIFTS: [string, string][] = [['A', '06–14'], ['B', '14–22'], ['C', '22–06']];
const STATUS: Record<string, [MessageKey, 'ok' | 'warn' | 'bad' | 'mute']> = { UPCOMING: ['Upcoming', 'mute'], RUNNING: ['Running', 'warn'], MET: ['Met', 'ok'], SHORT: ['Short', 'bad'], NOT_RUN: ['Not run', 'bad'] };
const istDay = (offset = 0) => new Date(Date.now() + 5.5 * 3600e3 + offset * 864e5).toISOString().slice(0, 10);
const addDays = (d: string, n: number) => new Date(Date.parse(d) + n * 864e5).toISOString().slice(0, 10);
const dayLabel = (d: string) => new Date(d + 'T00:00:00Z').toLocaleDateString('en-IN', { weekday: 'short', day: '2-digit', month: 'short', timeZone: 'UTC' });

export function Plan() {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  const planner = can(me.roles, 'PRODUCTION', 'CREATE');
  const [start, setStart] = useState(istDay(0));
  const days = Array.from({ length: 7 }, (_, i) => addDays(start, i));
  const plans = useQuery({ queryKey: ['plans', plantId, start], queryFn: () => api.get<Plan[]>(`/api/v1/production/plants/${plantId}/plans?from=${days[0]}&to=${days[6]}`), refetchInterval: 60_000 });
  const blank = { id: null as string | null, date: istDay(1), shift: 'A', variety: '', plannedPaddyMt: '', targetYieldPct: '62', line: '', note: '' };
  const [f, setF] = useState(blank);
  const save = useMutation({
    mutationFn: () => api.put('/api/v1/production/plans', { ...f, plantId, plannedPaddyMt: Number(f.plannedPaddyMt), targetYieldPct: Number(f.targetYieldPct) }),
    onSuccess: () => { toast(t('Plan saved')); setF(blank); qc.invalidateQueries({ queryKey: ['plans'] }); }, onError: (e: Error) => toast(ts(e.message), true),
  });
  const remove = useMutation({ mutationFn: (id: string) => api.del(`/api/v1/production/plans/${id}`),
    onSuccess: () => { toast(t('Plan removed')); qc.invalidateQueries({ queryKey: ['plans'] }); }, onError: (e: Error) => toast(ts(e.message), true) });
  const all = plans.data ?? [];
  const done = all.filter((p) => p.status === 'MET' || p.status === 'SHORT' || p.status === 'NOT_RUN');
  const planned = done.reduce((a, p) => a + Number(p.planned_paddy_mt), 0), milled = done.reduce((a, p) => a + Number(p.actual_paddy_mt), 0);
  return (
    <>
      <PageHead eyebrow={t('Operations')} title={t('Production plan')} sub={t('Paddy to mill by shift and variety, against what the shift milled. A plan locks when its shift ends.')}
        actions={<div className="actions"><button className="btn" onClick={() => setStart(addDays(start, -7))}>{t('Previous week')}</button>
          <button className="btn" onClick={() => setStart(istDay(0))}>{t('Today')}</button><button className="btn" onClick={() => setStart(addDays(start, 7))}>{t('Next week')}</button></div>} />
      {done.length > 0 && <div className="notice">{t('Finished shifts this week: {milled} of {planned} MT milled ({pct}% of plan); {met} of {n} shifts met their plan.',
        { milled: num(Math.round(milled * 10) / 10), planned: num(Math.round(planned * 10) / 10), pct: String(planned > 0 ? Math.round((milled * 100) / planned) : 0),
          met: String(done.filter((p) => p.status === 'MET').length), n: String(done.length) })}</div>}
      <Card className="mt">
        {!plans.data ? <Skeleton /> : (
          <div className="tblwrap"><table className="tbl">
            <thead><tr><th>{t('Day')}</th>{SHIFTS.map(([s, h]) => <th key={s}>{t('Shift {s}', { s })} <span className="muted">{h}</span></th>)}</tr></thead>
            <tbody>{days.map((d) => (
              <tr key={d}><td style={{ whiteSpace: 'nowrap' }}><b>{dayLabel(d)}</b></td>
                {SHIFTS.map(([s]) => (
                  <td key={s} style={{ verticalAlign: 'top', minWidth: 180 }}>
                    {all.filter((p) => p.plan_date === d && p.shift === s).map((p) => (
                      <div key={p.id} data-testid={`plan-${d}-${s}-${p.variety}`} style={{ borderLeft: '3px solid var(--line)', paddingLeft: 8, marginBottom: 8 }}>
                        <b>{p.variety}</b> · {t('{mt} MT at {y}%', { mt: num(Number(p.planned_paddy_mt)), y: String(Number(p.target_yield_pct)) })}
                        <div><Chip tone={STATUS[p.status][1]}>{t(STATUS[p.status][0])}</Chip>{p.status !== 'UPCOMING' && <span className="muted" style={{ fontSize: 12 }}> {t('{mt} MT milled ({pct}%)', { mt: num(Number(p.actual_paddy_mt)), pct: String(Number(p.adherence_pct)) })}</span>}</div>
                        {p.yield_pct != null && <div style={{ fontSize: 12 }} className={p.yield_low ? 'bad' : 'muted'}>{t('Head rice yield {y}%', { y: String(Number(p.yield_pct)) })}{p.yield_low ? ' · ' + t('below target') : ''}</div>}
                        {planner && p.editable && <div className="actions" style={{ marginTop: 4 }}>
                          <button className="btn" onClick={() => setF({ id: p.id, date: p.plan_date, shift: p.shift, variety: p.variety, plannedPaddyMt: String(Number(p.planned_paddy_mt)), targetYieldPct: String(Number(p.target_yield_pct)), line: p.line ?? '', note: p.note ?? '' })}>{t('Edit')}</button>
                          <button className="btn" onClick={() => remove.mutate(p.id)}>{t('Remove')}</button></div>}
                      </div>))}
                  </td>))}
              </tr>))}</tbody>
          </table></div>)}
      </Card>
      {planner && <Card className="mt" title={f.id ? t('Change the plan') : t('Plan a shift')} sub={t('Shifts: A 06–14, B 14–22, C 22–06 the next morning (India time).')}>
        <form className="formgrid" onSubmit={(e) => { e.preventDefault(); save.mutate(); }}>
          <label className="f">{t('Day')}<input type="date" required value={f.date} min={istDay(-1)} onChange={(e) => setF({ ...f, date: e.target.value })} /></label>
          <label className="f">{t('Shift')}<select value={f.shift} onChange={(e) => setF({ ...f, shift: e.target.value })}>{SHIFTS.map(([s, h]) => <option key={s} value={s}>{s} ({h})</option>)}</select></label>
          <label className="f">{t('Variety')}<input required value={f.variety} onChange={(e) => setF({ ...f, variety: e.target.value.toUpperCase() })} placeholder="1121" /></label>
          <label className="f">{t('Paddy to mill (MT)')}<input type="number" step="0.1" min="0.1" required value={f.plannedPaddyMt} onChange={(e) => setF({ ...f, plannedPaddyMt: e.target.value })} /></label>
          <label className="f">{t('Target head rice yield (%)')}<input type="number" step="0.5" min="40" max="80" required value={f.targetYieldPct} onChange={(e) => setF({ ...f, targetYieldPct: e.target.value })} /></label>
          <label className="f">{t('Line')}<input value={f.line} onChange={(e) => setF({ ...f, line: e.target.value })} placeholder={t('Optional')} /></label>
          <div className="actions" style={{ alignSelf: 'end' }}><button className="btn primary" disabled={save.isPending}>{f.id ? t('Save changes') : t('Add plan')}</button>
            {f.id && <button type="button" className="btn" onClick={() => setF(blank)}>{t('Cancel')}</button>}</div>
        </form>
      </Card>}
    </>
  );
}
