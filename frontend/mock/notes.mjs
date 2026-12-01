// Credit and debit notes for the mock API, same contract and rules as the Spring API (NotesService, Notes).
import { randomUUID, createHash } from 'node:crypto';
import { openInvoices } from './accounts.mjs';

const VIEW = ['OWNER', 'MILL_MANAGER', 'SALES', 'ACCOUNTANT', 'CA'];
const ASK = ['OWNER', 'MILL_MANAGER', 'SALES'];
const DECIDE = ['OWNER', 'MILL_MANAGER'];
const CREDIT_REASONS = ['RETURN', 'RATE_REDUCTION', 'QUALITY_ALLOWANCE', 'OTHER'], DEBIT_REASONS = ['RATE_INCREASE', 'OTHER'];
const r2 = (n) => Math.round(n * 100) / 100, r3 = (n) => Math.round(n * 1000) / 1000;
const istDay = () => new Date(Date.now() + 5.5 * 3600e3).toISOString().slice(0, 10);
const fyOf = (day) => { const [y, m] = day.split('-').map(Number); const s = m >= 4 ? y : y - 1; return `${String(s).slice(2)}-${String(s + 1).slice(2)}`; };
const deadline = (invoiceDate) => { const [y, m] = invoiceDate.split('-').map(Number); return `${m >= 4 ? y + 1 : y}-11-30`; };

export function seedNotes(mill) {
  mill.notes = [];
  // A quality allowance asked by sales on last month's Deccan Rice invoice (demo series), waiting for the owner.
  const d = mill.dispatches.find((x) => x.invoiceNo.startsWith('U2/') && x.invoiceNo.endsWith('00001'));
  if (!d) return;
  const l = d.lines[1], taxable = Math.round(l.qtyMt * 10 * 50 * 100) / 100, h = Math.round(taxable * l.gstPct / 2) / 100;
  mill.notes.push({ id: randomUUID(), dispatchId: d.id, customerId: d.customerId, kind: 'CREDIT', reasonCode: 'QUALITY_ALLOWANCE', reason: 'Bran moisture above contract on arrival',
    returnLocation: null, status: 'REQUESTED', noteNo: null, noteDate: null, irn: null, taxable, cgst: h, sgst: h, igst: 0, total: Math.round((taxable + 2 * h) * 100) / 100,
    requestedBy: 'rahul@demo.millos.test', requestedAt: new Date().toISOString(), decidedBy: null, decisionReason: null,
    lines: [{ lineId: 2, item: l.item, qtyMt: l.qtyMt, ratePerQtl: 50, gstPct: l.gstPct, taxable }], allocations: [] });
}

function invoiceLines(mill, d) {
  const issued = mill.notes.filter((n) => n.dispatchId === d.id && n.status === 'ISSUED');
  return d.lines.map((l, i) => {
    const lineId = i + 1, of = (n) => n.lines.filter((x) => x.lineId === lineId);
    return { lineId, item: l.item, qtyMt: l.qtyMt, ratePerQtl: l.ratePerQtl, gstPct: l.gstPct,
      creditedTaxable: r2(issued.filter((n) => n.kind === 'CREDIT').flatMap(of).reduce((a, x) => a + x.taxable, 0)),
      debitedTaxable: r2(issued.filter((n) => n.kind === 'DEBIT').flatMap(of).reduce((a, x) => a + x.taxable, 0)),
      returnedMt: r3(issued.filter((n) => n.reasonCode === 'RETURN').flatMap(of).reduce((a, x) => a + x.qtyMt, 0)) };
  });
}

