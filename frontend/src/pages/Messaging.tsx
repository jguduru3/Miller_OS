import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useAuth } from '../auth/auth';
import { Card, Chip, Skeleton, useToast } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import { can } from '../lib/access';
import { PageHead, usePlant } from '../shell/Shell';

interface Config { serverCanKeepKeys: boolean; provider?: string; enabled?: boolean; senderId?: string | null; template?: string; language?: string; recipients?: string[];
  dailyAt?: string; keySet?: boolean; keyHint?: string | null; updatedBy?: string }
interface Sent { to: string; status: 'SENT' | 'FAILED'; httpStatus: number | null; error: string | null }
interface LogRow { kind: string; provider: string; recipient: string; status: string; http_status: number | null; provider_ref: string | null; error: string | null; text_sent: string; sent_by: string; sent_at: string }

export function Messaging() {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  const owner = can(me.roles, 'SETTINGS', 'APPROVE');
  const cfg = useQuery({ queryKey: ['messaging'], queryFn: () => api.get<Config>('/api/v1/messaging/config') });
  const log = useQuery({ queryKey: ['messaging-log'], queryFn: () => api.get<LogRow[]>('/api/v1/messaging/log') });
  const [f, setF] = useState({ provider: 'WHATSAPP_CLOUD', enabled: false, senderId: '', template: '', language: 'en', recipients: '', dailyAt: '20:00', apiKey: '' });
  useEffect(() => { const c = cfg.data; if (c?.provider) setF({ provider: c.provider, enabled: !!c.enabled, senderId: c.senderId ?? '', template: c.template ?? '', language: c.language ?? 'en',
    recipients: (c.recipients ?? []).map((r) => '+' + r).join(', '), dailyAt: c.dailyAt ?? '20:00', apiKey: '' }); }, [cfg.data]);
  const report = (rs: Sent[]) => { const failed = rs.filter((r) => r.status === 'FAILED');
    toast(failed.length ? t('{n} of {total} failed: {error}', { n: String(failed.length), total: String(rs.length), error: failed[0].error ?? String(failed[0].httpStatus) }) : t('Sent to {n} numbers', { n: String(rs.length) }), failed.length > 0);
    qc.invalidateQueries({ queryKey: ['messaging-log'] }); };
  const save = useMutation({
    mutationFn: () => api.put<Config>('/api/v1/messaging/config', { ...f, apiKey: f.apiKey || null, recipients: f.recipients.split(/[,\n]/).map((x) => x.trim()).filter(Boolean) }),
    onSuccess: (c) => { qc.setQueryData(['messaging'], c); setF((x) => ({ ...x, apiKey: '' })); toast(t('Messaging settings saved')); }, onError: (e: Error) => toast(ts(e.message), true),
  });
  const test = useMutation({ mutationFn: () => api.post<Sent[]>('/api/v1/messaging/test'), onSuccess: report, onError: (e: Error) => toast(ts(e.message), true) });
  const daily = useMutation({ mutationFn: () => api.post<Sent[]>(`/api/v1/messaging/plants/${plantId}/daily`), onSuccess: report, onError: (e: Error) => toast(ts(e.message), true) });
  if (!cfg.data) return <Skeleton />;
  const c = cfg.data, wa = f.provider === 'WHATSAPP_CLOUD';
  return (
    <>
      <PageHead eyebrow={t('Settings')} title={t('WhatsApp and SMS')} sub={t('The daily summary and alerts through your own WhatsApp Business or SMS account. Your API key is stored encrypted and never shown again.')} />
      {!c.serverCanKeepKeys && <div className="notice bad">{t('This server is not set up to keep API keys yet (MILLOS_SECRETS_KEY). Ask the platform team; until then keys cannot be saved.')}</div>}
      <div className="grid2">
        <Card title={t('Provider')} sub={wa ? t('Meta WhatsApp Cloud API: messages you start must use a template Meta has approved, with one variable {{1}} for the text.') : t('MSG91 SMS: Indian bulk SMS needs a DLT-registered template; give its template ID.')}>
          <form className="formgrid" onSubmit={(e) => { e.preventDefault(); save.mutate(); }}>
            <label className="f">{t('Provider')}<select value={f.provider} disabled={!owner} onChange={(e) => setF({ ...f, provider: e.target.value })}>
              <option value="WHATSAPP_CLOUD">{t('WhatsApp (Meta Cloud API)')}</option><option value="MSG91">{t('SMS (MSG91)')}</option></select></label>
            {wa && <label className="f">{t('Phone number ID')}<input value={f.senderId} disabled={!owner} onChange={(e) => setF({ ...f, senderId: e.target.value.trim() })} placeholder="1234567890123456" /></label>}
            <label className="f">{wa ? t('Approved template name') : t('DLT template ID')}<input value={f.template} disabled={!owner} onChange={(e) => setF({ ...f, template: e.target.value })} placeholder={wa ? 'daily_summary' : '64f0a1b2c3d4'} /></label>
            <label className="f">{t('Send to (mobile numbers)')}<input value={f.recipients} disabled={!owner} onChange={(e) => setF({ ...f, recipients: e.target.value })} placeholder="+91 98480 22338, +91 98765 01234" /></label>
            <label className="f">{t('Daily summary at')}<input type="time" value={f.dailyAt} disabled={!owner} onChange={(e) => setF({ ...f, dailyAt: e.target.value })} /></label>
            <label className="f">{t('API key')}<input type="password" autoComplete="off" value={f.apiKey} disabled={!owner} onChange={(e) => setF({ ...f, apiKey: e.target.value })}
              placeholder={c.keySet ? t('Saved key ending ••••{hint}; type a new key to replace it', { hint: c.keyHint ?? '' }) : t('Paste the key from your provider')} /></label>
            <label className="f" style={{ alignSelf: 'end' }}><span><input type="checkbox" style={{ width: 'auto', height: 'auto', marginRight: 6 }} checked={f.enabled} disabled={!owner} onChange={(e) => setF({ ...f, enabled: e.target.checked })} />{t('Send the daily summary automatically')}</span></label>
            {owner && <div className="actions" style={{ alignSelf: 'end' }}><button className="btn primary" disabled={save.isPending}>{t('Save')}</button>
              <button type="button" className="btn" disabled={!c.keySet || test.isPending} onClick={() => test.mutate()}>{t('Send test')}</button></div>}
          </form>
        </Card>
        <Card title={t('Send now')} sub={t("Today's summary, the same text as on the owner's report.")}>
          <button className="btn" disabled={!c.keySet || daily.isPending} onClick={() => daily.mutate()}>{t("Send today's summary now")}</button>
          {c.keySet && <p className="muted" style={{ fontSize: 12 }}>{c.enabled ? t('Sent automatically every day at {time}.', { time: c.dailyAt ?? '' }) : t('Automatic sending is off.')}</p>}
        </Card>
      </div>
      <Card className="mt" title={t('Messages sent')}>
        {!log.data ? <Skeleton /> : log.data.length === 0 ? <p className="muted">{t('Nothing sent yet.')}</p> : (
          <div className="tblwrap"><table className="tbl"><thead><tr><th>{t('When')}</th><th>{t('Kind')}</th><th>{t('To')}</th><th>{t('Status')}</th><th>{t('Message')}</th></tr></thead>
            <tbody>{log.data.map((r, i) => <tr key={i}><td style={{ whiteSpace: 'nowrap' }}>{new Date(r.sent_at).toLocaleString('en-IN')}</td><td>{r.kind}</td><td>+{r.recipient}</td>
              <td><Chip tone={r.status === 'SENT' ? 'ok' : 'bad'}>{r.status}</Chip>{r.error && <div className="bad" style={{ fontSize: 12 }}>{r.error.slice(0, 160)}</div>}</td>
              <td className="muted" style={{ fontSize: 12 }}>{r.text_sent.slice(0, 120)}</td></tr>)}</tbody></table></div>)}
      </Card>
    </>
  );
}
