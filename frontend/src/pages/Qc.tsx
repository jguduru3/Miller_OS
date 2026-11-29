import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import type { LotRow, QcBreach, QcCertificate, QcLimit, QcLotState, QcSpecRow, QcTestRow, QcTestView, Verdict } from '../api/types';
import { useAuth } from '../auth/auth';
import { Card, Chip, Drawer, Kpi, Skeleton, useToast } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import type { MessageKey } from '../i18n/messages';
import { can } from '../lib/access';
import { dateTime, num } from '../lib/format';
import { PageHead, usePlant } from '../shell/Shell';

export const PARAM_LABEL: Record<string, MessageKey> = {
  grainLengthMm: 'Grain length (mm)', brokenPct: 'Broken %', moisturePct: 'Moisture %', chalkyPct: 'Chalky %', damagedPct: 'Damaged %',
};
const STANDARD = ['grainLengthMm', 'brokenPct', 'moisturePct', 'chalkyPct'];
const VERDICT_TONE: Record<Verdict, 'ok' | 'warn' | 'bad'> = { PASS: 'ok', WATCH: 'warn', FAIL: 'bad' };
const VERDICT_LABEL: Record<Verdict, MessageKey> = { PASS: 'Pass', WATCH: 'Watch', FAIL: 'Fail' };
export const STATE_LABEL: Record<QcLotState, MessageKey> = { NOT_TESTED: 'Not tested', RELEASED: 'Released', HELD: 'QC hold', RELEASED_UNDER_CONCESSION: 'Released under concession' };
export const STATE_TONE: Record<QcLotState, 'ok' | 'warn' | 'bad' | 'mute'> = { NOT_TESTED: 'mute', RELEASED: 'ok', HELD: 'bad', RELEASED_UNDER_CONCESSION: 'warn' };
const parse = <T,>(s: string | null | undefined, fallback: T): T => { try { return s ? (JSON.parse(s) as T) : fallback; } catch { return fallback; } };

