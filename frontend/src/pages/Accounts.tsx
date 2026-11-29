import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import type { AgeingTotals, Customer, DayBookRow, Payables, PaymentRow, PaymentView, ReceiptRow, ReceiptView, Receivables } from '../api/types';
import { useAuth } from '../auth/auth';
import { Card, Chip, Kpi, Skeleton, StatBars, useToast } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import type { MessageKey } from '../i18n/messages';
import { can } from '../lib/access';
import { date, dateTime, inr, rupees } from '../lib/format';
import { PageHead, usePlant } from '../shell/Shell';

const MODES = ['NEFT', 'RTGS', 'IMPS', 'UPI', 'CHEQUE', 'CASH'];
const PAY_TONE = { PENDING: 'warn', PAID: 'ok', REJECTED: 'mute' } as const;
const PAY_LABEL: Record<string, MessageKey> = { PENDING: 'Waiting for approval', PAID: 'Paid', REJECTED: 'Rejected' };
const TYPE_LABEL: Record<string, MessageKey> = { Sales: 'Sales', Purchase: 'Purchase', Receipt: 'Receipt', Payment: 'Payment' };
const BUCKETS: [keyof AgeingTotals, string][] = [['d0to30', '0–30'], ['d31to60', '31–60'], ['d61to90', '61–90'], ['over90', '90+']];
const today = () => new Date(Date.now() + 5.5 * 3600e3).toISOString().slice(0, 10);

function AgeingBars({ t }: { t: AgeingTotals | undefined }) {
  const { t: tr } = useI18n();
  if (!t) return null;
  return <StatBars format={(v) => inr(v)} items={BUCKETS.map(([k, label], i) => ({ label: tr('{range} days', { range: label }), value: Number(t[k]), colour: i === 3 ? 'var(--bad)' : `var(--c${i + 1})` }))} />;
}

