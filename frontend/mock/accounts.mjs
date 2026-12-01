// Accounts for the mock API, same contract and rules as the Spring API: receipts settle oldest invoices first (rest on
// account, applied later), cash limits (Sec 269ST, 40A(3) with the farmer exemption), payments above ₹1 L wait for the
// owner or mill manager (not who entered them), day book, Tally XML with balanced vouchers.
import { randomUUID } from 'node:crypto';

const VIEW = ['OWNER', 'MILL_MANAGER', 'ACCOUNTANT', 'CA'];
const WORK = ['OWNER', 'ACCOUNTANT'];
const APPROVE = ['OWNER'];
const APPROVERS = ['OWNER', 'MILL_MANAGER'];
const THRESHOLD = 100000;
const r2 = (n) => Math.round(n * 100) / 100;
const rupee = (n) => '₹' + Math.round(n).toLocaleString('en-IN');
const istDay = (d = new Date()) => new Date(d.getTime() + 5.5 * 3600e3).toISOString().slice(0, 10);
const esc = (s) => String(s ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;').replace(/'/g, '&apos;');

function reference(mode, ref, rule) {
  rule(['CASH', 'NEFT', 'RTGS', 'IMPS', 'UPI', 'CHEQUE'].includes(mode), 'Mode must be one of CASH, NEFT, RTGS, IMPS, UPI, CHEQUE');
  const r = String(ref ?? '').trim().toUpperCase().replace(/\s/g, '');
  if (mode === 'CASH') return r || null;
  if (mode === 'CHEQUE') rule(/^\d{6}$/.test(r), 'A cheque number has 6 digits');
  else if (mode === 'UPI') rule(/^\d{12}$/.test(r), 'A UPI reference has 12 digits');
  else rule(/^[A-Z0-9]{12,22}$/.test(r), `Give the bank's UTR for the ${mode} transfer (12 to 22 letters and digits)`);
  return r;
}

// Settled: standing receipts and issued credit notes. Worth: the invoice total plus issued debit notes.
const settledOnInvoice = (mill, dispatchId) => mill.receipts.filter((x) => !x.cancelledBy).flatMap((x) => x.allocations).filter((a) => a.dispatchId === dispatchId).reduce((a, x) => a + x.amount, 0)
  + (mill.notes ?? []).filter((n) => n.kind === 'CREDIT' && n.status === 'ISSUED').flatMap((n) => n.allocations).filter((a) => a.dispatchId === dispatchId).reduce((a, x) => a + x.amount, 0);
export const invoiceWorth = (mill, d) => r2(d.total + (mill.notes ?? []).filter((n) => n.dispatchId === d.id && n.kind === 'DEBIT' && n.status === 'ISSUED').reduce((a, n) => a + n.total, 0));
export const invoiceDue = (mill, d) => r2(invoiceWorth(mill, d) - settledOnInvoice(mill, d.id));
export const openInvoices = (mill, customerId) => (mill.dispatches ?? []).filter((d) => d.customerId === customerId).map((d) => ({ d, due: invoiceDue(mill, d) })).filter((x) => x.due > 0)
  .sort((a, b) => a.d.invoiceDate.localeCompare(b.d.invoiceDate) || a.d.invoiceNo.localeCompare(b.d.invoiceNo));
/** Settles a receipt's unapplied money against the customer's oldest open invoices; returns what stays on account. */
function apply(mill, rc) {
  let left = r2(rc.amount - rc.allocations.reduce((a, x) => a + x.amount, 0));
  for (const { d, due } of openInvoices(mill, rc.customerId)) { if (left <= 0) break; const take = r2(Math.min(left, due)); rc.allocations.push({ dispatchId: d.id, invoiceNo: d.invoiceNo, amount: take }); left = r2(left - take); }
  return left;
}

export function seedAccounts(mill) {
  mill.applyOnAccount = (customerId) => mill.receipts.filter((x) => x.customerId === customerId && !x.cancelledBy).forEach((rc) => apply(mill, rc));
  mill.receipts = []; mill.payments = []; mill.receiptSeq = 1; mill.paymentSeq = 1;
  mill.farmers = new Set(['K. Ramulu', 'B. Yadaiah', 'N. Mallesh', 'T. Krishna']);
  mill.paidOnBill = new Map(mill.bills.filter((b) => b.status === 'PAID').map((b) => [b.id, b.netPayable]));
}

