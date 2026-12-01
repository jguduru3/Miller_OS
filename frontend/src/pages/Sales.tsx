import { Attachments } from '../components/Attachments';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import type { Customer, DispatchRow, DispatchView, Invoice, LotRow, OrderDetail, OrderRow, OrderStatus, OrderView, StockRow } from '../api/types';
import { useAuth } from '../auth/auth';
import { Card, Chip, Drawer, Kpi, Skeleton, useToast } from '../components/ui';
import { useI18n } from '../i18n/i18n';
import type { MessageKey } from '../i18n/messages';
import { can } from '../lib/access';
import { date, dateTime, inr, num, rupees } from '../lib/format';
import { PageHead, usePlant } from '../shell/Shell';

const STATUS_TONE: Record<OrderStatus, 'info' | 'ok' | 'mute' | 'warn'> = { QUOTATION: 'warn', CONFIRMED: 'info', CLOSED: 'ok', CANCELLED: 'mute' };
const STATUS_LABEL: Record<OrderStatus, MessageKey> = { QUOTATION: 'Quotation', CONFIRMED: 'Confirmed', CLOSED: 'Closed', CANCELLED: 'Cancelled' };
const isRice = (item: string) => /^(CUSTODY-)?RICE-/i.test(item);
type Line = { item: string; qtyMt: string; ratePerQtl: string; gstPct: string };

