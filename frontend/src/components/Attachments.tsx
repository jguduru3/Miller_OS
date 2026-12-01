import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useAuth } from '../auth/auth';
import { useI18n } from '../i18n/i18n';
import { fromDevice, keepStorage, saveOnDevice, sha256, shrink, thisDevice } from '../lib/deviceFiles';
import { Chip, useToast } from './ui';

interface Att { id: string; title: string; file_name: string; mime_type: string; size_bytes: number; sha256: string; doc_no: string | null; doc_date: string | null;
  valid_until: string | null; amount_inr: number | null; note: string | null; device_id: string; device_label: string | null; created_by: string; created_at: string;
  removed_at: string | null; removed_reason: string | null }
type Here = { url: string; ok: boolean } | null;

/** Photos and PDFs for one record. The file stays on the device that took it; everyone sees what is attached and where. */
export function Attachments({ recordType, recordId, titleHint }: { recordType: string; recordId: string; titleHint?: string }) {
  const { api } = useAuth();
  const { t, ts } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  const device = thisDevice();
  const key = ['attachments', recordType, recordId];
  const list = useQuery({ queryKey: key, queryFn: () => api.get<Att[]>(`/api/v1/attachments?recordType=${recordType}&recordId=${encodeURIComponent(recordId)}`) });
  const [here, setHere] = useState<Record<string, Here>>({});
  const [f, setF] = useState({ title: titleHint ?? '', docNo: '', validUntil: '', amount: '', note: '' });
  const [file, setFile] = useState<File | null>(null);
  useEffect(() => {
    let urls: string[] = [];
    (async () => {
      const out: Record<string, Here> = {};
      for (const a of list.data ?? []) {
        const s = await fromDevice(a.sha256).catch(() => undefined);
        if (s) { const url = URL.createObjectURL(s.blob); urls.push(url); out[a.id] = { url, ok: (await sha256(s.blob)) === a.sha256 }; } else out[a.id] = null;
      }
      setHere(out);
    })();
    return () => urls.forEach((u) => URL.revokeObjectURL(u));
  }, [list.data]);
  const add = useMutation({
    mutationFn: async () => {
      if (!file) throw new Error('Choose a photo or PDF');
      const blob = await shrink(file), sha = await sha256(blob);
      const type = blob.type || file.type, name = type === 'image/jpeg' && !/\.jpe?g$/i.test(file.name) ? file.name.replace(/\.[^.]+$/, '') + '.jpg' : file.name;
      await saveOnDevice(sha, { blob, name, type, savedAt: new Date().toISOString() });
      await keepStorage();
      return api.post('/api/v1/attachments', { recordType, recordId, title: f.title, fileName: name, mimeType: type, sizeBytes: blob.size, sha256: sha, docNo: f.docNo || null,
        validUntil: f.validUntil || null, amountInr: f.amount ? Number(f.amount) : null, note: f.note || null, deviceId: device.id, deviceLabel: device.label });
    },
    onSuccess: () => { toast(t('Attached; the file stays on this device')); setFile(null); setF({ title: titleHint ?? '', docNo: '', validUntil: '', amount: '', note: '' }); qc.invalidateQueries({ queryKey: key }); },
    onError: (e: Error) => toast(ts(e.message), true),
  });
  const remove = useMutation({
    mutationFn: ({ id, reason }: { id: string; reason: string }) => api.post(`/api/v1/attachments/${id}/remove`, { reason }),
    onSuccess: () => qc.invalidateQueries({ queryKey: key }), onError: (e: Error) => toast(ts(e.message), true),
  });
  const share = async (a: Att) => {
    const s = await fromDevice(a.sha256); if (!s) return;
    const fileObj = new File([s.blob], s.name, { type: s.type });
    const nav = navigator as Navigator & { canShare?: (d: { files: File[] }) => boolean };
    if (nav.canShare?.({ files: [fileObj] })) { try { await nav.share({ files: [fileObj], text: a.title }); return; } catch { /* closed */ } }
    const link = document.createElement('a'); link.href = URL.createObjectURL(s.blob); link.download = s.name; document.body.appendChild(link); link.click(); link.remove();
  };
  return (
    <div className="mt" data-testid="attachments">
      <h4 style={{ margin: '8px 0' }}>{t('Attachments')}</h4>
      {(list.data ?? []).length === 0 && <p className="muted" style={{ fontSize: 13 }}>{t('Nothing attached yet.')}</p>}
      {(list.data ?? []).map((a) => {
        const h = here[a.id];
        return (
          <div key={a.id} data-testid={`att-${a.title}`} style={{ display: 'flex', gap: 10, alignItems: 'flex-start', padding: '8px 0', borderBottom: '1px solid var(--line)', opacity: a.removed_at ? 0.55 : 1 }}>
            {h && a.mime_type.startsWith('image/') ? <img src={h.url} alt={a.title} style={{ width: 64, height: 64, objectFit: 'cover', borderRadius: 4 }} />
              : <div style={{ width: 64, height: 64, display: 'grid', placeItems: 'center', background: 'var(--surface-2, #f2f2f0)', borderRadius: 4, fontSize: 11 }}>{a.mime_type === 'application/pdf' ? 'PDF' : '—'}</div>}
            <div style={{ flex: 1, fontSize: 13 }}>
              <b>{a.title}</b>{a.removed_at && <> <Chip tone="mute">{t('Removed')}</Chip></>}
              <div className="muted">{[a.doc_no, a.valid_until ? t('valid until {date}', { date: a.valid_until }) : null, a.amount_inr != null ? `Rs. ${Number(a.amount_inr).toLocaleString('en-IN')}` : null].filter(Boolean).join(' · ')}</div>
              <div className="muted" style={{ fontSize: 12 }}>{a.created_by} · {a.created_at.slice(0, 10)} · {h ? t('on this device') : t('kept on {device} (another device)', { device: a.device_label ?? a.device_id })}</div>
              {h && !h.ok && <div className="bad" style={{ fontSize: 12 }}>{t('This copy does not match the original (fingerprint differs).')}</div>}
              {a.removed_reason && <div className="muted" style={{ fontSize: 12 }}>{t('Reason')}: {a.removed_reason}</div>}
            </div>
            {!a.removed_at && <div className="actions">
              {h && <button className="btn" onClick={() => share(a)}>{t('Open / Share')}</button>}
              <button className="btn" onClick={() => { const reason = prompt(t('Why remove it?')); if (reason) remove.mutate({ id: a.id, reason }); }}>{t('Remove')}</button></div>}
          </div>);
      })}
      <form className="formgrid mt" onSubmit={(e) => { e.preventDefault(); add.mutate(); }}>
        <label className="f">{t('Photo or PDF')}<input type="file" accept="image/*,application/pdf" capture="environment" onChange={(e) => setFile(e.target.files?.[0] ?? null)} /></label>
        <label className="f">{t('Title')}<input required value={f.title} onChange={(e) => setF({ ...f, title: e.target.value })} /></label>
        <label className="f">{t('Document number')}<input value={f.docNo} onChange={(e) => setF({ ...f, docNo: e.target.value })} placeholder={t('Optional')} /></label>
        <label className="f">{t('Valid until')}<input type="date" value={f.validUntil} onChange={(e) => setF({ ...f, validUntil: e.target.value })} /></label>
        <label className="f">{t('Amount (₹)')}<input type="number" min="0" step="0.01" value={f.amount} onChange={(e) => setF({ ...f, amount: e.target.value })} placeholder={t('Optional')} /></label>
        <div className="actions" style={{ alignSelf: 'end' }}><button className="btn" disabled={!file || add.isPending}>{t('Attach')}</button></div>
      </form>
      <p className="muted" style={{ fontSize: 12 }}>{t('Files stay on the device that attached them; the record, its numbers and a fingerprint are saved for everyone.')}</p>
    </div>
  );
}
