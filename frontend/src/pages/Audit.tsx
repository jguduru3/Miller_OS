import { useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import type { AuditEntry, AuditPage, AuditVerify } from '../api/types';
import { useAuth } from '../auth/auth';
import { Card, Skeleton } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import type { MessageKey } from '../i18n/messages';
import { num } from '../lib/format';
import { PageHead } from '../shell/Shell';

const TABS: [string, MessageKey][] = [['all', 'All activity'], ['settings', 'Settings history']];
const when = (iso: string) => new Date(iso).toLocaleString('en-IN', { day: '2-digit', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit' });
const csvCell = (v: unknown) => { const s = v == null ? '' : String(v); return /[",\n]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s; };

export function Audit() {
  const { api } = useAuth();
  const { t, ts } = useI18n();
  const [tab, setTab] = useState('all');
  const [f, setF] = useState({ from: '', to: '', actor: '', kind: '', text: '' });
  const [rows, setRows] = useState<AuditEntry[]>([]);
  const [next, setNext] = useState<number | null>(null);
  const action = tab === 'settings' ? 'admin.setting' : f.kind;
  const qs = (before?: number | null) => new URLSearchParams(Object.entries({ from: f.from, to: f.to, actor: f.actor, action, text: f.text, limit: '100', beforeSeq: before ? String(before) : '' })
    .filter(([, v]) => v)).toString();
  const verify = useQuery({ queryKey: ['audit-verify'], queryFn: () => api.get<AuditVerify>('/api/v1/audit/verify') });
  const kinds = useQuery({ queryKey: ['audit-kinds'], queryFn: () => api.get<{ kind: string; entries: number }[]>('/api/v1/audit/kinds') });
  const page = useQuery({ queryKey: ['audit', tab, f], queryFn: () => api.get<AuditPage>(`/api/v1/audit?${qs()}`) });
  useEffect(() => { if (page.data) { setRows(page.data.entries); setNext(page.data.nextBeforeSeq); } }, [page.data]);
  const more = async () => { const p = await api.get<AuditPage>(`/api/v1/audit?${qs(next)}`); setRows([...rows, ...p.entries]); setNext(p.nextBeforeSeq); };
  const download = () => {
    const text = [['seq', 'time', 'person', 'action', 'record', 'before', 'after', 'reason'], ...rows.map((r) => [r.seq, r.at, r.actor, r.action, r.reference, r.before, r.after, r.reason])]
      .map((r) => r.map(csvCell).join(',')).join('\n');
    const a = document.createElement('a'); a.href = URL.createObjectURL(new Blob([text], { type: 'text/csv' })); a.download = `audit-${tab}.csv`; document.body.appendChild(a); a.click(); a.remove();
  };
  const v = verify.data;
  return (
    <>
      <PageHead eyebrow={t('Settings')} title={t('Audit log')} sub={t('Every change, who made it and why. Entries are chained, so a changed or removed entry shows here.')}
        actions={<div className="segctl" role="group" aria-label={t('Section')}>{TABS.map(([k, l]) => <button key={k} className={tab === k ? 'on' : ''} aria-pressed={tab === k} onClick={() => setTab(k)}>{t(l)}</button>)}</div>} />
      {v && (v.verified
        ? <div className="notice">{t('Audit chain verified: {n} entries, none changed or removed.', { n: num(v.entries) })}</div>
        : <div className="notice bad">{t('Audit chain broken at entry {seq}: an entry was changed or removed. Report this to the platform team.', { seq: String(v.brokenAt) })}</div>)}
      <Card>
        <div className="formgrid">
          <label className="f">{t('From')}<input type="date" value={f.from} onChange={(e) => setF({ ...f, from: e.target.value })} /></label>
          <label className="f">{t('To')}<input type="date" value={f.to} onChange={(e) => setF({ ...f, to: e.target.value })} /></label>
          <label className="f">{t('Person')}<input value={f.actor} onChange={(e) => setF({ ...f, actor: e.target.value })} /></label>
          {tab === 'all' && <label className="f">{t('Kind')}<select value={f.kind} onChange={(e) => setF({ ...f, kind: e.target.value })}><option value="">{t('All')}</option>
            {(kinds.data ?? []).map((k) => <option key={k.kind} value={k.kind + '.'}>{k.kind} ({k.entries})</option>)}</select></label>}
          <label className="f">{t('Search')}<input value={f.text} onChange={(e) => setF({ ...f, text: e.target.value })} placeholder={t('record, value or reason')} /></label>
          <div className="actions" style={{ alignSelf: 'end' }}><button className="btn" disabled={!rows.length} onClick={download}>{t('Download CSV')}</button></div>
        </div>
      </Card>
      <Card className="mt">
        {page.isError ? <div className="notice bad">{ts((page.error as Error).message)}</div> : !page.data ? <Skeleton /> : rows.length === 0 ? <p className="muted">{t('Nothing matches.')}</p> : (
          <div className="tblwrap"><table className="tbl">
            <thead><tr><th>{t('When')}</th><th>{t('Who')}</th><th>{t('What')}</th><th>{t('Change')}</th></tr></thead>
            <tbody>{rows.map((r) => (
              <tr key={r.seq}><td style={{ whiteSpace: 'nowrap' }}>{when(r.at)}<div className="muted" style={{ fontSize: 12 }}>#{r.seq}</div></td>
                <td>{r.actor}</td>
                <td>{r.reference && <div>{r.reference}</div>}<code className="muted" style={{ fontSize: 12, wordBreak: 'break-all' }}>{r.action}</code></td>
                <td>{(r.before != null || r.after != null) && <div>{r.before != null && <span className="muted" style={{ textDecoration: 'line-through' }}>{r.before}</span>}{r.before != null && r.after != null && ' → '}{r.after != null && <b>{r.after}</b>}</div>}
                  {r.reason && <div className="muted" style={{ fontSize: 12 }}>{t('Reason')}: {r.reason}</div>}</td></tr>))}</tbody>
          </table></div>)}
        {next && <div className="actions mt"><button className="btn" onClick={more}>{t('Load more')}</button></div>}
      </Card>
    </>
  );
}
