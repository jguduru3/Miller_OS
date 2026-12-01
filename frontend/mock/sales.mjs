// Sales and dispatch for the mock API, same contract and rules as the Spring API: GST split, credit check with
// maker-checker override, real vehicle numbers, QC-released lots for rice, e-way bill above ₹50,000, GST invoice numbers.
import { createHash, randomUUID } from 'node:crypto';

const VIEW = ['OWNER', 'MILL_MANAGER', 'SALES', 'ACCOUNTANT'];
const WORK = ['OWNER', 'MILL_MANAGER', 'SALES'];
const DISPATCHERS = ['OWNER', 'MILL_MANAGER', 'SALES', 'STORE_MANAGER', 'PRODUCTION_MANAGER'];
const CANCEL = ['OWNER', 'MILL_MANAGER'];
const APPROVERS = ['OWNER', 'MILL_MANAGER'];
const r2 = (n) => Math.round(n * 100) / 100;
const r3 = (n) => Math.round(n * 1000) / 1000;
const inrWhole = (n) => '₹' + Math.round(n).toLocaleString('en-IN');
const STATE = /^([A-Z]{2})(\d{1,2})([A-Z]{0,3})(\d{1,4})$/;
const BHARAT = /^(\d{2})(BH)(\d{4})([A-Z]{1,2})$/;

export function vehicle(raw) {
  const s = String(raw ?? '').toUpperCase().replace(/[\s.-]/g, '');
  let m = s.match(BHARAT); if (m) return `${m[1]} BH ${m[3]} ${m[4]}`;
  m = s.match(STATE); if (m && Number(m[4]) > 0) return `${m[1]} ${m[2]}${m[3] ? ' ' + m[3] : ''} ${m[4]}`;
  return null;
}
const fy = (d = new Date()) => { const y = d.getMonth() >= 3 ? d.getFullYear() : d.getFullYear() - 1; return `${String(y % 100).padStart(2, '0')}-${String((y + 1) % 100).padStart(2, '0')}`; };
const hsn = (item) => { const i = item.toUpperCase().replace(/^CUSTODY-/, ''); return i.startsWith('PADDY') ? '100610' : i.startsWith('BRAN') ? '2302' : i.startsWith('HUSK') ? '1213' : '1006'; };

export function seedSales(mill) {
  mill.stateCode = '36'; mill.gstin = '36AAACD1234E1Z5';
  mill.customers = [
    { id: randomUUID(), name: 'Sri Venkateswara Traders', gstin: '36AABCS1234K1Z5', stateCode: '36', creditLimitInr: 2500000, phone: '9848022338', address: 'Hyderabad' },
    { id: randomUUID(), name: 'Gulf Star Imports', gstin: '27AABCG1234M1Z2', stateCode: '27', creditLimitInr: 1000000, phone: '9820012345', address: 'Mumbai' },
  ];
  mill.orders = []; mill.dispatches = []; mill.orderSeq = 1; mill.complianceMode = 'MANUAL';
}