export function Sales() {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  const customers = useQuery({ queryKey: ['customers'], queryFn: () => api.get<Customer[]>('/api/v1/sales/customers') });
  const orders = useQuery({ queryKey: ['orders', plantId], queryFn: () => api.get<OrderRow[]>(`/api/v1/sales/plants/${plantId}/orders`), enabled: !!plantId });
  const invoices = useQuery({ queryKey: ['invoices', plantId], queryFn: () => api.get<DispatchRow[]>(`/api/v1/sales/plants/${plantId}/dispatches`), enabled: !!plantId });
  const stock = useQuery({ queryKey: ['stock', plantId], queryFn: () => api.get<StockRow[]>(`/api/v1/stock/plants/${plantId}/balance`), enabled: !!plantId });
  const refresh = () => ['customers', 'orders', 'invoices', 'stock', 'order'].forEach((k) => qc.invalidateQueries({ queryKey: [k] }));
  const post = useMutation({ mutationFn: ({ path, body }: { path: string; body: unknown }) => api.post<unknown>(path, body), onSuccess: refresh, onError: (e: Error) => toast(ts(e.message), true) });

  const work = can(me.roles, 'SALES', 'CREATE');
  const approver = me.roles.some((r) => r === 'OWNER' || r === 'MILL_MANAGER');
  const custs = customers.data ?? [];
  const rows = orders.data ?? [];
  const catalogue = useQuery({ queryKey: ['items'], queryFn: () => api.get<{ code: string; kind: string; active: boolean }[]>('/api/v1/items') });
  // Stock items and the catalogue's saleable items (rice grades, broken, by-products), for the order lines.
  const items = [...new Set([...(stock.data ?? []).map((s) => s.item), ...(catalogue.data ?? []).filter((c) => c.active && c.kind !== 'PADDY').map((c) => c.code)])];
  const [cust, setCust] = useState({ name: '', gstin: '', stateCode: '', creditLimitInr: '' });
  const [order, setOrder] = useState({ customerId: '', quotation: false });
  const [lines, setLines] = useState<Line[]>([{ item: '', qtyMt: '', ratePerQtl: '', gstPct: '5' }]);
  const [confirmFor, setConfirmFor] = useState<{ id: string; orderNo: string; reason: string } | null>(null);
  const [cancelFor, setCancelFor] = useState<{ id: string; orderNo: string; reason: string } | null>(null);
  const [dispatchId, setDispatchId] = useState<string | null>(null);
  const [invoiceId, setInvoiceId] = useState<string | null>(null);
  const overLimit = (c: Customer) => c.creditLimitInr != null && Number(c.outstanding) > Number(c.creditLimitInr);

  return (
    <>
      <PageHead eyebrow={t('Commercial')} title={t('Sales & dispatch')} sub={t('Orders carry GST and a credit check; each dispatch is a tax invoice that takes stock out')} />
      {orders.isError && <div className="notice bad">{ts((orders.error as Error).message)}</div>}
      <div className="grid g4">
        <Kpi icon="bill" label={t('Open orders')} value={num(rows.filter((o) => o.status === 'CONFIRMED').length)} foot={inr(rows.filter((o) => o.status === 'CONFIRMED').reduce((a, o) => a + Number(o.total), 0))} />
        <Kpi icon="clock" label={t('Quotations')} value={num(rows.filter((o) => o.status === 'QUOTATION').length)} />
        <Kpi icon="truck" label={t('Invoiced')} value={inr((invoices.data ?? []).reduce((a, d) => a + Number(d.total), 0))} foot={t('{n} invoices', { n: (invoices.data ?? []).length })} />
        <Kpi icon="warn" label={t('Customers over limit')} value={num(custs.filter(overLimit).length)} />
      </div>

      {work && (
        <Card className="mt" title={t('New order')}>
          <form onSubmit={(e) => { e.preventDefault();
            post.mutate({ path: '/api/v1/sales/orders', body: { plantId, customerId: order.customerId, quotation: order.quotation,
              lines: lines.map((l) => ({ item: l.item.trim(), qtyMt: Number(l.qtyMt), ratePerQtl: Number(l.ratePerQtl), gstPct: Number(l.gstPct) })) } },
            { onSuccess: (r) => { const v = r as OrderView; toast(v.notice ? ts(v.notice) : t('Order {no}: {status}', { no: v.orderNo, status: t(STATUS_LABEL[v.status]) }), !!v.notice); setLines([{ item: '', qtyMt: '', ratePerQtl: '', gstPct: '5' }]); } }); }}>
            <div className="formgrid">
              <label className="f">{t('Customer')}<select required value={order.customerId} onChange={(e) => setOrder({ ...order, customerId: e.target.value })}>
                <option value="">{t('Choose…')}</option>{custs.map((c) => <option key={c.id} value={c.id}>{c.name}{c.stateCode ? ` · ${c.stateCode}` : ''}</option>)}</select></label>
              <label className="f" style={{ flexDirection: 'row', alignItems: 'center', gap: 8, marginTop: 22 }}>
                <input type="checkbox" checked={order.quotation} onChange={(e) => setOrder({ ...order, quotation: e.target.checked })} style={{ width: 16, height: 16 }} />{t('Save as quotation (confirm later)')}</label>
            </div>
            {lines.map((l, i) => (
              <div key={i} className="formgrid">
                <label className="f">{t('Item')}<input required list="sale-items" value={l.item} onChange={(e) => setLines(lines.map((x, j) => (j === i ? { ...x, item: e.target.value } : x)))} /></label>
                <label className="f">{t('Quantity (MT)')}<input required type="number" min="0.001" step="0.001" value={l.qtyMt} onChange={(e) => setLines(lines.map((x, j) => (j === i ? { ...x, qtyMt: e.target.value } : x)))} /></label>
                <label className="f">{t('Rate (₹ per quintal)')}<input required type="number" min="0.01" step="0.01" value={l.ratePerQtl} onChange={(e) => setLines(lines.map((x, j) => (j === i ? { ...x, ratePerQtl: e.target.value } : x)))} /></label>
                <label className="f">{t('GST %')}<input required type="number" min="0" max="28" step="0.01" value={l.gstPct} onChange={(e) => setLines(lines.map((x, j) => (j === i ? { ...x, gstPct: e.target.value } : x)))} /></label>
              </div>))}
            <datalist id="sale-items">{items.map((i) => <option key={i} value={i} />)}</datalist>
            <div className="actions">
              <button type="button" className="btn" onClick={() => setLines([...lines, { item: '', qtyMt: '', ratePerQtl: '', gstPct: '5' }])}>{t('Add line')}</button>
              <button className="btn primary" disabled={post.isPending}>{order.quotation ? t('Save quotation') : t('Create and confirm order')}</button>
            </div>
          </form>
        </Card>)}

      <Card className="mt" title={t('Orders')}>
        {orders.isLoading ? <Skeleton /> : rows.length === 0 ? <p className="muted">{t('No orders yet.')}</p> : (
          <div className="tblwrap"><table className="tbl">
            <thead><tr><th>{t('Order')}</th><th>{t('Customer')}</th><th>{t('Status')}</th><th className="num">{t('Dispatched MT')}</th><th className="num">{t('Value')}</th><th /></tr></thead>
            <tbody>{rows.map((o) => (
              <tr key={o.id}><td><b>{o.orderNo}</b><div className="muted" style={{ fontSize: 12 }}>{dateTime(o.createdAt)} · {o.createdBy}</div></td><td>{o.customer}</td>
                <td><Chip tone={STATUS_TONE[o.status]}>{t(STATUS_LABEL[o.status])}</Chip>{o.creditOverrideBy && <div className="muted" style={{ fontSize: 12 }}>{t('Credit approved by {who}', { who: o.creditOverrideBy })}</div>}</td>
                <td className="num">{num(Number(o.dispatchedMt), 3)} / {num(Number(o.orderedMt), 3)}</td><td className="num">{rupees(Number(o.total))}</td>
                <td style={{ whiteSpace: 'nowrap' }}>
                  {work && o.status === 'QUOTATION' && <button className="btn sm" onClick={() => post.mutate({ path: `/api/v1/sales/orders/${o.id}/confirm`, body: {} }, {
                    onSuccess: () => toast(t('Order {no}: {status}', { no: o.orderNo, status: t('Confirmed') })), onError: () => { if (approver) setConfirmFor({ id: o.id, orderNo: o.orderNo, reason: '' }); } })}>{t('Confirm')}</button>}{' '}
                  {o.status === 'CONFIRMED' && (work || can(me.roles, 'INVENTORY', 'CREATE')) && <button className="btn sm primary" onClick={() => setDispatchId(o.id)}>{t('Dispatch')}</button>}{' '}
                  {can(me.roles, 'SALES', 'CANCEL') && (o.status === 'QUOTATION' || (o.status === 'CONFIRMED' && Number(o.dispatchedMt) === 0)) && <button className="btn sm" onClick={() => setCancelFor({ id: o.id, orderNo: o.orderNo, reason: '' })}>{t('Cancel')}</button>}
                </td></tr>))}</tbody>
          </table></div>)}
        {confirmFor && (
          <div className="formgrid mt">
            <label className="f" style={{ gridColumn: '1 / -1' }}>{t('Reason for allowing credit above the limit on {no}', { no: confirmFor.orderNo })}<input autoFocus value={confirmFor.reason} onChange={(e) => setConfirmFor({ ...confirmFor, reason: e.target.value })} /></label>
            <div className="actions"><button className="btn primary" disabled={post.isPending || confirmFor.reason.trim().length < 10}
              onClick={() => post.mutate({ path: `/api/v1/sales/orders/${confirmFor.id}/confirm`, body: { reason: confirmFor.reason.trim() } }, { onSuccess: () => { setConfirmFor(null); toast(t('Credit approved; order confirmed')); } })}>{t('Approve credit and confirm')}</button>
              <button className="btn" onClick={() => setConfirmFor(null)}>{t('Cancel')}</button></div>
          </div>)}
        {cancelFor && (
          <div className="formgrid mt">
            <label className="f" style={{ gridColumn: '1 / -1' }}>{t('Reason for cancelling {no}', { no: cancelFor.orderNo })}<input autoFocus value={cancelFor.reason} onChange={(e) => setCancelFor({ ...cancelFor, reason: e.target.value })} /></label>
            <div className="actions"><button className="btn danger" disabled={post.isPending || !cancelFor.reason.trim()}
              onClick={() => post.mutate({ path: `/api/v1/sales/orders/${cancelFor.id}/cancel`, body: { reason: cancelFor.reason.trim() } }, { onSuccess: () => setCancelFor(null) })}>{t('Cancel order')}</button>
              <button className="btn" onClick={() => setCancelFor(null)}>{t('Close')}</button></div>
          </div>)}
      </Card>

      <div className="grid g21 mt">
        <Card title={t('Invoices')}>
          {(invoices.data ?? []).length === 0 ? <p className="muted">{t('No invoices yet.')}</p> : (
            <div className="tblwrap"><table className="tbl">
              <thead><tr><th>{t('Invoice')}</th><th>{t('Customer')}</th><th>{t('Vehicle')}</th><th>{t('E-way bill')}</th><th className="num">{t('Value')}</th><th /></tr></thead>
              <tbody>{(invoices.data ?? []).map((d) => (
                <tr key={d.id}><td><b>{d.invoiceNo}</b><div className="muted" style={{ fontSize: 12 }}>{date(d.invoiceDate)} · {d.orderNo}</div></td><td>{d.customer}</td><td>{d.vehicleNo}</td>
                  <td>{d.ewayBillNo ?? '–'}{d.complianceMode === 'TEST' && <> <Chip tone="warn">{t('Test')}</Chip></>}</td><td className="num">{rupees(Number(d.total))}</td>
                  <td><button className="btn sm" onClick={() => setInvoiceId(d.id)}>{t('Invoice')}</button></td></tr>))}</tbody>
            </table></div>)}
        </Card>
        <Card title={t('Customers')}>
          {custs.length === 0 ? <p className="muted">{t('No customers yet.')}</p> : (
            <div className="tblwrap"><table className="tbl">
              <thead><tr><th>{t('Customer')}</th><th className="num">{t('Owes')}</th><th className="num">{t('Credit limit')}</th></tr></thead>
              <tbody>{custs.map((c) => (
                <tr key={c.id}><td><b>{c.name}</b>{overLimit(c) && <> <Chip tone="bad">{t('Over limit')}</Chip></>}<div className="muted" style={{ fontSize: 12 }}>{c.gstin ?? t('State {code}', { code: c.stateCode ?? '–' })}</div></td>
                  <td className="num">{inr(Number(c.outstanding))}</td><td className="num">{c.creditLimitInr == null ? t('Cash') : inr(Number(c.creditLimitInr))}</td></tr>))}</tbody>
            </table></div>)}
          {work && (
            <form className="formgrid mt" onSubmit={(e) => { e.preventDefault(); post.mutate({ path: '/api/v1/sales/customers', body: { name: cust.name, gstin: cust.gstin || null, stateCode: cust.stateCode || null,
              creditLimitInr: cust.creditLimitInr ? Number(cust.creditLimitInr) : null } }, { onSuccess: () => { toast(t('Customer saved')); setCust({ name: '', gstin: '', stateCode: '', creditLimitInr: '' }); } }); }}>
              <label className="f">{t('Customer name')}<input required value={cust.name} onChange={(e) => setCust({ ...cust, name: e.target.value })} /></label>
              <label className="f">GSTIN<input value={cust.gstin} onChange={(e) => setCust({ ...cust, gstin: e.target.value.toUpperCase() })} maxLength={15} /></label>
              <label className="f">{t('State code')}<input value={cust.stateCode} onChange={(e) => setCust({ ...cust, stateCode: e.target.value })} maxLength={2} placeholder="36" /></label>
              <label className="f">{t('Credit limit (₹, empty for cash)')}<input type="number" min="0" value={cust.creditLimitInr} onChange={(e) => setCust({ ...cust, creditLimitInr: e.target.value })} /></label>
              <div style={{ alignSelf: 'end' }}><button className="btn primary" disabled={post.isPending}>{t('Save customer')}</button></div>
            </form>)}
        </Card>
      </div>
      {dispatchId && <DispatchDrawer id={dispatchId} stock={stock.data ?? []} onClose={() => setDispatchId(null)} onDone={(v) => { setDispatchId(null); refresh(); setInvoiceId(v.id); }} />}
      {invoiceId && <InvoiceDrawer id={invoiceId} onClose={() => setInvoiceId(null)} />}
    </>
  );
}