function check(mill, d, kind, code, changes, rule) {
  if (kind === 'CREDIT') rule(istDay() <= deadline(d.invoiceDate), `A credit note for an invoice of ${d.invoiceDate} could be issued until ${deadline(d.invoiceDate)} (CGST Act s.34(2))`);
  rule((changes ?? []).length, 'Add at least one line to the note');
  const lines = invoiceLines(mill, d);
  return changes.map((c) => {
    const l = lines.find((x) => x.lineId === c.lineId); rule(l, `Line ${c.lineId} is not on this invoice`);
    rule(c.qtyMt > 0, `Quantity on ${l.item} must be positive`);
    rule(c.qtyMt <= l.qtyMt, `The note cannot cover more than the ${l.qtyMt} MT invoiced of ${l.item}`);
    const rate = code === 'RETURN' ? l.ratePerQtl : c.ratePerQtl; rule(rate > 0, `Give the amount per quintal on ${l.item}`);
    if (code === 'RETURN') rule(c.qtyMt + l.returnedMt <= l.qtyMt, `Only ${r3(l.qtyMt - l.returnedMt)} MT of ${l.item} is left to return`);
    const taxable = r2(c.qtyMt * 10 * rate);
    if (kind === 'CREDIT') rule(r2(taxable + l.creditedTaxable) <= r2(l.qtyMt * 10 * l.ratePerQtl + l.debitedTaxable),
      `Credits on ${l.item} would exceed what was invoiced (₹${(r2(l.qtyMt * 10 * l.ratePerQtl) + l.debitedTaxable - l.creditedTaxable).toFixed(2)} left)`);
    return { lineId: c.lineId, item: l.item, qtyMt: c.qtyMt, ratePerQtl: rate, gstPct: l.gstPct, taxable };
  });
}

