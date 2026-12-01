import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useAuth } from '../auth/auth';
import { Card, Chip, Skeleton, useToast } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import { can } from '../lib/access';
import { PageHead, usePlant } from '../shell/Shell';

interface Item { code: string; name: string; kind: string; variety: string | null; grade: string | null; lengthBand: string | null; hsn: string | null; active: boolean }
const KINDS = ['PADDY', 'RICE', 'BROKEN', 'BYPRODUCT', 'OTHER'];
const BLANK = { code: '', name: '', kind: 'BROKEN', variety: '', grade: '', lengthBand: '', hsn: '' };

export function Items() {
  const { api } = useAuth();
  const { me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  const edit = can(me.roles, 'INVENTORY', 'APPROVE');
  const items = useQuery({ queryKey: ['items'], queryFn: () => api.get<Item[]>('/api/v1/items') });
  const [p, setP] = useState({ variety: '1121', basmati: true, process: 'RAW' });
  const [f, setF] = useState(BLANK);
  const preset = useMutation({
    mutationFn: () => api.post<{ added: number; kept: number }>('/api/v1/items/presets', p),
    onSuccess: (r) => { toast(t('{added} items added; {kept} were already there', { added: String(r.added), kept: String(r.kept) })); qc.invalidateQueries({ queryKey: ['items'] }); },
    onError: (e: Error) => toast(ts(e.message), true),
  });
  const save = useMutation({
    mutationFn: () => api.put<Item>('/api/v1/items', { ...f, active: true }),
    onSuccess: (i) => { toast(t('Saved {code}', { code: i.code })); setF(BLANK); qc.invalidateQueries({ queryKey: ['items'] }); },
    onError: (e: Error) => toast(ts(e.message), true),
  });
  return (
    <>
      <PageHead eyebrow={t('Settings')} title={t('Items and grades')} sub={t('What the mill buys, makes and sells. Presets add a variety’s paddy, full grain, broken grades, bran and husk with HSN codes.')} />
      {edit && <div className="grid2">
        <Card title={t('Add a variety’s items')} sub={t('Grade length bands are typical; edit them to match your buyers. Confirm 8-digit HSN codes with your accountant.')}>
          <form className="formgrid" onSubmit={(e) => { e.preventDefault(); preset.mutate(); }}>
            <label className="f">{t('Variety')}<input required value={p.variety} onChange={(e) => setP({ ...p, variety: e.target.value })} placeholder="1121, 1509, 1718, BPT5204" /></label>
            <label className="f">{t('Rice type')}<select value={p.basmati ? 'B' : 'N'} onChange={(e) => setP({ ...p, basmati: e.target.value === 'B' })}>
              <option value="B">{t('Basmati (Tibar, Dubar, Mongra…)')}</option><option value="N">{t('Non-basmati (head rice and broken)')}</option></select></label>
            {p.basmati && <label className="f">{t('Process')}<select value={p.process} onChange={(e) => setP({ ...p, process: e.target.value })}>
              <option value="RAW">{t('Raw')}</option><option value="STEAM">{t('Steam')}</option><option value="GOLDEN_SELLA">{t('Golden sella')}</option><option value="WHITE_SELLA">{t('White sella')}</option></select></label>}
            <div className="actions" style={{ alignSelf: 'end' }}><button className="btn primary" disabled={preset.isPending}>{t('Add items')}</button></div>
          </form>
        </Card>
        <Card title={t('Add or change one item')}>
          <form className="formgrid" onSubmit={(e) => { e.preventDefault(); save.mutate(); }}>
            <label className="f">{t('Item code')}<input required value={f.code} onChange={(e) => setF({ ...f, code: e.target.value.toUpperCase() })} placeholder="RICE-1121-DUBAR" /></label>
            <label className="f">{t('Name')}<input required value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} /></label>
            <label className="f">{t('Kind')}<select value={f.kind} onChange={(e) => setF({ ...f, kind: e.target.value })}>{KINDS.map((k) => <option key={k}>{k}</option>)}</select></label>
            <label className="f">{t('Grade')}<input value={f.grade} onChange={(e) => setF({ ...f, grade: e.target.value })} /></label>
            <label className="f">{t('Length band')}<input value={f.lengthBand} onChange={(e) => setF({ ...f, lengthBand: e.target.value })} /></label>
            <label className="f">HSN<input value={f.hsn} onChange={(e) => setF({ ...f, hsn: e.target.value })} /></label>
            <div className="actions" style={{ alignSelf: 'end' }}><button className="btn" disabled={save.isPending}>{t('Save item')}</button></div>
          </form>
        </Card>
      </div>}
      <Card className="mt" title={t('Items')}>
        {!items.data ? <Skeleton /> : items.data.length === 0 ? <p className="muted">{t('No items yet. Add a variety’s items above.')}</p> : (
          <div className="tblwrap"><table className="tbl">
            <thead><tr><th>{t('Item code')}</th><th>{t('Name')}</th><th>{t('Kind')}</th><th>{t('Length band')}</th><th>HSN</th><th /></tr></thead>
            <tbody>{items.data.map((i) => (
              <tr key={i.code}><td><code>{i.code}</code></td><td>{i.name}</td><td><Chip tone={i.kind === 'BROKEN' ? 'warn' : i.kind === 'RICE' ? 'ok' : 'mute'}>{i.kind}</Chip></td>
                <td className="muted">{i.lengthBand ?? ''}</td><td>{i.hsn ?? ''}</td>
                <td>{edit && <button className="btn" onClick={() => setF({ code: i.code, name: i.name, kind: i.kind, variety: i.variety ?? '', grade: i.grade ?? '', lengthBand: i.lengthBand ?? '', hsn: i.hsn ?? '' })}>{t('Edit')}</button>}</td></tr>))}</tbody>
          </table></div>)}
      </Card>
    </>
  );
}