export function accountsRoute({ p, m, url, body, ctx, mill, rule, need, Problem }) {
  let r;
  const settledOn = (dispatchId) => settledOnInvoice(mill, dispatchId);
  const billPaid = (id) => mill.payments.filter((x) => x.status === 'PAID').flatMap((x) => x.allocations).filter((a) => a.billId === id).reduce((a, x) => a + x.amount, 0) + (mill.paidOnBill.get(id) ?? 0);
  const billPending = (id) => mill.payments.filter((x) => x.status === 'PENDING').flatMap((x) => x.allocations).filter((a) => a.billId === id).reduce((a, x) => a + x.amount, 0);
  const bucket = (iso) => { const days = Math.floor((Date.parse(istDay()) - Date.parse(iso.slice(0, 10))) / 864e5); return { days, bucket: days <= 30 ? 'D0_30' : days <= 60 ? 'D31_60' : days <= 90 ? 'D61_90' : 'OVER_90' }; };
  const totals = (rows) => { const t = { d0to30: 0, d31to60: 0, d61to90: 0, over90: 0, total: 0 };
    for (const x of rows) { t[{ D0_30: 'd0to30', D31_60: 'd31to60', D61_90: 'd61to90', OVER_90: 'over90' }[x.bucket]] += x.due; t.total += x.due; }
    Object.keys(t).forEach((k) => (t[k] = r2(t[k]))); return t; };
  const customerName = (id) => mill.customers?.find((c) => c.id === id)?.name ?? '?';

  if (p === '/api/v1/accounts/receipts' && m === 'POST') {
    need(ctx, WORK); rule(mill.customers?.some((c) => c.id === body.customerId), 'Customer not found');
    const ref = reference(body.mode, body.reference, rule); rule(body.amount > 0, 'Amount must be positive');
    const today = istDay();
    const cashToday = mill.receipts.filter((x) => x.customerId === body.customerId && x.mode === 'CASH' && x.receivedOn === today && !x.cancelledBy).reduce((a, x) => a + x.amount, 0);
    if (body.mode === 'CASH') rule(body.amount + cashToday < 200000, 'Cash of ₹2,00,000 or more from one person in a day is not allowed (Income Tax Sec 269ST); take it by bank transfer');
    const rc = { id: randomUUID(), receiptNo: `RC-${mill.plant.code}-${String(mill.receiptSeq++).padStart(5, '0')}`, customerId: body.customerId, amount: r2(body.amount), mode: body.mode, reference: ref,
      receivedOn: today, createdBy: ctx.user, createdAt: new Date().toISOString(), allocations: [], cancelledBy: null, cancelReason: null };
    mill.receipts.push(rc); const onAccount = apply(mill, rc);
    return { id: rc.id, receiptNo: rc.receiptNo, settled: rc.allocations.map((a) => ({ invoiceNo: a.invoiceNo, amount: a.amount })), onAccount };
  }
  if ((r = p.match(/^\/api\/v1\/accounts\/receipts\/([^/]+)\/cancel$/)) && m === 'POST') {
    need(ctx, APPROVE); const rc = mill.receipts.find((x) => x.id === r[1]); if (!rc) throw new Problem(404, `Receipt ${r[1]} not found`);
    rule(!rc.cancelledBy, `Receipt ${rc.receiptNo} is already cancelled`); rule(rc.createdBy !== ctx.user, 'The person who entered a receipt cannot cancel it');
    rule((body?.reason ?? '').trim().length >= 10, 'Give the reason for cancelling (at least 10 characters)');
    Object.assign(rc, { cancelledBy: ctx.user, cancelReason: body.reason.trim() }); mill.applyOnAccount(rc.customerId);
    return { id: rc.id, receiptNo: rc.receiptNo, status: 'CANCELLED' };
  }
  if ((r = p.match(/^\/api\/v1\/accounts\/plants\/([^/]+)\/receipts$/)) && m === 'GET') {
    need(ctx, VIEW); return mill.receipts.slice().reverse().map((x) => ({ id: x.id, receiptNo: x.receiptNo, customer: customerName(x.customerId), amount: x.amount, mode: x.mode, reference: x.reference,
      receivedOn: x.receivedOn, createdBy: x.createdBy, settled: r2(x.allocations.reduce((a, y) => a + y.amount, 0)), cancelledBy: x.cancelledBy, cancelReason: x.cancelReason }));
  }
  if ((r = p.match(/^\/api\/v1\/accounts\/plants\/([^/]+)\/receivables$/)) && m === 'GET') {
    need(ctx, [...VIEW, 'SALES']);
    const invoices = (mill.dispatches ?? []).map((d) => ({ d, due: invoiceDue(mill, d) })).filter((x) => x.due > 0)
      .map(({ d, due }) => ({ dispatchId: d.id, invoiceNo: d.invoiceNo, invoiceDate: d.invoiceDate, customer: customerName(d.customerId), total: invoiceWorth(mill, d), settled: r2(invoiceWorth(mill, d) - due), due, ...bucket(d.invoiceDate) }));
    return { invoices, customers: [], total: totals(invoices) };
  }
  if ((r = p.match(/^\/api\/v1\/accounts\/plants\/([^/]+)\/payables$/)) && m === 'GET') {
    need(ctx, [...VIEW, 'PURCHASE_MANAGER']);
    const bills = mill.bills.filter((b) => b.netPayable > 0 && b.status !== 'CANCELLED').map((b) => ({ b, paid: r2(billPaid(b.id)), pending: r2(billPending(b.id)) })).filter((x) => x.b.netPayable - x.paid > 0)
      .map(({ b, paid, pending }) => ({ billId: b.id, billNo: b.billNo, billDate: b.createdAt.slice(0, 10), payee: b.party, purchaseType: b.purchaseType, netPayable: b.netPayable, paid, pending, due: r2(b.netPayable - paid), ...bucket(b.createdAt) }));
    return { bills, total: totals(bills) };
  }
  if (p === '/api/v1/accounts/payments' && m === 'POST') {
    need(ctx, WORK); rule(body.billIds?.length, 'Choose the bills being paid');
    const ref = reference(body.mode, body.reference, rule); rule(body.amount > 0, 'Amount must be positive');
    const bills = body.billIds.map((id) => { const b = mill.bills.find((x) => x.id === id); if (!b) throw new Problem(404, `Purchase bill ${id} not found at this plant`); return b; })
      .sort((a, b) => a.createdAt.localeCompare(b.createdAt) || a.billNo.localeCompare(b.billNo));
    const payee = bills[0].party; rule(bills.every((b) => b.party.toLowerCase() === payee.toLowerCase()), 'One payment pays one seller; the bills chosen are for different sellers');
    const dueAll = r2(bills.reduce((a, b) => a + b.netPayable - billPaid(b.id) - billPending(b.id), 0));
    rule(body.amount <= dueAll, `Only ${rupee(dueAll)} is due on these bills (after payments made or waiting for approval)`);
    const farmer = mill.farmers.has(payee);
    const cashToday = mill.payments.filter((x) => x.payee.toLowerCase() === payee.toLowerCase() && x.mode === 'CASH' && x.status !== 'REJECTED' && x.requestedAt.slice(0, 10) === new Date(Date.now() + 5.5 * 3600e3).toISOString().slice(0, 10)).reduce((a, x) => a + x.amount, 0);
    if (body.mode === 'CASH' && !farmer) rule(body.amount + cashToday <= 10000, `Cash above ₹10,000 a day to one payee is not allowed as an expense (Income Tax Sec 40A(3)); pay by bank transfer. If ${payee} is a farmer selling his own paddy, record him as a farmer in parties`);
    let left = r2(body.amount); const allocations = [];
    for (const b of bills) { if (left <= 0) break; const due = r2(b.netPayable - billPaid(b.id) - billPending(b.id)); if (due <= 0) continue; const take = r2(Math.min(left, due)); allocations.push({ billId: b.id, billNo: b.billNo, amount: take }); left = r2(left - take); }
    const status = body.amount > THRESHOLD ? 'PENDING' : 'PAID';
    const pay = { id: randomUUID(), paymentNo: `PY-${mill.plant.code}-${String(mill.paymentSeq++).padStart(5, '0')}`, payee, payeeKind: farmer ? 'FARMER' : 'OTHER', amount: r2(body.amount), mode: body.mode, reference: ref,
      status, requestedBy: ctx.user, requestedAt: new Date().toISOString(), decidedBy: null, decisionReason: null, paidOn: status === 'PAID' ? istDay() : null, allocations };
    mill.payments.push(pay);
    if (status === 'PAID') bills.forEach((b) => { if (billPaid(b.id) >= b.netPayable) b.status = 'PAID'; });
    return { id: pay.id, paymentNo: pay.paymentNo, status, payee, amount: pay.amount };
  }
  if ((r = p.match(/^\/api\/v1\/accounts\/payments\/([^/]+)\/decision$/)) && m === 'POST') {
    need(ctx, APPROVE); const pay = mill.payments.find((x) => x.id === r[1]); if (!pay) throw new Problem(404, `Payment ${r[1]} not found`);
    rule(pay.status === 'PENDING', `Payment ${pay.paymentNo} has already been decided`);
    rule(ctx.roles.some((x) => APPROVERS.includes(x)), 'Only the owner or mill manager can approve a payment');
    rule(pay.requestedBy !== ctx.user, 'The person who entered the payment cannot also approve it');
    if (!body.approve) rule(body.reason?.trim(), 'Give the reason for rejecting the payment');
    Object.assign(pay, { status: body.approve ? 'PAID' : 'REJECTED', decidedBy: ctx.user, decisionReason: body.reason?.trim() || null, paidOn: body.approve ? istDay() : null });
    if (body.approve) pay.allocations.forEach((a) => { const b = mill.bills.find((x) => x.id === a.billId); if (b && billPaid(b.id) >= b.netPayable) b.status = 'PAID'; });
    return { id: pay.id, paymentNo: pay.paymentNo, status: pay.status, payee: pay.payee, amount: pay.amount };
  }
  if ((r = p.match(/^\/api\/v1\/accounts\/plants\/([^/]+)\/payments$/)) && m === 'GET') {
    need(ctx, VIEW); return mill.payments.slice().reverse().map(({ allocations, ...x }) => ({ ...x, bills: allocations.map((a) => a.billNo).join(', ') }));
  }
  if ((r = p.match(/^\/api\/v1\/accounts\/plants\/([^/]+)\/day-book$/)) && m === 'GET') {
    need(ctx, VIEW); const day = url.searchParams.get('date');
    return [
      ...(mill.dispatches ?? []).filter((d) => d.invoiceDate === day).map((d) => ({ type: 'Sales', no: d.invoiceNo, party: customerName(d.customerId), amount: d.total, at: d.createdAt ?? d.invoiceDate, by: d.createdBy })),
      ...mill.bills.filter((b) => b.paddyValue > 0 && istDay(new Date(b.createdAt)) === day).map((b) => ({ type: 'Purchase', no: b.billNo, party: b.party, amount: b.netPayable, at: b.createdAt, by: null })),
      ...mill.receipts.filter((x) => x.receivedOn === day && !x.cancelledBy).map((x) => ({ type: 'Receipt', no: x.receiptNo, party: customerName(x.customerId), amount: x.amount, at: x.createdAt, by: x.createdBy })),
      ...mill.payments.filter((x) => x.status === 'PAID' && x.paidOn === day).map((x) => ({ type: 'Payment', no: x.paymentNo, party: x.payee, amount: x.amount, at: x.requestedAt, by: x.decidedBy ?? x.requestedBy })),
    ].sort((a, b) => String(a.at).localeCompare(String(b.at)));
  }
  if ((r = p.match(/^\/api\/v1\/accounts\/plants\/([^/]+)\/tally$/)) && m === 'GET') {
    need(ctx, ['OWNER', 'ACCOUNTANT', 'CA']); const from = url.searchParams.get('from'), to = url.searchParams.get('to');
    rule(from && to && from <= to, 'Choose a period: from date on or before to date');
    const v = (type, no, date, party, narration, entries) => {
      const dr = r2(entries.filter((e) => e[1]).reduce((a, e) => a + e[2], 0)), cr = r2(entries.filter((e) => !e[1]).reduce((a, e) => a + e[2], 0));
      if (dr !== cr) throw new Problem(422, `Voucher ${no} does not balance`);
      return `<TALLYMESSAGE xmlns:UDF="TallyUDF"><VOUCHER VCHTYPE="${type}" ACTION="Create"><DATE>${date.replace(/-/g, '')}</DATE><VOUCHERTYPENAME>${type}</VOUCHERTYPENAME><VOUCHERNUMBER>${esc(no)}</VOUCHERNUMBER><PARTYLEDGERNAME>${esc(party)}</PARTYLEDGERNAME><NARRATION>${esc(narration)}</NARRATION>`
        + entries.filter((e) => e[2]).map(([l, debit, a]) => `<ALLLEDGERENTRIES.LIST><LEDGERNAME>${esc(l)}</LEDGERNAME><ISDEEMEDPOSITIVE>${debit ? 'Yes' : 'No'}</ISDEEMEDPOSITIVE><AMOUNT>${(debit ? -a : a).toFixed(2)}</AMOUNT></ALLLEDGERENTRIES.LIST>`).join('') + '</VOUCHER></TALLYMESSAGE>';
    };
    const inRange = (d) => d >= from && d <= to; const out = [];
    for (const d of (mill.dispatches ?? []).filter((x) => inRange(x.invoiceDate))) out.push(v('Sales', d.invoiceNo, d.invoiceDate, customerName(d.customerId), `Vehicle ${d.vehicleNo}`,
      [[customerName(d.customerId), true, d.total], ['Sales @5%', false, d.taxable], ['Output CGST', false, d.cgst], ['Output SGST', false, d.sgst], ['Output IGST', false, d.igst]]));
    for (const b of mill.bills.filter((x) => x.paddyValue > 0 && inRange(istDay(new Date(x.createdAt))))) out.push(v('Purchase', b.billNo, istDay(new Date(b.createdAt)), b.party, 'Paddy purchase',
      [['Paddy Purchases', true, b.paddyValue], [b.party, false, b.netPayable], ['Advances to Sellers', false, b.advanceAdjusted], ['Hamali Recovered', false, r2(b.paddyValue - b.advanceAdjusted - b.netPayable)],
       ['Broker Commission', true, b.brokerCommission], ['Broker Commission Payable', false, b.brokerCommission]]));
    for (const x of mill.receipts.filter((y) => !y.cancelledBy && inRange(y.receivedOn))) out.push(v('Receipt', x.receiptNo, x.receivedOn, customerName(x.customerId), x.mode, [[x.mode === 'CASH' ? 'Cash' : 'Bank', true, x.amount], [customerName(x.customerId), false, x.amount]]));
    for (const x of mill.payments.filter((y) => y.status === 'PAID' && inRange(y.paidOn))) out.push(v('Payment', x.paymentNo, x.paidOn, x.payee, x.mode, [[x.payee, true, x.amount], [x.mode === 'CASH' ? 'Cash' : 'Bank', false, x.amount]]));
    return { __raw: `<?xml version="1.0" encoding="UTF-8"?>\n<ENVELOPE><HEADER><TALLYREQUEST>Import Data</TALLYREQUEST></HEADER><BODY><IMPORTDATA><REQUESTDESC><REPORTNAME>Vouchers</REPORTNAME><STATICVARIABLES><SVCURRENTCOMPANY>${esc(mill.name)}</SVCURRENTCOMPANY></STATICVARIABLES></REQUESTDESC><REQUESTDATA>\n${out.join('\n')}\n</REQUESTDATA></IMPORTDATA></BODY></ENVELOPE>\n`, contentType: 'application/xml' };
  }
  return undefined;
}
