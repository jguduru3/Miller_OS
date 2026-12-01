import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import type { Device } from '../api/types';
import { useAuth } from '../auth/auth';
import { Card, Chip, Skeleton, useToast } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import { can } from '../lib/access';
import { dateTime } from '../lib/format';
import { PageHead, usePlant } from '../shell/Shell';

/** Owner registers each weighbridge gateway; its signing key is shown exactly once. */
export function Weighbridges() {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['devices'], queryFn: () => api.get<Device[]>('/api/v1/devices') });
  const [code, setCode] = useState('WB-1');
  const [issued, setIssued] = useState<{ code: string; deviceKey: string } | null>(null);
  const [revoke, setRevoke] = useState<{ code: string; reason: string } | null>(null);
  const register = useMutation({
    mutationFn: () => api.post<{ code: string; deviceKey: string }>('/api/v1/devices/weighbridges', { plantId, code: code.trim() }),
    onSuccess: (r) => { setIssued(r); qc.invalidateQueries({ queryKey: ['devices'] }); },
    onError: (e: Error) => toast(ts(e.message), true),
  });
  const doRevoke = useMutation({
    mutationFn: (r: { code: string; reason: string }) => api.post(`/api/v1/devices/weighbridges/${encodeURIComponent(r.code)}/revoke`, { reason: r.reason }),
    onSuccess: () => { setRevoke(null); toast(t('Key revoked')); qc.invalidateQueries({ queryKey: ['devices'] }); },
    onError: (e: Error) => toast(ts(e.message), true),
  });
  const owner = can(me.roles, 'SETTINGS', 'APPROVE');
  const rows = (q.data ?? []).filter((d) => d.kind === 'WEIGHBRIDGE');

  return (
    <>
      <PageHead eyebrow={t('Settings')} title={t('Weighbridges')} sub={t('Each weighbridge signs its readings with its own key. The key is shown once, when you register it.')} />
      {owner && (
        <Card title={t('Register weighbridge')}>
          <form className="formgrid" onSubmit={(e) => { e.preventDefault(); setIssued(null); register.mutate(); }}>
            <label className="f">{t('Weighbridge code')}<input required pattern="[A-Za-z0-9-]{1,32}" value={code} onChange={(e) => setCode(e.target.value)} /></label>
            <div style={{ alignSelf: 'end' }}><button className="btn primary" disabled={register.isPending}>{t('Register weighbridge')}</button></div>
          </form>
          {issued && (
            <div className="notice mt">
              <p>{t('Key for {code}: set it as DEVICE_KEY on the gateway. It will not be shown again.', { code: issued.code })}</p>
              <code style={{ wordBreak: 'break-all', userSelect: 'all', display: 'block', padding: '8px 0' }} data-testid="device-key">{issued.deviceKey}</code>
            </div>)}
        </Card>)}
      <Card className="mt" title={t('Registered weighbridges')}>
        {q.isError ? <div className="notice bad">{ts((q.error as Error).message)}</div> : q.isLoading ? <Skeleton /> : rows.length === 0 ? <p className="muted">{t('No weighbridge registered yet.')}</p> : (
          <div className="tblwrap"><table className="tbl">
            <thead><tr><th>{t('Weighbridge code')}</th><th>{t('Plant')}</th><th>{t('Last seen')}</th><th /></tr></thead>
            <tbody>{rows.map((d) => (
              <tr key={d.code} style={d.revoked ? { opacity: 0.6 } : undefined}><td><b>{d.code}</b>{d.revoked && <> <Chip tone="bad">{t('Key revoked')}</Chip></>}</td><td>{d.plant}</td>
                <td className="muted">{d.lastSeenAt ? dateTime(d.lastSeenAt) : <Chip tone="mute">{t('Never')}</Chip>}</td>
                <td>{owner && !d.revoked && <button className="btn sm danger" onClick={() => setRevoke({ code: d.code, reason: '' })}>{t('Revoke key')}</button>}</td></tr>))}</tbody>
          </table></div>)}
        {revoke && (
          <div className="formgrid mt">
            <label className="f" style={{ gridColumn: '1 / -1' }}>{t('Reason for revoking {code}', { code: revoke.code })}<input autoFocus value={revoke.reason} onChange={(e) => setRevoke({ ...revoke, reason: e.target.value })} /></label>
            <div className="actions">
              <button className="btn danger" disabled={doRevoke.isPending || !revoke.reason.trim()} onClick={() => doRevoke.mutate({ code: revoke.code, reason: revoke.reason.trim() })}>{t('Revoke key')}</button>
              <button className="btn" onClick={() => setRevoke(null)}>{t('Cancel')}</button>
            </div>
          </div>)}
      </Card>
    </>
  );
}