function DispatchDrawer({ id, stock, onClose, onDone }: { id: string; stock: StockRow[]; onClose: () => void; onDone: (v: DispatchView) => void }) {
  const { api } = useAuth();
  const { plantId, me } = usePlant();
  const { t, ts } = useI18n();
  const toast = useToast();
  const q = useQuery({ queryKey: ['order', id], queryFn: () => api.get<OrderDetail>(`/api/v1/sales/orders/${id}`) });
  const lots = useQuery({ queryKey: ['lots', plantId, ''], queryFn: () => api.get<LotRow[]>(`/api/v1/production/plants/${plantId}/lots`), enabled: !!plantId && can(me.roles, 'PRODUCTION', 'VIEW') });
  const [head, setHead] = useState({ vehicleNo: '', transporter: '', distanceKm: '', ewayBillNo: '' });
  const [picks, setPicks] = useState<Record<number, { qtyMt: string; location: string; lotId: string; bags: string }>>({});
  const send = useMutation({
    mutationFn: () => api.post<DispatchView>('/api/v1/sales/dispatches', { orderId: id, vehicleNo: head.vehicleNo, transporter: head.transporter || null, distanceKm: head.distanceKm ? Number(head.distanceKm) : null,
      ewayBillNo: head.ewayBillNo || null, lines: Object.entries(picks).filter(([, p]) => p.qtyMt).map(([lineId, p]) => ({ orderLineId: Number(lineId), qtyMt: Number(p.qtyMt), location: p.location, lotId: p.lotId || null, bags: p.bags ? Number(p.bags) : null })) }),
    onSuccess: (v) => { toast(t('Invoice {no} raised', { no: v.invoiceNo })); onDone(v); }, onError: (e: Error) => toast(ts(e.message), true),
  });
  const o = q.data;
  const value = o ? o.lines.reduce((a, l) => a + Number(picks[l.id]?.qtyMt || 0) * 10 * Number(l.ratePerQtl) * (1 + Number(l.gstPct) / 100), 0) : 0;
  return (
    <Drawer eyebrow={t('Dispatch')} title={o?.orderNo ?? t('Loading…')} onClose={onClose}>
      {q.isError ? <div className="notice bad">{ts((q.error as Error).message)}</div> : !o ? <Skeleton /> : (
        <form onSubmit={(e) => { e.preventDefault(); send.mutate(); }} style={{ display: 'grid', gap: 14 }}>
          <div className="kv"><div><small>{t('Customer')}</small>{o.customer}</div><div><small>{t('Place of supply')}</small>{o.placeOfSupply}</div></div>
          {o.lines.map((l) => {
            const left = Number(l.qtyMt) - Number(l.dispatchedMt);
            const p = picks[l.id] ?? { qtyMt: '', location: '', lotId: '', bags: '' };
            const set = (x: Partial<typeof p>) => setPicks({ ...picks, [l.id]: { ...p, ...x } });
            return (
              <div key={l.id} className="card" style={{ padding: 14 }}>
                <div className="eyebrow">{l.item} · {t('{left} MT left of {qty}', { left: num(left, 3), qty: num(Number(l.qtyMt), 3) })}</div>
                {left > 0 && <div className="formgrid">
                  <label className="f">{t('Quantity (MT)')}<input type="number" min="0" max={left} step="0.001" value={p.qtyMt} onChange={(e) => set({ qtyMt: e.target.value })} /></label>
                  <label className="f">{t('Bags')}<input type="number" min="1" step="1" required={!!p.qtyMt} value={p.bags} onChange={(e) => set({ bags: e.target.value })} /></label>
                  <label className="f">{t('Load from')}<select value={p.location} required={!!p.qtyMt} onChange={(e) => set({ location: e.target.value })}><option value="">{t('Choose…')}</option>
                    {stock.filter((s) => s.item === l.item && Number(s.qty_mt) > 0).map((s) => <option key={s.location} value={s.location}>{s.location} · {num(Number(s.qty_mt), 3)} MT</option>)}</select></label>
                  {isRice(l.item) && <label className="f">{t('Lot (QC released)')}<select value={p.lotId} required={!!p.qtyMt} onChange={(e) => set({ lotId: e.target.value })}><option value="">{t('Choose…')}</option>
                    {(lots.data ?? []).map((x) => <option key={x.id} value={x.id}>{x.lotNo}{x.variety ? ` · ${x.variety}` : ''}</option>)}</select></label>}
                </div>}
              </div>);
          })}
          <div className="formgrid">
            <label className="f">{t('Vehicle number')}<input required value={head.vehicleNo} onChange={(e) => setHead({ ...head, vehicleNo: e.target.value })} placeholder="PB 10 AB 4521" /></label>
            <label className="f">{t('Transporter')}<input value={head.transporter} onChange={(e) => setHead({ ...head, transporter: e.target.value })} /></label>
            <label className="f">{t('Distance (km)')}<input type="number" min="1" max="4000" value={head.distanceKm} onChange={(e) => setHead({ ...head, distanceKm: e.target.value })} /></label>
            <label className="f">{t('E-way bill number')}<input value={head.ewayBillNo} onChange={(e) => setHead({ ...head, ewayBillNo: e.target.value })} placeholder={value > 50000 ? t('Required above ₹50,000') : t('Optional')} /></label>
          </div>
          <div className="notice">{t('Invoice value about {value}', { value: rupees(value) })}</div>
          <div className="actions"><button className="btn primary" disabled={send.isPending || value <= 0}>{t('Raise invoice and dispatch')}</button></div>
        </form>)}
    </Drawer>
  );
}