export function Accounts() {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  const recv = useQuery({ queryKey: ['receivables', plantId], queryFn: () => api.get<Receivables>(`/api/v1/accounts/plants/${plantId}/receivables`), enabled: !!plantId });
  const pay = useQuery({ queryKey: ['payables', plantId], queryFn: () => api.get<Payables>(`/api/v1/accounts/plants/${plantId}/payables`), enabled: !!plantId });
  const receipts = useQuery({ queryKey: ['receipts', plantId], queryFn: () => api.get<ReceiptRow[]>(`/api/v1/accounts/plants/${plantId}/receipts`), enabled: !!plantId });
  const payments = useQuery({ queryKey: ['payments', plantId], queryFn: () => api.get<PaymentRow[]>(`/api/v1/accounts/plants/${plantId}/payments`), enabled: !!plantId });
  const work = can(me.roles, 'ACCOUNTS', 'CREATE');
  const approve = can(me.roles, 'ACCOUNTS', 'APPROVE');
  const customers = useQuery({ queryKey: ['customers'], queryFn: () => api.get<Customer[]>('/api/v1/sales/customers'), enabled: work });
  const [day, setDay] = useState(today());
  const book = useQuery({ queryKey: ['day-book', plantId, day], queryFn: () => api.get<DayBookRow[]>(`/api/v1/accounts/plants/${plantId}/day-book?date=${day}`), enabled: !!plantId });
  const refresh = () => ['receivables', 'payables', 'receipts', 'payments', 'day-book', 'customers'].forEach((k) => qc.invalidateQueries({ queryKey: [k] }));
  const post = useMutation({ mutationFn: ({ path, body }: { path: string; body: unknown }) => api.post<unknown>(path, body), onSuccess: refresh, onError: (e: Error) => toast(ts(e.message), true) });

  const [rc, setRc] = useState({ customerId: '', amount: '', mode: 'NEFT', reference: '' });
  const [picked, setPicked] = useState<string[]>([]);
  const [py, setPy] = useState({ amount: '', mode: 'NEFT', reference: '' });
  const [cancel, setCancel] = useState<{ id: string; no: string; reason: string } | null>(null);
  const [reject, setReject] = useState<{ id: string; no: string; reason: string } | null>(null);
  const [period, setPeriod] = useState({ from: today().slice(0, 8) + '01', to: today() });
  const bills = pay.data?.bills ?? [];
  const pickedBills = bills.filter((b) => picked.includes(b.billId));
  const payee = pickedBills[0]?.payee;
  const pickable = (payeeName: string) => !payee || payee === payeeName;
  const pickedDue = pickedBills.reduce((a, b) => a + Number(b.due) - Number(b.pending), 0);
  const waiting = (payments.data ?? []).filter((p) => p.status === 'PENDING');

  const downloadTally = async () => {
    try {
      const xml = await api.getText(`/api/v1/accounts/plants/${plantId}/tally?from=${period.from}&to=${period.to}`);
      const url = URL.createObjectURL(new Blob([xml], { type: 'application/xml' }));
      const a = document.createElement('a'); a.href = url; a.download = `millos-tally-${period.from}-to-${period.to}.xml`; a.click();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
      toast(t('Tally file downloaded'));
    } catch (e) { toast(ts((e as Error).message), true); }
  };

  return (
    <>
      <PageHead eyebrow={t('Commercial')} title={t('Accounts')} sub={t('Receipts settle the oldest invoices first; payments above the limit wait for the owner; Income Tax cash limits apply')} />
      {recv.isError && <div className="notice bad">{ts((recv.error as Error).message)}</div>}
      <div className="grid g4">
        <Kpi icon="bill" label={t('Receivable')} value={inr(Number(recv.data?.total.total ?? 0))} foot={t('{n} invoices', { n: recv.data?.invoices.length ?? 0 })} />
        <Kpi icon="warn" label={t('Receivable over 90 days')} value={inr(Number(recv.data?.total.over90 ?? 0))} />
        <Kpi icon="truck" label={t('Payable to sellers')} value={inr(Number(pay.data?.total.total ?? 0))} foot={t('{n} bills', { n: bills.length })} />
        <Kpi icon="clock" label={t('Payments waiting for approval')} value={String(waiting.length)} foot={inr(waiting.reduce((a, p) => a + Number(p.amount), 0))} />
      </div>

      <div className="grid g21 mt">
        <Card title={t('Receivables')} sub={t('Invoices still due, oldest first')}>
          {recv.isLoading ? <Skeleton /> : (recv.data?.invoices ?? []).length === 0 ? <p className="muted">{t('Nothing due from customers.')}</p> : (
            <div className="tblwrap"><table className="tbl">
              <thead><tr><th>{t('Invoice')}</th><th>{t('Customer')}</th><th className="num">{t('Days')}</th><th className="num">{t('Due')}</th></tr></thead>
              <tbody>{recv.data!.invoices.map((r) => <tr key={r.dispatchId}><td><b>{r.invoiceNo}</b><div className="muted" style={{ fontSize: 12 }}>{date(r.invoiceDate)}</div></td><td>{r.customer}</td>
                <td className="num" style={r.days > 90 ? { color: 'var(--bad)', fontWeight: 600 } : undefined}>{r.days}</td><td className="num">{rupees(Number(r.due))}</td></tr>)}</tbody>
            </table></div>)}
          {work && (
            <form className="formgrid mt" onSubmit={(e) => { e.preventDefault(); post.mutate({ path: '/api/v1/accounts/receipts', body: { plantId, customerId: rc.customerId, amount: Number(rc.amount), mode: rc.mode, reference: rc.reference || null } },
              { onSuccess: (r) => { const v = r as ReceiptView; toast(Number(v.onAccount) > 0 ? t('Receipt {no}: {amount} kept on account', { no: v.receiptNo, amount: rupees(Number(v.onAccount)) }) : t('Receipt {no} recorded', { no: v.receiptNo })); setRc({ ...rc, amount: '', reference: '' }); } }); }}>
              <div className="eyebrow" style={{ gridColumn: '1 / -1' }}>{t('Record a receipt')}</div>
              <label className="f">{t('Customer')}<select required value={rc.customerId} onChange={(e) => setRc({ ...rc, customerId: e.target.value })}><option value="">{t('Choose…')}</option>
                {(customers.data ?? []).map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}</select></label>
              <label className="f">{t('Amount (₹)')}<input required type="number" min="0.01" step="0.01" value={rc.amount} onChange={(e) => setRc({ ...rc, amount: e.target.value })} /></label>
              <label className="f">{t('Mode')}<select value={rc.mode} onChange={(e) => setRc({ ...rc, mode: e.target.value })}>{MODES.map((m) => <option key={m}>{m}</option>)}</select></label>
              <label className="f">{t('Bank reference (UTR, UPI or cheque no.)')}<input value={rc.reference} disabled={rc.mode === 'CASH'} onChange={(e) => setRc({ ...rc, reference: e.target.value })} /></label>
              <div style={{ alignSelf: 'end' }}><button className="btn primary" disabled={post.isPending}>{t('Record receipt')}</button></div>
            </form>)}
        </Card>
        <Card title={t('Receivable age')} sub={t('Days since invoice')}><AgeingBars t={recv.data?.total} /></Card>
      </div>

      <Card className="mt" title={t('Payables')} sub={t('Purchase bills still due; choose the bills of one seller to pay them')}>
        {pay.isLoading ? <Skeleton /> : bills.length === 0 ? <p className="muted">{t('Nothing due to sellers.')}</p> : (
          <div className="tblwrap"><table className="tbl">
            <thead><tr><th /><th>{t('Bill')}</th><th>{t('Seller')}</th><th className="num">{t('Net payable')}</th><th className="num">{t('Paid')}</th><th className="num">{t('Waiting')}</th><th className="num">{t('Due')}</th></tr></thead>
            <tbody>{bills.map((b) => (
              <tr key={b.billId} style={!pickable(b.payee) ? { opacity: 0.45 } : undefined}>
                <td>{work && <input type="checkbox" aria-label={t('Pay {bill}', { bill: b.billNo })} disabled={!pickable(b.payee) || Number(b.due) - Number(b.pending) <= 0} checked={picked.includes(b.billId)}
                  onChange={(e) => { setPicked(e.target.checked ? [...picked, b.billId] : picked.filter((x) => x !== b.billId)); setPy((v) => ({ ...v, amount: '' })); }} style={{ width: 16, height: 16 }} />}</td>
                <td><b>{b.billNo}</b><div className="muted" style={{ fontSize: 12 }}>{date(b.billDate)}</div></td><td>{b.payee}</td>
                <td className="num">{rupees(Number(b.netPayable))}</td><td className="num">{rupees(Number(b.paid))}</td><td className="num">{Number(b.pending) > 0 ? rupees(Number(b.pending)) : '–'}</td>
                <td className="num"><b>{rupees(Number(b.due))}</b></td></tr>))}</tbody>
          </table></div>)}
        {work && picked.length > 0 && (
          <form className="formgrid mt" onSubmit={(e) => { e.preventDefault(); post.mutate({ path: '/api/v1/accounts/payments', body: { plantId, billIds: picked, amount: Number(py.amount || pickedDue), mode: py.mode, reference: py.reference || null } },
            { onSuccess: (r) => { const v = r as PaymentView; toast(v.status === 'PENDING' ? t('Payment {no} is waiting for approval', { no: v.paymentNo }) : t('Payment {no} made', { no: v.paymentNo })); setPicked([]); setPy({ amount: '', mode: 'NEFT', reference: '' }); } }); }}>
            <div className="eyebrow" style={{ gridColumn: '1 / -1' }}>{t('Pay {payee}: {due} due on {n} bills', { payee: payee ?? '', due: rupees(pickedDue), n: picked.length })}</div>
            <label className="f">{t('Amount (₹)')}<input type="number" min="0.01" step="0.01" max={pickedDue} placeholder={String(pickedDue)} value={py.amount} onChange={(e) => setPy({ ...py, amount: e.target.value })} /></label>
            <label className="f">{t('Mode')}<select value={py.mode} onChange={(e) => setPy({ ...py, mode: e.target.value })}>{MODES.map((m) => <option key={m}>{m}</option>)}</select></label>
            <label className="f">{t('Bank reference (UTR, UPI or cheque no.)')}<input value={py.reference} disabled={py.mode === 'CASH'} onChange={(e) => setPy({ ...py, reference: e.target.value })} /></label>
            <div className="actions" style={{ alignSelf: 'end' }}><button className="btn primary" disabled={post.isPending}>{t('Pay')}</button><button type="button" className="btn" onClick={() => setPicked([])}>{t('Cancel')}</button></div>
          </form>)}
      </Card>

      <Card className="mt" title={t('Payments')}>
          {(payments.data ?? []).length === 0 ? <p className="muted">{t('No payments yet.')}</p> : (
            <div className="tblwrap"><table className="tbl">
              <thead><tr><th>{t('Payment')}</th><th>{t('Seller')}</th><th className="num">{t('Amount')}</th><th>{t('Status')}</th><th /></tr></thead>
              <tbody>{(payments.data ?? []).map((p) => (
                <tr key={p.id}><td><b>{p.paymentNo}</b><div className="muted" style={{ fontSize: 12 }}>{p.mode}{p.reference ? ` · ${p.reference}` : ''} · {p.bills}</div></td><td>{p.payee}</td>
                  <td className="num">{rupees(Number(p.amount))}</td>
                  <td><Chip tone={PAY_TONE[p.status]}>{t(PAY_LABEL[p.status])}</Chip><div className="muted" style={{ fontSize: 12 }}>{p.decidedBy ?? p.requestedBy}{p.decisionReason ? ` · ${p.decisionReason}` : ''}</div></td>
                  <td style={{ whiteSpace: 'nowrap' }}>{approve && p.status === 'PENDING' && <>
                    <button className="btn sm primary" disabled={post.isPending} onClick={() => post.mutate({ path: `/api/v1/accounts/payments/${p.id}/decision`, body: { approve: true } }, { onSuccess: () => toast(t('Payment {no} made', { no: p.paymentNo })) })}>{t('Approve')}</button>{' '}
                    <button className="btn sm" onClick={() => setReject({ id: p.id, no: p.paymentNo, reason: '' })}>{t('Reject')}</button></>}</td></tr>))}</tbody>
            </table></div>)}
          {reject && (
            <div className="formgrid mt">
              <label className="f" style={{ gridColumn: '1 / -1' }}>{t('Reason for rejecting {no}', { no: reject.no })}<input autoFocus value={reject.reason} onChange={(e) => setReject({ ...reject, reason: e.target.value })} /></label>
              <div className="actions"><button className="btn danger" disabled={post.isPending || !reject.reason.trim()} onClick={() => post.mutate({ path: `/api/v1/accounts/payments/${reject.id}/decision`, body: { approve: false, reason: reject.reason.trim() } }, { onSuccess: () => setReject(null) })}>{t('Reject')}</button>
                <button className="btn" onClick={() => setReject(null)}>{t('Close')}</button></div>
            </div>)}
      </Card>
      <Card className="mt" title={t('Receipts')}>
          {(receipts.data ?? []).length === 0 ? <p className="muted">{t('No receipts yet.')}</p> : (
            <div className="tblwrap"><table className="tbl">
              <thead><tr><th>{t('Receipt')}</th><th>{t('Customer')}</th><th className="num">{t('Amount')}</th><th /></tr></thead>
              <tbody>{(receipts.data ?? []).map((r) => (
                <tr key={r.id} style={r.cancelledBy ? { opacity: 0.55 } : undefined}><td><b>{r.receiptNo}</b><div className="muted" style={{ fontSize: 12 }}>{date(r.receivedOn)} · {r.mode}{r.reference ? ` · ${r.reference}` : ''}</div>
                  {r.cancelledBy && <Chip tone="mute">{t('Cancelled')}</Chip>}</td><td>{r.customer}</td><td className="num">{rupees(Number(r.amount))}</td>
                  <td>{approve && !r.cancelledBy && <button className="btn sm" onClick={() => setCancel({ id: r.id, no: r.receiptNo, reason: '' })}>{t('Cancel')}</button>}</td></tr>))}</tbody>
            </table></div>)}
          {cancel && (
            <div className="formgrid mt">
              <label className="f" style={{ gridColumn: '1 / -1' }}>{t('Reason for cancelling {no}', { no: cancel.no })}<input autoFocus value={cancel.reason} onChange={(e) => setCancel({ ...cancel, reason: e.target.value })} /></label>
              <div className="actions"><button className="btn danger" disabled={post.isPending || cancel.reason.trim().length < 10} onClick={() => post.mutate({ path: `/api/v1/accounts/receipts/${cancel.id}/cancel`, body: { reason: cancel.reason.trim() } }, { onSuccess: () => setCancel(null) })}>{t('Cancel receipt')}</button>
                <button className="btn" onClick={() => setCancel(null)}>{t('Close')}</button></div>
            </div>)}
      </Card>

      <div className="grid g21 mt">
        <Card title={t('Day book')} right={<input type="date" aria-label={t('Date')} value={day} max={today()} onChange={(e) => setDay(e.target.value)} style={{ width: 'auto' }} />}>
          {book.isLoading ? <Skeleton /> : (book.data ?? []).length === 0 ? <p className="muted">{t('Nothing recorded on this day.')}</p> : (
            <div className="tblwrap"><table className="tbl">
              <thead><tr><th>{t('Type')}</th><th>{t('Number')}</th><th>{t('Party')}</th><th className="num">{t('Amount')}</th><th>{t('When')}</th></tr></thead>
              <tbody>{(book.data ?? []).map((b) => <tr key={b.type + b.no}><td>{t(TYPE_LABEL[b.type])}</td><td><b>{b.no}</b></td><td>{b.party}</td><td className="num">{rupees(Number(b.amount))}</td><td className="muted">{dateTime(b.at)}</td></tr>)}</tbody>
            </table></div>)}
        </Card>
        <Card title={t('Export to Tally')} sub={t('Sales, purchases, receipts and payments as vouchers for Tally import')}>
          <div className="formgrid">
            <label className="f">{t('From')}<input type="date" value={period.from} max={period.to} onChange={(e) => setPeriod({ ...period, from: e.target.value })} /></label>
            <label className="f">{t('To')}<input type="date" value={period.to} min={period.from} onChange={(e) => setPeriod({ ...period, to: e.target.value })} /></label>
          </div>
          <div className="actions mt">{can(me.roles, 'ACCOUNTS', 'EXPORT') && <button className="btn primary" onClick={downloadTally}>{t('Download Tally file')}</button>}</div>
        </Card>
      </div>
    </>
  );
}