export function salesRoute({ p, m, body, ctx, mill, rule, need, Problem }) {
  let r;
  // Invoiced (with debit notes) less issued credit notes; receipts are taken off where the accounts module counts them.
  const owed = (cid) => mill.dispatches.filter((d) => d.customerId === cid).reduce((a, d) => a + d.total, 0)
    + (mill.notes ?? []).filter((n) => n.customerId === cid && n.status === 'ISSUED').reduce((a, n) => a + (n.kind === 'DEBIT' ? n.total : -n.total), 0);
  const totals = (lines, pos) => {
    const inter = pos !== mill.stateCode; let taxable = 0, cgst = 0, sgst = 0, igst = 0;
    for (const l of lines) { const t = r2(l.qtyMt * 10 * l.ratePerQtl); taxable += t; if (inter) igst += r2(t * l.gstPct / 100); else { const h = r2(t * l.gstPct / 200); cgst += h; sgst += h; } }
    return { taxable: r2(taxable), cgst: r2(cgst), sgst: r2(sgst), igst: r2(igst), total: r2(taxable + cgst + sgst + igst) };
  };
  const find = (id) => { const o = mill.orders.find((x) => x.id === id); if (!o) throw new Problem(404, `Order ${id} not found`); return o; };
  const cust = (id) => { const c = mill.customers.find((x) => x.id === id); if (!c) throw new Problem(404, `Customer ${id} not found`); return c; };
  const row = (o) => ({ id: o.id, orderNo: o.orderNo, status: o.status, customer: cust(o.customerId).name, total: o.total, createdBy: o.createdBy, createdAt: o.createdAt,
    creditOverrideBy: o.creditOverrideBy, orderedMt: r3(o.lines.reduce((a, l) => a + l.qtyMt, 0)), dispatchedMt: r3(o.lines.reduce((a, l) => a + l.dispatchedMt, 0)) });

  if (p === '/api/v1/sales/customers' && m === 'GET') { need(ctx, VIEW); return mill.customers.map((c) => ({ ...c, outstanding: r2(owed(c.id)), lastInvoice: null })); }
  if (p === '/api/v1/sales/customers' && m === 'POST') {
    need(ctx, WORK); rule(body.name?.trim(), 'Customer name is required');
    const gstin = body.gstin?.trim() ? body.gstin.trim().toUpperCase() : null;
    rule(!gstin || /^\d{2}[A-Z]{5}\d{4}[A-Z][1-9A-Z]Z[0-9A-Z]$/.test(gstin), 'GSTIN must be 15 characters, for example 03AAACV1234E1Z5');
    const state = body.stateCode?.trim() || gstin?.slice(0, 2);
    rule(/^\d{2}$/.test(state ?? ''), "Give the customer's GST state code (two digits, for example 27 for Maharashtra)");
    rule(!gstin || gstin.startsWith(state), `The GSTIN belongs to state ${gstin?.slice(0, 2)}, not ${state}`);
    const c = { id: randomUUID(), name: body.name.trim(), gstin, stateCode: state, creditLimitInr: body.creditLimitInr ?? null, phone: body.phone ?? null, address: body.address ?? null };
    mill.customers.push(c); return { id: c.id, name: c.name, stateCode: state };
  }
  const confirm = (o, reason) => {
    rule(o.status === 'QUOTATION', `Order ${o.orderNo} is ${o.status}, not a quotation`);
    const c = cust(o.customerId);
    const open = mill.orders.filter((x) => x.customerId === c.id && x.status === 'CONFIRMED').reduce((a, x) => a + x.lines.reduce((b, l) => b + (l.qtyMt - l.dispatchedMt) * 10 * l.ratePerQtl * (1 + l.gstPct / 100), 0), 0);
    const owes = owed(c.id) + open; const exposure = owes + o.total;
    const within = c.creditLimitInr == null ? owes <= 0 : exposure <= c.creditLimitInr;
    if (!within) {
      const approver = ctx.roles.some((x) => APPROVERS.includes(x));
      rule(approver && reason != null, `Order ${o.orderNo} takes ${c.name} to ${inrWhole(exposure)}${c.creditLimitInr == null ? ' while they still owe money as a cash customer' : ` against a limit of ${inrWhole(c.creditLimitInr)}`}; the owner or mill manager must approve it with a reason`);
      rule(o.createdBy !== ctx.user, 'The person who took the order cannot also approve the credit');
      rule(reason.trim().length >= 10, 'Give the reason for allowing credit above the limit (at least 10 characters)');
      o.creditOverrideBy = ctx.user; o.creditOverrideReason = reason.trim();
    }
    o.status = 'CONFIRMED';
    return { id: o.id, orderNo: o.orderNo, status: 'CONFIRMED', total: o.total, creditOverride: !within };
  };
  if (p === '/api/v1/sales/orders' && m === 'POST') {
    need(ctx, WORK); rule(body.plantId === mill.plant.id, 'Unknown plant'); const c = cust(body.customerId);
    rule(Array.isArray(body.lines) && body.lines.length, 'Add at least one line');
    const lines = body.lines.map((l, i) => {
      rule(l.item?.trim(), 'Each line needs an item'); rule(l.qtyMt > 0, `Quantity must be positive on ${l.item}`); rule(l.ratePerQtl > 0, `Rate must be positive on ${l.item}`);
      const g = l.gstPct ?? 5; rule(g >= 0 && g <= 28, `GST rate on ${l.item} must be between 0 and 28%`);
      return { id: Date.now() * 10 + i, lineNo: i + 1, item: l.item.trim(), qtyMt: l.qtyMt, ratePerQtl: l.ratePerQtl, gstPct: g, dispatchedMt: 0 };
    });
    const o = { id: randomUUID(), orderNo: `SO-${mill.plant.code}-${String(mill.orderSeq++).padStart(5, '0')}`, status: 'QUOTATION', customerId: c.id, placeOfSupply: c.stateCode,
      lines, ...totals(lines, c.stateCode), createdBy: ctx.user, createdAt: new Date().toISOString(), creditOverrideBy: null, creditOverrideReason: null, cancelReason: null };
    mill.orders.push(o);
    if (body.quotation) return { id: o.id, orderNo: o.orderNo, status: 'QUOTATION', total: o.total, creditOverride: false };
    try { return confirm(o, null); } catch (e) { if (!(e instanceof Problem)) throw e; return { id: o.id, orderNo: o.orderNo, status: 'QUOTATION', total: o.total, creditOverride: false, notice: e.message }; }
  }
  if ((r = p.match(/^\/api\/v1\/sales\/orders\/([^/]+)\/confirm$/)) && m === 'POST') { need(ctx, WORK); return confirm(find(r[1]), body?.reason ?? null); }
  if ((r = p.match(/^\/api\/v1\/sales\/orders\/([^/]+)\/cancel$/)) && m === 'POST') {
    need(ctx, CANCEL); const o = find(r[1]); rule(body?.reason?.trim(), 'Give the reason for cancelling');
    rule(['QUOTATION', 'CONFIRMED'].includes(o.status), `Order ${o.orderNo} is ${o.status}`);
    rule(!mill.dispatches.some((d) => d.orderId === o.id), `Order ${o.orderNo} has dispatches; close it instead of cancelling`);
    Object.assign(o, { status: 'CANCELLED', cancelReason: body.reason.trim() }); return { id: o.id, orderNo: o.orderNo, status: 'CANCELLED', total: o.total, creditOverride: false };
  }
  if ((r = p.match(/^\/api\/v1\/sales\/plants\/([^/]+)\/orders$/)) && m === 'GET') { need(ctx, VIEW); return mill.orders.slice().reverse().map(row); }
  if ((r = p.match(/^\/api\/v1\/sales\/orders\/([^/]+)$/)) && m === 'GET') {
    need(ctx, [...VIEW, ...DISPATCHERS]); const o = find(r[1]); const c = cust(o.customerId);
    return { ...o, customer: c.name, gstin: c.gstin, dispatches: mill.dispatches.filter((d) => d.orderId === o.id).map((d) => ({ id: d.id, invoiceNo: d.invoiceNo, invoiceDate: d.invoiceDate, vehicleNo: d.vehicleNo, ewayBillNo: d.ewayBillNo, total: d.total, complianceMode: d.complianceMode })) };
  }
  if (p === '/api/v1/sales/dispatches' && m === 'POST') {
    need(ctx, DISPATCHERS); const o = find(body.orderId);
    rule(o.status === 'CONFIRMED', `Order ${o.orderNo} is ${o.status}; only a confirmed order can be dispatched`);
    const veh = vehicle(body.vehicleNo); rule(veh, `'${String(body.vehicleNo ?? '').trim()}' is not a vehicle registration number (for example PB 10 AB 4521)`);
    rule(body.lines?.length, 'Choose what is loaded on the vehicle');
    const picks = body.lines.map((d) => {
      const l = o.lines.find((x) => x.id === d.orderLineId); rule(l, `Line ${d.orderLineId} is not on order ${o.orderNo}`);
      const left = r3(l.qtyMt - l.dispatchedMt);
      rule(d.qtyMt > 0, `Dispatch quantity must be positive on ${l.item}`); rule(d.qtyMt <= left, `Only ${left} MT of ${l.item} remains on the order`);
      rule(d.location, `Choose where the ${l.item} is loaded from`);
      if (d.bags != null) { rule(d.bags > 0, `Bags on ${l.item} must be more than zero`); const kg = Math.round((d.qtyMt * 1000 / d.bags) * 10) / 10;
        rule(kg >= 10 && kg <= 100, `${d.bags} bags for ${d.qtyMt} MT of ${l.item} is ${kg} kg a bag; check the bag count (10 to 100 kg a bag)`); }
      let lot = null;
      if (d.lotId) { lot = mill.lots?.get(d.lotId); rule(lot, `Unknown lot ${d.lotId}`); }
      if (/^(CUSTODY-)?RICE-/i.test(l.item)) {
        rule(lot, `${l.item} is dispatched from a lot; choose the lot so QC release and traceability are kept`);
        const st = mill.qcState?.(lot.id) ?? 'NOT_TESTED';
        rule(['RELEASED', 'RELEASED_UNDER_CONCESSION'].includes(st), `Lot ${lot.lotNo} is not released by QC (${st}); it cannot be dispatched`);
      }
      const s = mill.stock.find((x) => x.location === d.location && x.item === l.item);
      rule(s && s.qty_mt >= d.qtyMt, `Not enough stock: ${(s?.qty_mt ?? 0).toFixed(3)} MT of ${l.item} at ${d.location}, ${Number(d.qtyMt).toFixed(3)} requested`);
      return { l, d, s, lot };
    });
    const tot = totals(picks.map(({ l, d }) => ({ ...l, qtyMt: d.qtyMt })), o.placeOfSupply);
    const year = fy(); const seq = mill.dispatches.filter((x) => x.invoiceNo.startsWith(`${mill.plant.code}/${year}/`)).length + 1;
    const invoiceNo = `${mill.plant.code}/${year}/${String(seq).padStart(5, '0')}`;
    let eway = null, irn = null; const mode = mill.complianceMode;
    rule(mode !== 'LIVE', 'Live e-way bill and e-invoice filing needs the mill\'s GSP credentials, which are not set up yet; use MANUAL mode and enter the e-way bill number from the portal');
    if (mode === 'TEST') { irn = createHash('sha256').update(mill.gstin + `20${year.slice(0, 2)}-${year.slice(3)}` + 'INV' + invoiceNo).digest('hex'); if (tot.total > 50000) eway = ('9' + irn.replace(/\D/g, '') + '00000000000').slice(0, 12); }
    else if (tot.total > 50000 || body.ewayBillNo) { const e = String(body.ewayBillNo ?? '').replace(/\s/g, ''); rule(/^\d{12}$/.test(e), 'An e-way bill number has 12 digits'); eway = e; }
    if (eway && tot.total > 50000) rule(body.distanceKm > 0, 'Give the distance in km to work out how long the e-way bill is valid');
    const validUntil = eway && body.distanceKm ? new Date(Date.now() + Math.ceil(body.distanceKm / 200) * 864e5).toISOString() : null;
    for (const { l, d, s, lot } of picks) {
      l.dispatchedMt = r3(l.dispatchedMt + d.qtyMt); s.qty_mt = r3(s.qty_mt - d.qtyMt); s.last_movement_at = new Date().toISOString();
      mill.ledger?.push({ id: mill.ledger.length + 1, location: d.location, item: l.item, movement: 'DISPATCH', qtyMt: -d.qtyMt, bags: d.bags != null ? -d.bags : null, reference: `Invoice ${invoiceNo}`, lotRef: lot?.lotNo ?? null, transferRef: null, at: new Date().toISOString() });
    }
    const done = o.lines.every((l) => l.dispatchedMt >= l.qtyMt); if (done) o.status = 'CLOSED';
    const dsp = { id: randomUUID(), orderId: o.id, customerId: o.customerId, invoiceNo, invoiceDate: new Date(Date.now() + 5.5 * 3600e3).toISOString().slice(0, 10), vehicleNo: veh, transporter: body.transporter ?? null,
      distanceKm: body.distanceKm ?? null, ewayBillNo: eway, ewayValidUntil: validUntil, irn, complianceMode: mode, ...tot, createdBy: ctx.user, createdAt: new Date().toISOString(),
      lines: picks.map(({ l, d, lot }) => ({ item: l.item, qtyMt: d.qtyMt, bags: d.bags ?? null, ratePerQtl: l.ratePerQtl, gstPct: l.gstPct, lotNo: lot?.lotNo ?? null, hsn: hsn(l.item), taxable: r2(d.qtyMt * 10 * l.ratePerQtl) })) };
    mill.dispatches.push(dsp);
    mill.applyOnAccount?.(o.customerId);
    return { id: dsp.id, invoiceNo, total: tot.total, ewayBillNo: eway, irn, complianceMode: mode, orderStatus: o.status };
  }
  if ((r = p.match(/^\/api\/v1\/sales\/plants\/([^/]+)\/dispatches$/)) && m === 'GET') {
    need(ctx, VIEW); return mill.dispatches.slice().reverse().map((d) => ({ id: d.id, invoiceNo: d.invoiceNo, invoiceDate: d.invoiceDate, customer: cust(d.customerId).name, vehicleNo: d.vehicleNo,
      ewayBillNo: d.ewayBillNo, total: d.total, complianceMode: d.complianceMode, orderNo: mill.orders.find((o) => o.id === d.orderId)?.orderNo ?? null }));  // demo GST invoices carry no order
  }
  if ((r = p.match(/^\/api\/v1\/sales\/dispatches\/([^/]+)\/invoice$/)) && m === 'GET') {
    need(ctx, VIEW); const d = mill.dispatches.find((x) => x.id === r[1]); if (!d) throw new Problem(404, `Invoice ${r[1]} not found`);
    const o = find(d.orderId), c = cust(d.customerId);
    return { ...d, orderNo: o.orderNo, placeOfSupply: o.placeOfSupply, seller: mill.name, sellerGstin: mill.gstin, sellerState: mill.stateCode, plant: mill.plant.name, buyer: c.name, buyerGstin: c.gstin, buyerState: c.stateCode, buyerAddress: c.address };
  }
  return undefined;
}