export function notesRoute({ p, m, body, ctx, mill, rule, need, Problem }) {
  let r;
  const inv = (id) => { const d = mill.dispatches.find((x) => x.id === id); if (!d) throw new Problem(404, `Invoice ${id} not found`); return d; };
  const cust = (id) => mill.customers.find((c) => c.id === id);
  if ((r = p.match(/^\/api\/v1\/sales\/invoices\/([^/]+)\/for-note$/)) && m === 'GET') {
    need(ctx, VIEW); const d = inv(r[1]);
    return { dispatchId: d.id, invoiceNo: d.invoiceNo, invoiceDate: d.invoiceDate, customer: cust(d.customerId)?.name, total: d.total, creditNoteDeadline: deadline(d.invoiceDate), lines: invoiceLines(mill, d) };
  }
  if ((r = p.match(/^\/api\/v1\/sales\/plants\/([^/]+)\/notes$/)) && m === 'GET') {
    need(ctx, VIEW);
    return [...mill.notes].sort((a, b) => (b.status === 'REQUESTED') - (a.status === 'REQUESTED') || b.requestedAt.localeCompare(a.requestedAt))
      .map(({ lines, allocations, ...n }) => ({ ...n, invoiceNo: inv(n.dispatchId).invoiceNo, customer: cust(n.customerId)?.name, applied: r2(allocations.reduce((a, x) => a + x.amount, 0)) }));
  }
  if (p === '/api/v1/sales/notes' && m === 'POST') {
    need(ctx, ASK); const kind = String(body.kind ?? '').toUpperCase(), code = String(body.reasonCode ?? '').toUpperCase();
    rule(['CREDIT', 'DEBIT'].includes(kind), 'A note is a CREDIT or a DEBIT note');
    rule((kind === 'CREDIT' ? CREDIT_REASONS : DEBIT_REASONS).includes(code), kind === 'CREDIT' ? 'A credit note is for RETURN, RATE_REDUCTION, QUALITY_ALLOWANCE or OTHER' : 'A debit note is for RATE_INCREASE or OTHER');
    rule((body.reason ?? '').trim().length >= 10, 'Explain the note (at least 10 characters); it is printed on the note');
    const d = inv(body.dispatchId);
    rule(!mill.notes.some((n) => n.dispatchId === d.id && n.status === 'REQUESTED'), `A note for ${d.invoiceNo} is already waiting for approval; decide it first`);
    if (code === 'RETURN') rule(mill.locations?.some((l) => l.code === body.returnLocation && l.active !== false), 'Choose the location the returned goods go into');
    const lines = check(mill, d, kind, code, body.lines, rule);
    const inter = cust(d.customerId).stateCode !== mill.stateCode; let taxable = 0, cgst = 0, sgst = 0, igst = 0;
    for (const l of lines) { taxable += l.taxable; if (inter) igst += r2((l.taxable * l.gstPct) / 100); else { const h = r2((l.taxable * l.gstPct) / 200); cgst += h; sgst += h; } }
    const n = { id: randomUUID(), dispatchId: d.id, customerId: d.customerId, kind, reasonCode: code, reason: body.reason.trim(), returnLocation: code === 'RETURN' ? body.returnLocation : null,
      status: 'REQUESTED', noteNo: null, noteDate: null, irn: null, taxable: r2(taxable), cgst: r2(cgst), sgst: r2(sgst), igst: r2(igst), total: r2(taxable + cgst + sgst + igst),
      requestedBy: ctx.user, requestedAt: new Date().toISOString(), decidedBy: null, decisionReason: null, lines, allocations: [] };
    mill.notes.push(n); return { id: n.id, total: n.total, status: 'REQUESTED' };
  }
  if ((r = p.match(/^\/api\/v1\/sales\/notes\/([^/]+)\/decision$/)) && m === 'POST') {
    need(ctx, DECIDE); const n = mill.notes.find((x) => x.id === r[1]); if (!n) throw new Problem(404, `Note ${r[1]} not found`);
    rule(n.status === 'REQUESTED', 'This note is already decided'); rule(n.requestedBy !== ctx.user, 'A note must be approved by someone other than who asked for it');
    const d = inv(n.dispatchId);
    if (!body.approve) { rule((body.reason ?? '').trim().length >= 5, 'Give the reason for rejecting the note'); Object.assign(n, { status: 'REJECTED', decidedBy: ctx.user, decisionReason: body.reason.trim() }); return { id: n.id, status: 'REJECTED' }; }
    check(mill, d, n.kind, n.reasonCode, n.lines.map((l) => ({ lineId: l.lineId, qtyMt: l.qtyMt, ratePerQtl: l.ratePerQtl })), rule);
    const day = istDay(), fy = fyOf(day), series = `${mill.plant.code}/${fy}/${n.kind === 'CREDIT' ? 'C' : 'D'}`;
    const seq = mill.notes.filter((x) => x.noteNo?.startsWith(series)).length + 1;
    Object.assign(n, { status: 'ISSUED', noteNo: series + String(seq).padStart(5, '0'), noteDate: day, decidedBy: ctx.user,
      irn: mill.complianceMode === 'TEST' ? createHash('sha256').update(mill.gstin + `20${fy.slice(0, 2)}-${fy.slice(3)}` + (n.kind === 'CREDIT' ? 'CRN' : 'DBN') + series + seq).digest('hex') : null });
    if (n.reasonCode === 'RETURN') for (const l of n.lines) {
      let row = mill.stock.find((s) => s.location === n.returnLocation && s.item === l.item);
      if (!row) { row = { location: n.returnLocation, item: l.item, qty_mt: 0, bags: 0, last_movement_at: new Date().toISOString() }; mill.stock.push(row); }
      row.qty_mt = r3(row.qty_mt + l.qtyMt); row.last_movement_at = new Date().toISOString();
      mill.ledger?.push({ id: mill.ledger.length + 1, location: n.returnLocation, item: l.item, movement: 'RECEIPT', qtyMt: l.qtyMt, bags: null, reference: `Credit note ${n.noteNo}`, lotRef: null, transferRef: null, at: new Date().toISOString() });
    }
    if (n.kind === 'CREDIT') {
      let left = n.total;
      const open = openInvoices(mill, n.customerId).sort((a, b) => (b.d.id === d.id) - (a.d.id === d.id));
      for (const { d: x, due } of open) { if (left <= 0) break; const take = r2(Math.min(left, due)); n.allocations.push({ dispatchId: x.id, amount: take }); left = r2(left - take); }
    } else mill.applyOnAccount?.(n.customerId);
    return { id: n.id, status: 'ISSUED', noteNo: n.noteNo };
  }
  return undefined;
}