export function Qc() {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  const tests = useQuery({ queryKey: ['qc-tests', plantId], queryFn: () => api.get<QcTestRow[]>(`/api/v1/qc/plants/${plantId}/tests`), enabled: !!plantId });
  const specs = useQuery({ queryKey: ['qc-specs'], queryFn: () => api.get<QcSpecRow[]>('/api/v1/qc/specs') });
  const lots = useQuery({ queryKey: ['lots', plantId, ''], queryFn: () => api.get<LotRow[]>(`/api/v1/production/plants/${plantId}/lots`), enabled: !!plantId && can(me.roles, 'PRODUCTION', 'VIEW') });
  const [form, setForm] = useState({ lotId: '', specId: '', sampleRef: '', shift: 'Day', retestOfId: '' });
  const [values, setValues] = useState<Record<string, string>>({});
  const [result, setResult] = useState<QcTestView | null>(null);
  const [certId, setCertId] = useState<string | null>(null);
  const [release, setRelease] = useState<{ lotId: string; lotNo: string; reason: string } | null>(null);
  const refresh = () => { qc.invalidateQueries({ queryKey: ['qc-tests'] }); qc.invalidateQueries({ queryKey: ['lot'] }); qc.invalidateQueries({ queryKey: ['qc-lot'] }); };

  const activeSpecs = (specs.data ?? []).filter((s) => s.active);
  const chosen = activeSpecs.find((s) => s.id === form.specId);
  const params = chosen ? [...new Set(parse<QcLimit[]>(chosen.limits, []).map((l) => l.parameter))] : STANDARD;
  const record = useMutation({
    mutationFn: () => api.post<QcTestView>('/api/v1/qc/tests', {
      plantId, lotId: form.lotId || null, specId: form.specId || null, sampleRef: form.sampleRef || null, shift: form.shift || null, retestOfId: form.retestOfId || null,
      results: Object.fromEntries(params.filter((p) => values[p] !== undefined && values[p] !== '').map((p) => [p, Number(values[p])])),
    }),
    onSuccess: (r) => { setResult(r); setValues({}); setForm({ ...form, sampleRef: '', retestOfId: '' }); refresh(); toast(t('Result {report} saved: {verdict}', { report: r.reportNo, verdict: t(VERDICT_LABEL[r.verdict]) })); },
    onError: (e: Error) => toast(ts(e.message), true),
  });
  const doRelease = useMutation({
    mutationFn: (r: { lotId: string; reason: string }) => api.post(`/api/v1/qc/lots/${r.lotId}/release`, { reason: r.reason }),
    onSuccess: () => { setRelease(null); refresh(); toast(t('Released under concession')); },
    onError: (e: Error) => toast(ts(e.message), true),
  });

  const rows = tests.data ?? [];
  const held = new Set(rows.filter((r) => r.lotState === 'HELD').map((r) => r.lotId));
  const latestByLot = new Map<string, QcTestRow>();
  for (const r of rows) if (r.lotId && !latestByLot.has(r.lotId)) latestByLot.set(r.lotId, r);
  const paramLabel = (p: string) => (PARAM_LABEL[p] ? t(PARAM_LABEL[p]) : p);
  const canTest = can(me.roles, 'QC', 'CREATE');
  const canConcede = me.roles.some((r) => r === 'OWNER' || r === 'MILL_MANAGER');

  return (
    <>
      <PageHead eyebrow={t('Operations')} title={t('QC lab')} sub={t('Verdicts come from the specification. Results are never edited; a correction is a re-test.')} />
      {tests.isError && <div className="notice bad">{ts((tests.error as Error).message)}</div>}
      <div className="grid g4">
        <Kpi icon="flask" label={t('Tests')} value={num(rows.length)} foot={t('latest 300')} />
        <Kpi icon="check" label={t('Pass rate')} value={rows.length ? num(rows.filter((r) => r.verdict === 'PASS').length / rows.length * 100, 1) : '–'} unit={rows.length ? '%' : undefined} />
        <Kpi icon="reject" label={t('Failed')} value={num(rows.filter((r) => r.verdict === 'FAIL').length)} />
        <Kpi icon="warn" label={t('Lots on QC hold')} value={num(held.size)} foot={t('need a re-test or a concession')} />
      </div>

      {canTest && (
        <Card className="mt" title={form.retestOfId ? t('Re-test') : t('Record a result')}>
          <form className="formgrid" onSubmit={(e) => { e.preventDefault(); setResult(null); record.mutate(); }}>
            <label className="f">{t('Lot')}<select value={form.lotId} onChange={(e) => setForm({ ...form, lotId: e.target.value })}>
              <option value="">{t('No lot (dispatch or outside sample)')}</option>{(lots.data ?? []).map((l) => <option key={l.id} value={l.id}>{l.lotNo}{l.variety ? ` · ${l.variety}` : ''}</option>)}</select></label>
            <label className="f">{t('Specification')}<select value={form.specId} onChange={(e) => setForm({ ...form, specId: e.target.value })}>
              <option value="">{t('By variety, else DEFAULT')}</option>{activeSpecs.map((s) => <option key={s.id} value={s.id}>{s.code}{s.variety ? ` · ${s.variety}` : ''}</option>)}</select></label>
            <label className="f">{t('Sample')}<input value={form.sampleRef} onChange={(e) => setForm({ ...form, sampleRef: e.target.value })} placeholder={t('e.g. bag 12, stack A-3')} /></label>
            <label className="f">{t('Shift')}<select value={form.shift} onChange={(e) => setForm({ ...form, shift: e.target.value })}><option value="Day">{t('Day')}</option><option value="Night">{t('Night')}</option></select></label>
            {params.map((p) => (
              <label key={p} className="f">{paramLabel(p)}<input type="number" step="0.01" min="0" value={values[p] ?? ''} onChange={(e) => setValues({ ...values, [p]: e.target.value })} /></label>))}
            <div className="actions" style={{ alignSelf: 'end' }}>
              <button className="btn primary" disabled={record.isPending}>{t('Save result')}</button>
              {form.retestOfId && <button type="button" className="btn" onClick={() => setForm({ ...form, retestOfId: '' })}>{t('Cancel')}</button>}
            </div>
          </form>
          {result && (
            <div className={`notice mt ${result.verdict === 'FAIL' ? 'bad' : ''}`}>
              <Chip tone={VERDICT_TONE[result.verdict]}>{t(VERDICT_LABEL[result.verdict])}</Chip> <b>{result.reportNo}</b>
              {result.lotState && <> · <Chip tone={STATE_TONE[result.lotState]}>{t(STATE_LABEL[result.lotState])}</Chip></>}
              <Breaches items={result.breaches} label={paramLabel} />
            </div>)}
        </Card>)}

      <Card className="mt" title={t('Lab register')}>
        {tests.isLoading ? <Skeleton /> : rows.length === 0 ? <p className="muted">{t('No results yet.')}</p> : (
          <div className="tblwrap"><table className="tbl">
            <thead><tr><th>{t('Report')}</th><th>{t('Lot')}</th><th>{t('Result')}</th><th>{t('Lot status')}</th><th>{t('Readings')}</th><th>{t('Tested')}</th><th /></tr></thead>
            <tbody>{rows.map((r) => {
              const res = parse<Record<string, number>>(r.results, {});
              const latest = r.lotId ? latestByLot.get(r.lotId)?.id === r.id : true;
              return (
                <tr key={r.id}>
                  <td><b>{r.reportNo}</b>{r.retestOf && <div className="muted" style={{ fontSize: 12 }}>{t('Re-test')}</div>}</td>
                  <td>{r.lotNo ?? r.sampleRef ?? '–'}</td>
                  <td><Chip tone={VERDICT_TONE[r.verdict]}>{t(VERDICT_LABEL[r.verdict])}</Chip>{r.specCode && <div className="muted" style={{ fontSize: 12 }}>{r.specCode}</div>}</td>
                  <td>{r.lotState && latest ? <Chip tone={STATE_TONE[r.lotState]}>{t(STATE_LABEL[r.lotState])}</Chip> : '–'}</td>
                  <td className="muted" style={{ fontSize: 12.5 }}>{Object.entries(res).map(([k, v]) => `${paramLabel(k)} ${num(Number(v), 2)}`).join(', ')}</td>
                  <td className="muted">{r.testedBy}<div style={{ fontSize: 12 }}>{dateTime(r.testedAt)}</div></td>
                  <td style={{ whiteSpace: 'nowrap' }}>
                    {(r.verdict !== 'FAIL' || r.lotState === 'RELEASED_UNDER_CONCESSION') && <button className="btn sm" onClick={() => setCertId(r.id)}>{t('Certificate')}</button>}{' '}
                    {latest && canTest && r.lotId && r.verdict !== 'PASS' && <button className="btn sm" onClick={() => { setForm({ ...form, lotId: r.lotId ?? '', retestOfId: r.id }); window.scrollTo({ top: 0, behavior: 'smooth' }); }}>{t('Re-test')}</button>}{' '}
                    {latest && canConcede && r.lotState === 'HELD' && r.lotId && <button className="btn sm danger" onClick={() => setRelease({ lotId: r.lotId!, lotNo: r.lotNo ?? '', reason: '' })}>{t('Release under concession')}</button>}
                  </td>
                </tr>);
            })}</tbody>
          </table></div>)}
        {release && (
          <div className="formgrid mt">
            <label className="f" style={{ gridColumn: '1 / -1' }}>{t('Concession reason for {lot} (the buyer may see it)', { lot: release.lotNo })}<input autoFocus value={release.reason} onChange={(e) => setRelease({ ...release, reason: e.target.value })} /></label>
            <div className="actions">
              <button className="btn danger" disabled={doRelease.isPending || release.reason.trim().length < 10} onClick={() => doRelease.mutate({ lotId: release.lotId, reason: release.reason.trim() })}>{t('Release under concession')}</button>
              <button className="btn" onClick={() => setRelease(null)}>{t('Cancel')}</button>
            </div>
          </div>)}
      </Card>

      <Specs specs={specs.data ?? []} loading={specs.isLoading} />
      {certId && <Certificate id={certId} onClose={() => setCertId(null)} label={paramLabel} />}
    </>
  );
}

