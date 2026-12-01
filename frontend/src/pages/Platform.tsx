import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useAuth } from '../auth/auth';
import { Card, Chip, Skeleton, useToast } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import { num } from '../lib/format';
import { PageHead } from '../shell/Shell';

interface Mill { id: string; code: string; name: string; gstin: string | null; state_code: string | null; plan_code: string; status: string; demo: boolean;
  created_at: string; plants: number; users: number; owner_email: string | null; owner_signed_in: boolean | null; last_activity: string | null;
  gate_entries_30d: number; invoices_30d: number; trial_ends: string | null }
const STATUS_TONE: Record<string, 'ok' | 'warn' | 'bad' | 'mute'> = { ACTIVE: 'ok', TRIAL: 'warn', PAST_DUE: 'bad', SUSPENDED: 'bad', CLOSED: 'mute' };
const ago = (iso: string | null) => { if (!iso) return '—'; const d = Math.floor((Date.now() - new Date(iso).getTime()) / 864e5); return d <= 0 ? 'today' : `${d} d ago`; };
const BLANK = { code: '', name: '', gstin: '', stateCode: '', plan: 'START', plantName: '', ownerName: '', ownerEmail: '', demo: false };

export function Platform() {
  const { api } = useAuth();
  const { t, ts } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  const mills = useQuery({ queryKey: ['platform-mills'], queryFn: () => api.get<Mill[]>('/platform/tenants') });
  const [f, setF] = useState(BLANK);
  const [filter, setFilter] = useState('');
  const onboard = useMutation({
    mutationFn: () => api.post<{ code: string; trialEnds: string }>('/platform/tenants', { ...f, gstin: f.gstin || null, stateCode: f.stateCode || null }),
    onSuccess: (r) => { toast(t('Mill {code} onboarded; trial until {date}. The owner signs in with their email.', { code: r.code, date: r.trialEnds })); setF(BLANK); qc.invalidateQueries({ queryKey: ['platform-mills'] }); },
    onError: (e: Error) => toast(ts(e.message), true),
  });
  const change = useMutation({
    mutationFn: (x: { id: string; plan?: string; status?: string }) => api.patch(`/platform/tenants/${x.id}`, { plan: x.plan ?? null, status: x.status ?? null }),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['platform-mills'] }); toast(t('Saved')); }, onError: (e: Error) => toast(ts(e.message), true),
  });
  const list = (mills.data ?? []).filter((m) => !filter || (m.code + ' ' + m.name + ' ' + (m.owner_email ?? '')).toLowerCase().includes(filter.toLowerCase()));
  const all = mills.data ?? [];
  const count = (s: string) => all.filter((m) => m.status === s).length;
  return (
    <>
      <PageHead eyebrow={t('Platform')} title={t('Mills on MillOS')} sub={t('Onboard mills, see who is using MillOS, and manage plans and access.')} />
      <div className="kpis" style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(160px, 1fr))', gap: 12 }}>
        {[[t('Mills'), all.length], [t('Active'), count('ACTIVE')], [t('On trial'), count('TRIAL')], [t('Suspended'), count('SUSPENDED')], [t('Demo mills'), all.filter((m) => m.demo).length]].map(([l, v]) =>
          <Card key={String(l)}><div className="muted" style={{ fontSize: 12 }}>{l}</div><div style={{ fontSize: 28, fontWeight: 600 }}>{num(Number(v))}</div></Card>)}
      </div>
      <Card className="mt" title={t('Onboard a mill')} sub={t('The owner is invited by email and linked when they first sign in. A 14-day trial starts today.')}>
        <form className="formgrid" onSubmit={(e) => { e.preventDefault(); onboard.mutate(); }}>
          <label className="f">{t('Mill code')}<input required value={f.code} onChange={(e) => setF({ ...f, code: e.target.value.toUpperCase() })} placeholder="VEERRM" /></label>
          <label className="f">{t('Mill name')}<input required value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} /></label>
          <label className="f">GSTIN<input value={f.gstin} onChange={(e) => setF({ ...f, gstin: e.target.value.toUpperCase() })} placeholder={t('Optional')} /></label>
          <label className="f">{t('State code')}<input value={f.stateCode} onChange={(e) => setF({ ...f, stateCode: e.target.value })} placeholder={t('From the GSTIN')} /></label>
          <label className="f">{t('Plan')}<select value={f.plan} onChange={(e) => setF({ ...f, plan: e.target.value })}>{['START', 'CONTROL', 'ENTERPRISE'].map((p) => <option key={p}>{p}</option>)}</select></label>
          <label className="f">{t('First plant')}<input value={f.plantName} onChange={(e) => setF({ ...f, plantName: e.target.value })} placeholder="Unit 1" /></label>
          <label className="f">{t('Owner name')}<input required value={f.ownerName} onChange={(e) => setF({ ...f, ownerName: e.target.value })} /></label>
          <label className="f">{t('Owner email')}<input required type="email" value={f.ownerEmail} onChange={(e) => setF({ ...f, ownerEmail: e.target.value })} /></label>
          <label className="f" style={{ alignSelf: 'end' }}><span><input type="checkbox" style={{ width: 'auto', height: 'auto', marginRight: 6 }} checked={f.demo} onChange={(e) => setF({ ...f, demo: e.target.checked })} /> {t('Fill with demo data (for a sales demonstration)')}</span></label>
          <div className="actions" style={{ alignSelf: 'end' }}><button className="btn primary" disabled={onboard.isPending}>{t('Onboard mill')}</button></div>
        </form>
      </Card>
      <Card className="mt" title={t('Mills')}>
        <label className="f" style={{ maxWidth: 320 }}>{t('Search')}<input value={filter} onChange={(e) => setFilter(e.target.value)} placeholder={t('code, name or owner')} /></label>
        {!mills.data ? <Skeleton /> : (
          <div className="tblwrap mt"><table className="tbl">
            <thead><tr><th>{t('Mill')}</th><th>{t('Status')}</th><th>{t('Plan')}</th><th className="num">{t('Users')}</th><th className="num">{t('Gate entries (30 d)')}</th><th className="num">{t('Invoices (30 d)')}</th><th /></tr></thead>
            <tbody>{list.map((m) => (
              <tr key={m.id}>
                <td><b>{m.name}</b>{m.demo && <> <Chip tone="mute">{t('Demo')}</Chip></>}<div className="muted" style={{ fontSize: 12 }}>{m.code}{m.gstin ? ` · ${m.gstin}` : ''}</div>
                  <div style={{ fontSize: 12 }}>{m.owner_email ?? '—'} · {m.owner_signed_in ? t('Signed in') : t('Not signed in yet')} · {t('Last activity')}: {ago(m.last_activity)}</div></td>
                <td><Chip tone={STATUS_TONE[m.status] ?? 'mute'}>{m.status}</Chip>{m.status === 'TRIAL' && m.trial_ends && <div className="muted" style={{ fontSize: 12 }}>{t('until {date}', { date: m.trial_ends })}</div>}</td>
                <td><select style={{ minWidth: 120 }} aria-label={t('Plan for {mill}', { mill: m.code })} value={m.plan_code} onChange={(e) => change.mutate({ id: m.id, plan: e.target.value })}>{['START', 'CONTROL', 'ENTERPRISE'].map((p) => <option key={p}>{p}</option>)}</select></td>
                <td className="num">{num(m.users)}</td><td className="num">{num(m.gate_entries_30d)}</td><td className="num">{num(m.invoices_30d)}</td>
                <td className="actions">{m.status === 'SUSPENDED'
                  ? <button className="btn" onClick={() => change.mutate({ id: m.id, status: 'ACTIVE' })}>{t('Reactivate')}</button>
                  : <>{m.status === 'TRIAL' && <button className="btn" onClick={() => change.mutate({ id: m.id, status: 'ACTIVE' })}>{t('Activate')}</button>}
                    <button className="btn" onClick={() => { if (confirm(t('Suspend {mill}? Its users lose access until reactivated.', { mill: m.name }))) change.mutate({ id: m.id, status: 'SUSPENDED' }); }}>{t('Suspend')}</button></>}</td>
              </tr>))}</tbody>
          </table></div>)}
      </Card>
    </>
  );
}