function InvoiceDrawer({ id, onClose }: { id: string; onClose: () => void }) {
  const { api } = useAuth();
  const { t, ts } = useI18n();
  const q = useQuery({ queryKey: ['invoice', id], queryFn: () => api.get<Invoice>(`/api/v1/sales/dispatches/${id}/invoice`) });
  const v = q.data;
  return (
    <Drawer eyebrow={t('Tax invoice')} title={v?.invoiceNo ?? t('Loading…')} onClose={onClose}>
      {q.isError ? <div className="notice bad">{ts((q.error as Error).message)}</div> : !v ? <Skeleton /> : (
        <div className="cert">
          {v.complianceMode === 'TEST' && <div className="notice bad">{t('Test mode: e-way bill and IRN are simulated and were not filed')}</div>}
          <div className="kv">
            <div><small>{t('Seller')}</small>{v.seller}<div className="muted">GSTIN {v.sellerGstin ?? '–'} · {t('State {code}', { code: v.sellerState ?? '–' })}</div></div>
            <div><small>{t('Buyer')}</small>{v.buyer}<div className="muted">GSTIN {v.buyerGstin ?? '–'} · {t('State {code}', { code: v.buyerState ?? '–' })}</div></div>
            <div><small>{t('Date')}</small>{date(v.invoiceDate)} · {v.orderNo}</div><div><small>{t('Vehicle')}</small>{v.vehicleNo}{v.transporter ? ` · ${v.transporter}` : ''}</div>
            <div><small>{t('E-way bill')}</small>{v.ewayBillNo ?? '–'}{v.ewayValidUntil ? ` · ${t('valid until {when}', { when: dateTime(v.ewayValidUntil) })}` : ''}</div><div><small>{t('Place of supply')}</small>{v.placeOfSupply}</div>
          </div>
          <div className="tblwrap"><table className="tbl">
            <thead><tr><th>{t('Item')}</th><th>HSN</th><th className="num">MT</th><th className="num">{t('Rate (₹ per quintal)')}</th><th className="num">GST %</th><th className="num">{t('Taxable value')}</th></tr></thead>
            <tbody>{v.lines.map((l, i) => <tr key={i}><td>{l.item}{l.lotNo && <div className="muted" style={{ fontSize: 12 }}>{t('Lot')} {l.lotNo}</div>}</td><td>{l.hsn}</td><td className="num">{num(Number(l.qtyMt), 3)}</td>
              <td className="num">{num(Number(l.ratePerQtl), 2)}</td><td className="num">{num(Number(l.gstPct), 2)}</td><td className="num">{rupees(Number(l.taxable))}</td></tr>)}</tbody>
          </table></div>
          <table className="tbl"><tbody>
            <tr><td>{t('Taxable value')}</td><td className="num">{rupees(Number(v.taxable))}</td></tr>
            {Number(v.igst) > 0 ? <tr><td>IGST</td><td className="num">{rupees(Number(v.igst))}</td></tr>
              : <><tr><td>CGST</td><td className="num">{rupees(Number(v.cgst))}</td></tr><tr><td>SGST</td><td className="num">{rupees(Number(v.sgst))}</td></tr></>}
            <tr><td><b>{t('Invoice total')}</b></td><td className="num"><b>{rupees(Number(v.total))}</b></td></tr>
          </tbody></table>
          {v.irn && <p className="muted" style={{ fontSize: 12, wordBreak: 'break-all' }}>IRN {v.irn}</p>}
          <div className="actions"><button className="btn primary" onClick={() => window.print()}>{t('Print')}</button>
            <button className="btn" onClick={async () => { const { invoicePdf, shareOrSave } = await import('../lib/pdf');
              await shareOrSave(invoicePdf(v), `Invoice-${v.invoiceNo.replace(/\//g, '-')}.pdf`, `${v.seller}: invoice ${v.invoiceNo}`); }}>{t('PDF / Share')}</button>
            <a className="btn" target="_blank" rel="noreferrer" href={`https://wa.me/?text=${encodeURIComponent(`${v.seller}\nInvoice ${v.invoiceNo} dated ${v.invoiceDate}\n${v.buyer}\nAmount: Rs. ${Number(v.total).toLocaleString('en-IN', { minimumFractionDigits: 2 })}\nVehicle ${v.vehicleNo}${v.ewayBillNo ? `, e-way bill ${v.ewayBillNo}` : ''}`)}`}>{t('Send on WhatsApp')}</a></div>
        </div>)}
      {v && <Attachments recordType="INVOICE" recordId={v.invoiceNo} titleHint={t('Signed delivery copy')} />}
    </Drawer>
  );
}