function Breaches({ items, label }: { items: QcBreach[]; label: (p: string) => string }) {
  const { t } = useI18n();
  if (!items.length) return null;
  return <ul style={{ margin: '8px 0 0', paddingLeft: 18 }}>{items.map((b, i) => (
    <li key={i}>{label(b.parameter)} {num(Number(b.value), 2)}: {b.max != null ? t('above {limit}', { limit: num(Number(b.max), 2) }) : t('below {limit}', { limit: num(Number(b.min), 2) })} ({b.severity === 'FAIL' ? t('Fail') : t('Watch')})</li>))}</ul>;
}

function Specs({ specs, loading }: { specs: QcSpecRow[]; loading: boolean }) {
  const { api } = useAuth();
  const { me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  const blank = { parameter: 'brokenPct', min: '', max: '', severity: 'FAIL' as 'FAIL' | 'WATCH' };
  const [form, setForm] = useState({ code: '', name: '', variety: '', buyer: '' });
  const [limits, setLimits] = useState([{ ...blank }]);
  const create = useMutation({
    mutationFn: () => api.post('/api/v1/qc/specs', { ...form, limits: limits.map((l) => ({ parameter: l.parameter, min: l.min === '' ? null : Number(l.min), max: l.max === '' ? null : Number(l.max), severity: l.severity })) }),
    onSuccess: () => { toast(t('Specification saved')); setForm({ code: '', name: '', variety: '', buyer: '' }); setLimits([{ ...blank }]); qc.invalidateQueries({ queryKey: ['qc-specs'] }); },
    onError: (e: Error) => toast(ts(e.message), true),
  });
  const toggle = useMutation({
    mutationFn: (s: QcSpecRow) => api.post(`/api/v1/qc/specs/${s.id}/active`, { active: !s.active }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['qc-specs'] }), onError: (e: Error) => toast(ts(e.message), true),
  });
  const manage = can(me.roles, 'QC', 'APPROVE');
  const label = (p: string) => (PARAM_LABEL[p] ? t(PARAM_LABEL[p]) : p);
  return (
    <Card className="mt" title={t('Specifications')} sub={t('Limits per variety or buyer. Crossing a Fail limit fails the sample; a Watch limit only flags it.')}>
      {loading ? <Skeleton /> : specs.length === 0 ? <p className="muted">{t('No specification yet. Add one, or a DEFAULT used when no variety matches.')}</p> : (
        <div className="tblwrap"><table className="tbl">
          <thead><tr><th>{t('Code')}</th><th>{t('Variety')}</th><th>{t('Buyer')}</th><th>{t('Limits')}</th><th>{t('Status')}</th></tr></thead>
          <tbody>{specs.map((s) => (
            <tr key={s.id}><td><b>{s.code}</b><div className="muted" style={{ fontSize: 12 }}>v{s.version}</div></td><td>{s.variety ?? '–'}</td><td>{s.buyer ?? '–'}</td>
              <td style={{ fontSize: 12.5 }}>{(JSON.parse(s.limits) as QcLimit[]).map((l) => `${label(l.parameter)} ${l.min != null ? `≥ ${l.min}` : ''}${l.min != null && l.max != null ? ', ' : ''}${l.max != null ? `≤ ${l.max}` : ''} (${l.severity === 'FAIL' ? t('Fail') : t('Watch')})`).join('; ')}</td>
              <td style={{ whiteSpace: 'nowrap' }}><Chip tone={s.active ? 'ok' : 'mute'}>{s.active ? t('Active') : t('Inactive')}</Chip>{' '}
                {manage && <button className="btn sm" disabled={toggle.isPending} onClick={() => toggle.mutate(s)}>{s.active ? t('Deactivate') : t('Activate')}</button>}</td></tr>))}</tbody>
        </table></div>)}
      {manage && (
        <form className="mt" onSubmit={(e) => { e.preventDefault(); create.mutate(); }}>
          <div className="eyebrow">{t('New specification')}</div>
          <div className="formgrid">
            <label className="f">{t('Code')}<input required value={form.code} onChange={(e) => setForm({ ...form, code: e.target.value })} placeholder="BASMATI-EXPORT" /></label>
            <label className="f">{t('Name')}<input value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} /></label>
            <label className="f">{t('Variety')}<input value={form.variety} onChange={(e) => setForm({ ...form, variety: e.target.value })} /></label>
            <label className="f">{t('Buyer')}<input value={form.buyer} onChange={(e) => setForm({ ...form, buyer: e.target.value })} /></label>
          </div>
          {limits.map((l, i) => (
            <div key={i} className="formgrid">
              <label className="f">{t('Parameter')}<select value={l.parameter} onChange={(e) => setLimits(limits.map((x, j) => (j === i ? { ...x, parameter: e.target.value } : x)))}>
                {Object.keys(PARAM_LABEL).map((p) => <option key={p} value={p}>{label(p)}</option>)}</select></label>
              <label className="f">{t('Minimum')}<input type="number" step="0.01" value={l.min} onChange={(e) => setLimits(limits.map((x, j) => (j === i ? { ...x, min: e.target.value } : x)))} /></label>
              <label className="f">{t('Maximum')}<input type="number" step="0.01" value={l.max} onChange={(e) => setLimits(limits.map((x, j) => (j === i ? { ...x, max: e.target.value } : x)))} /></label>
              <label className="f">{t('When crossed')}<select value={l.severity} onChange={(e) => setLimits(limits.map((x, j) => (j === i ? { ...x, severity: e.target.value as 'FAIL' | 'WATCH' } : x)))}>
                <option value="FAIL">{t('Fail')}</option><option value="WATCH">{t('Watch')}</option></select></label>
            </div>))}
          <div className="actions">
            <button type="button" className="btn" onClick={() => setLimits([...limits, { ...blank }])}>{t('Add limit')}</button>
            <button className="btn primary" disabled={create.isPending}>{t('Save specification')}</button>
          </div>
        </form>)}
    </Card>
  );
}

