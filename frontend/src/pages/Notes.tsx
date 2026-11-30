import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import type { NoteInvoice, SalesNote } from '../api/types';
import { useAuth } from '../auth/auth';
import { Card, Chip, Skeleton, useToast } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import type { MessageKey } from '../i18n/messages';
import { can } from '../lib/access';
import { date, num, rupees } from '../lib/format';
import { PageHead, usePlant } from '../shell/Shell';

const REASON: Record<string, MessageKey> = { RETURN: 'Goods returned', RATE_REDUCTION: 'Price reduced', QUALITY_ALLOWANCE: 'Quality allowance', RATE_INCREASE: 'Price increased', OTHER: 'Other' };
const STATUS: Record<string, [MessageKey, 'warn' | 'ok' | 'mute']> = { REQUESTED: ['Waiting for approval', 'warn'], ISSUED: ['Issued', 'ok'], REJECTED: ['Rejected', 'mute'] };
type InvoiceRow = { id: string; invoiceNo: string; invoiceDate: string; customer: string; total: number };

export function Notes() {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  const notes = useQuery({ queryKey: ['notes', plantId], queryFn: () => api.get<SalesNote[]>(`/api/v1/sales/plants/${plantId}/notes`), enabled: !!plantId });
  const invoices = useQuery({ queryKey: ['dispatches', plantId], queryFn: () => api.get<InvoiceRow[]>(`/api/v1/sales/plants/${plantId}/dispatches`), enabled: !!plantId });
  const locations = useQuery({ queryKey: ['locations', plantId], queryFn: () => api.get<{ code: string; active: boolean }[]>(`/api/v1/stock/plants/${plantId}/locations`), enabled: !!plantId });
  const post = useMutation({ mutationFn: ({ path, body }: { path: string; body: unknown }) => api.post<Record<string, unknown>>(path, body),
    onSuccess: () => ['notes', 'note-invoice', 'alerts', 'receivables', 'dispatches', 'gst'].forEach((k) => qc.invalidateQueries({ queryKey: [k] })), onError: (e: Error) => toast(ts(e.message), true) });
  const [dispatchId, setDispatchId] = useState('');
  const inv = useQuery({ queryKey: ['note-invoice', dispatchId], queryFn: () => api.get<NoteInvoice>(`/api/v1/sales/invoices/${dispatchId}/for-note`), enabled: !!dispatchId });
  const blank = { kind: 'CREDIT', reasonCode: 'RATE_REDUCTION', reason: '', returnLocation: '', qty: {} as Record<number, string>, rate: {} as Record<number, string> };
  const [f, setF] = useState(blank);
  const [reject, setReject] = useState<{ id: string; reason: string } | null>(null);
  const decide = can(me.roles, 'SALES', 'APPROVE'), ask = can(me.roles, 'SALES', 'CREATE');
  const waiting = (notes.data ?? []).filter((n) => n.status === 'REQUESTED'), done = (notes.data ?? []).filter((n) => n.status !== 'REQUESTED');
  const ret = f.reasonCode === 'RETURN';
  const reasons = f.kind === 'CREDIT' ? ['RETURN', 'RATE_REDUCTION', 'QUALITY_ALLOWANCE', 'OTHER'] : ['RATE_INCREASE', 'OTHER'];
  const lines = Object.entries(f.qty).filter(([, q]) => Number(q) > 0).map(([id, q]) => ({ lineId: Number(id), qtyMt: Number(q), ratePerQtl: ret ? null : Number(f.rate[Number(id)] || 0) }));
  return (
    <>
      <PageHead eyebrow={t('Commercial')} title={t('Credit & debit notes')} sub={t('Changes after an invoice: goods returned, price or quality adjustments. Sales asks; the owner or mill manager issues.')} />
      {waiting.length > 0 && (
        <Card title={t('Waiting for approval')}>
          <div className="tblwrap"><table className="tbl"><tbody>{waiting.map((n) => (
            <tr key={n.id}><td><Chip tone={n.kind === 'CREDIT' ? 'info' : 'warn'}>{t(n.kind === 'CREDIT' ? 'Credit note' : 'Debit note')}</Chip></td>
              <td><b>{n.invoiceNo}</b> · {n.customer}<div className="muted" style={{ fontSize: 12 }}>{t(REASON[n.reasonCode])}: {n.reason}</div><div className="muted" style={{ fontSize: 12 }}>{t('asked by {who}', { who: n.requestedBy })}</div></td>
              <td className="num"><b>{rupees(Number(n.total))}</b></td>
              <td style={{ whiteSpace: 'nowrap' }}>{decide && (<>
                <button className="btn sm primary" disabled={post.isPending} onClick={() => post.mutate({ path: `/api/v1/sales/notes/${n.id}/decision`, body: { approve: true } },
                  { onSuccess: (r) => toast(t('Issued {no}', { no: String(r.noteNo) })) })}>{t('Issue')}</button>{' '}
                <button className="btn sm" onClick={() => setReject({ id: n.id, reason: '' })}>{t('Reject')}</button></>)}</td></tr>))}</tbody></table></div>
          {reject && (
            <form className="formgrid mt" onSubmit={(e) => { e.preventDefault(); post.mutate({ path: `/api/v1/sales/notes/${reject.id}/decision`, body: { approve: false, reason: reject.reason } },
              { onSuccess: () => { toast(t('Note rejected')); setReject(null); } }); }}>
              <label className="f" style={{ gridColumn: '1 / -1' }}>{t('Why is the note rejected?')}<input autoFocus required minLength={5} value={reject.reason} onChange={(e) => setReject({ ...reject, reason: e.target.value })} /></label>
              <div className="actions"><button className="btn danger" disabled={post.isPending}>{t('Reject note')}</button><button type="button" className="btn" onClick={() => setReject(null)}>{t('Cancel')}</button></div>
            </form>)}
        </Card>)}

      {ask && (
        <Card className="mt" title={t('Raise a note')}>
          <div className="formgrid">
            <label className="f" style={{ gridColumn: '1 / -1' }}>{t('Invoice')}<select value={dispatchId} onChange={(e) => { setDispatchId(e.target.value); setF(blank); }}>
              <option value="">{t('Choose…')}</option>{(invoices.data ?? []).map((d) => <option key={d.id} value={d.id}>{d.invoiceNo} · {d.customer} · {rupees(Number(d.total))}</option>)}</select></label>
          </div>
          {dispatchId && (!inv.data ? <Skeleton /> : (
            <form className="formgrid mt" onSubmit={(e) => { e.preventDefault(); post.mutate({ path: '/api/v1/sales/notes', body: { dispatchId, kind: f.kind, reasonCode: f.reasonCode, reason: f.reason,
              returnLocation: ret ? f.returnLocation : null, lines } }, { onSuccess: (r) => { toast(t('Note for {amount} sent for approval', { amount: rupees(Number(r.total)) })); setF(blank); } }); }}>
              <p className="muted" style={{ gridColumn: '1 / -1', fontSize: 12, margin: 0 }}>{t('Invoice of {date}; a credit note can be issued until {deadline}', { date: date(inv.data.invoiceDate), deadline: date(inv.data.creditNoteDeadline) })}</p>
              <label className="f">{t('Note')}<select value={f.kind} onChange={(e) => setF({ ...f, kind: e.target.value, reasonCode: e.target.value === 'CREDIT' ? 'RATE_REDUCTION' : 'RATE_INCREASE' })}>
                <option value="CREDIT">{t('Credit note')}</option><option value="DEBIT">{t('Debit note')}</option></select></label>
              <label className="f">{t('For')}<select value={f.reasonCode} onChange={(e) => setF({ ...f, reasonCode: e.target.value })}>{reasons.map((r) => <option key={r} value={r}>{t(REASON[r])}</option>)}</select></label>
              {ret && <label className="f">{t('Returned goods go into')}<select required value={f.returnLocation} onChange={(e) => setF({ ...f, returnLocation: e.target.value })}><option value="">{t('Choose…')}</option>
                {(locations.data ?? []).filter((l) => l.active !== false).map((l) => <option key={l.code} value={l.code}>{l.code}</option>)}</select></label>}
              <div className="tblwrap" style={{ gridColumn: '1 / -1' }}><table className="tbl">
                <thead><tr><th>{t('Item')}</th><th className="num">{t('Invoiced')}</th><th className="num">{t('Already')}</th><th className="num">{t('Quantity (MT)')}</th>{!ret && <th className="num">{t('₹ per quintal')}</th>}</tr></thead>
                <tbody>{inv.data.lines.map((l) => (
                  <tr key={l.lineId}><td><b>{l.item}</b><div className="muted" style={{ fontSize: 12 }}>{rupees(Number(l.ratePerQtl))}/qtl · {Number(l.gstPct)}%</div></td>
                    <td className="num">{num(Number(l.qtyMt), 3)} MT</td>
                    <td className="num muted" style={{ fontSize: 12 }}>{Number(l.returnedMt) > 0 && <div>{t('returned {qty} MT', { qty: num(Number(l.returnedMt), 3) })}</div>}{Number(l.creditedTaxable) > 0 && <div>{t('credited {amount}', { amount: rupees(Number(l.creditedTaxable)) })}</div>}</td>
                    <td className="num"><input aria-label={t('Quantity on {item}', { item: l.item })} type="number" min="0" step="0.001" max={l.qtyMt} value={f.qty[l.lineId] ?? ''} onChange={(e) => setF({ ...f, qty: { ...f.qty, [l.lineId]: e.target.value } })} style={{ width: 110 }} /></td>
                    {!ret && <td className="num"><input aria-label={t('Amount per quintal on {item}', { item: l.item })} type="number" min="0" step="0.01" value={f.rate[l.lineId] ?? ''} onChange={(e) => setF({ ...f, rate: { ...f.rate, [l.lineId]: e.target.value } })} style={{ width: 110 }} /></td>}</tr>))}</tbody>
              </table></div>
              <label className="f" style={{ gridColumn: '1 / -1' }}>{t('Reason, printed on the note')}<input required minLength={10} value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} /></label>
              <div className="actions"><button className="btn primary" disabled={post.isPending || lines.length === 0}>{t('Send for approval')}</button></div>
            </form>))}
        </Card>)}

      <Card className="mt" title={t('Notes')}>
        {!notes.data ? <Skeleton /> : done.length === 0 ? <p className="muted">{t('No notes yet.')}</p> : (
          <div className="tblwrap"><table className="tbl">
            <thead><tr><th>{t('Note')}</th><th>{t('Invoice')}</th><th>{t('Status')}</th><th className="num">{t('Amount')}</th><th className="num">{t('Settled against invoices')}</th></tr></thead>
            <tbody>{done.map((n) => (
              <tr key={n.id}><td><b>{n.noteNo ?? '–'}</b><div className="muted" style={{ fontSize: 12 }}>{t(n.kind === 'CREDIT' ? 'Credit note' : 'Debit note')} · {t(REASON[n.reasonCode])}{n.noteDate ? ` · ${date(n.noteDate)}` : ''}</div></td>
                <td>{n.invoiceNo}<div className="muted" style={{ fontSize: 12 }}>{n.customer}</div></td>
                <td><Chip tone={STATUS[n.status][1]}>{t(STATUS[n.status][0])}</Chip>{n.decisionReason && <div className="muted" style={{ fontSize: 12 }}>{n.decisionReason}</div>}</td>
                <td className="num">{rupees(Number(n.total))}</td><td className="num">{n.kind === 'CREDIT' && n.status === 'ISSUED' ? rupees(Number(n.applied)) : '–'}</td></tr>))}</tbody>
          </table></div>)}
      </Card>
    </>
  );
}