function Certificate({ id, onClose, label }: { id: string; onClose: () => void; label: (p: string) => string }) {
  const { api } = useAuth();
  const { t, ts } = useI18n();
  const q = useQuery({ queryKey: ['qc-cert', id], queryFn: () => api.get<QcCertificate>(`/api/v1/qc/tests/${id}/certificate`) });
  const c = q.data;
  const spec = parse<{ code: string; limits: QcLimit[] }>(c?.spec, { code: '', limits: [] });
  const res = parse<Record<string, number>>(c?.results, {});
  return (
    <Drawer eyebrow={t('Certificate of analysis')} title={c?.reportNo ?? t('Loading…')} onClose={onClose}>
      {q.isError ? <div className="notice bad">{ts((q.error as Error).message)}</div> : !c ? <Skeleton /> : (
        <div className="cert">
          <div className="kv">
            <div><small>{t('Mill')}</small>{c.mill}{c.gstin ? ` · GSTIN ${c.gstin}` : ''}</div><div><small>{t('Plant')}</small>{c.plant ?? '–'}</div>
            <div><small>{t('Lot')}</small>{c.lotNo ?? '–'}</div><div><small>{t('Variety')}</small>{c.variety ?? '–'}</div>
            <div><small>{t('Specification')}</small>{spec.code}</div><div><small>{t('Tested')}</small>{dateTime(c.testedAt)} · {c.testedBy}</div>
          </div>
          <div className="tblwrap"><table className="tbl">
            <thead><tr><th>{t('Parameter')}</th><th className="num">{t('Result')}</th><th>{t('Limit')}</th></tr></thead>
            <tbody>{Object.entries(res).map(([k, v]) => {
              const lim = spec.limits.filter((l) => l.parameter === k && l.severity === 'FAIL').map((l) => `${l.min != null ? `≥ ${l.min}` : ''}${l.min != null && l.max != null ? ', ' : ''}${l.max != null ? `≤ ${l.max}` : ''}`).join('; ');
              return <tr key={k}><td>{label(k)}</td><td className="num"><b>{num(Number(v), 2)}</b></td><td className="muted">{lim || '–'}</td></tr>;
            })}</tbody>
          </table></div>
          <p><Chip tone={VERDICT_TONE[c.verdict]}>{t(VERDICT_LABEL[c.verdict])}</Chip></p>
          {c.concession && <div className="notice">{t('Released under concession by {who}: {reason}', { who: c.concessionBy ?? '', reason: c.concession })}</div>}
          <div className="actions"><button className="btn primary" onClick={() => window.print()}>{t('Print')}</button></div>
        </div>)}
    </Drawer>
  );
}
