// GST returns for the mock API, same contract and rules as the Spring API (GstReturnsService, GstReturns).
import { randomUUID } from 'node:crypto';

const VIEW = ['OWNER', 'MILL_MANAGER', 'ACCOUNTANT', 'CA'];
const WORK = ['OWNER', 'ACCOUNTANT'];
const B2CL_LIMIT = 100000;
const GSTIN = /^(\d{2})[A-Z]{5}\d{4}[A-Z][1-9A-Z]Z[0-9A-Z]$/;
const r2 = (n) => Math.round(n * 100) / 100;
const HSN = (item) => { const i = item.toUpperCase().replace(/^CUSTODY-/, ''); return i.startsWith('PADDY') ? '100610' : i.startsWith('BRAN') ? '2302' : i.startsWith('HUSK') ? '1213' : '1006'; };
const DESC = { 100610: 'Paddy (rice in the husk)', 2302: 'Rice bran', 1213: 'Rice husk', 1006: 'Rice' };
const istMonth = (n = 0) => { const d = new Date(Date.now() + 5.5 * 3600e3); d.setUTCDate(1); d.setUTCMonth(d.getUTCMonth() + n); return d.toISOString().slice(0, 7); };

export function seedGst(mill) {
  // A separate demo series (U2/) and its own buyers, so the sales and accounts flows keep their own numbers and balances.
  const last = istMonth(-1), fy = (() => { const [y, m] = last.split('-').map(Number); const s = m >= 4 ? y : y - 1; return `${String(s).slice(2)}-${String(s + 1).slice(2)}`; })();
  const buyers = [
    { id: randomUUID(), name: 'Deccan Rice Company', gstin: '36AAECD4321K1Z9', stateCode: '36', creditLimitInr: null, phone: null, address: 'Secunderabad' },
    { id: randomUUID(), name: 'Konkan Foods', gstin: '27AAFCK5678L1Z3', stateCode: '27', creditLimitInr: null, phone: null, address: 'Pune' },
    { id: randomUUID(), name: 'Walk-in buyer (Bengaluru)', gstin: null, stateCode: '29', creditLimitInr: null, phone: null, address: 'Bengaluru' },
    { id: randomUUID(), name: 'Lakshmi Kirana', gstin: null, stateCode: '36', creditLimitInr: null, phone: null, address: 'Miryalguda' },
  ];
  mill.customers.push(...buyers);
  const mk = (n, day, b, lines) => {
    const inter = b.stateCode !== mill.stateCode; let taxable = 0, cgst = 0, sgst = 0, igst = 0;
    for (const l of lines) { const t = r2(l.qtyMt * 10 * l.ratePerQtl); taxable += t; if (inter) igst += r2((t * l.gstPct) / 100); else { const h = r2((t * l.gstPct) / 200); cgst += h; sgst += h; } }
    mill.dispatches.push({ id: randomUUID(), orderId: null, customerId: b.id, invoiceNo: `U2/${fy}/${String(n).padStart(5, '0')}`, invoiceDate: `${last}-${String(day).padStart(2, '0')}`,
      vehicleNo: 'TS 05 UB 4521', complianceMode: 'MANUAL', taxable: r2(taxable), cgst: r2(cgst), sgst: r2(sgst), igst: r2(igst), total: r2(taxable + cgst + sgst + igst),
      lines: lines.map((l) => ({ ...l, hsn: HSN(l.item), taxable: r2(l.qtyMt * 10 * l.ratePerQtl) })), createdBy: 'sales', createdAt: `${last}-${String(day).padStart(2, '0')}T10:00:00Z`, gstDemo: true });
  };
  mk(1, 3, buyers[0], [{ item: 'RICE-HEAD-1121', qtyMt: 10, ratePerQtl: 4200, gstPct: 5 }, { item: 'BRAN', qtyMt: 2, ratePerQtl: 1800, gstPct: 5 }]);
  mk(2, 8, buyers[1], [{ item: 'RICE-HEAD-1121', qtyMt: 20, ratePerQtl: 4000, gstPct: 5 }]);
  mk(3, 12, buyers[2], [{ item: 'RICE-HEAD-1121', qtyMt: 3, ratePerQtl: 4200, gstPct: 5 }]);
  mk(4, 18, buyers[3], [{ item: 'RICE-BROKEN', qtyMt: 2, ratePerQtl: 2600, gstPct: 5 }]);
  mk(5, 24, buyers[3], [{ item: 'RICE-HEAD-SONA', qtyMt: 5, ratePerQtl: 3800, gstPct: 0 }]);  // loose rice, exempt; a variety no demo lot makes, so lot margins are unaffected
  mill.gstFilings = [];
}

function report(mill, period) {
  const cust = (id) => mill.customers.find((c) => c.id === id);
  const invs = mill.dispatches.filter((d) => d.invoiceDate.slice(0, 7) === period).sort((a, b) => a.invoiceNo.localeCompare(b.invoiceNo));
  const b2b = [], b2cl = [], b2cs = {}, exempt = {}, hsn = {}, checks = []; const s3 = { taxable: 0, igst: 0, cgst: 0, sgst: 0, exempt: 0, interStateUnregisteredByState: {} };
  for (const d of invs) {
    const c = cust(d.customerId), pos = c.stateCode, inter = pos !== mill.stateCode, ctin = c.gstin || null, reg = !!ctin;
    if (reg && !GSTIN.test(ctin)) checks.push({ level: 'ERROR', invoiceNo: d.invoiceNo, message: `Buyer GSTIN ${ctin} is not a valid GSTIN` });
    const byRate = {};
    for (const l of d.lines) {
      const t = r2(l.qtyMt * 10 * l.ratePerQtl), ig = inter ? r2((t * l.gstPct) / 100) : 0, h = inter ? 0 : r2((t * l.gstPct) / 200);
      const a = (byRate[l.gstPct] ??= [0, 0, 0, 0]); a[0] += t; a[1] += ig; a[2] += h; a[3] += h;
      const k = `${reg ? 'B2B' : 'B2C'}|${HSN(l.item)}|${l.gstPct}`, x = (hsn[k] ??= { b2b: reg, hsn: HSN(l.item), description: DESC[HSN(l.item)], rate: l.gstPct, qtyMt: 0, value: 0, taxable: 0, igst: 0, cgst: 0, sgst: 0 });
      x.qtyMt += l.qtyMt; x.taxable = r2(x.taxable + t); x.igst = r2(x.igst + ig); x.cgst = r2(x.cgst + h); x.sgst = r2(x.sgst + h); x.value = r2(x.value + t + ig + 2 * h);
    }
    const rows = [];
    for (const [rt, a] of Object.entries(byRate)) {
      if (Number(rt) === 0) { const k = (inter ? 'INTER' : 'INTRA') + (reg ? 'B2B' : 'B2C'); exempt[k] = r2((exempt[k] ?? 0) + a[0]); s3.exempt = r2(s3.exempt + a[0]); continue; }
      rows.push({ rate: Number(rt), taxable: r2(a[0]), igst: r2(a[1]), cgst: r2(a[2]), sgst: r2(a[3]) });
      s3.taxable = r2(s3.taxable + a[0]); s3.igst = r2(s3.igst + a[1]); s3.cgst = r2(s3.cgst + a[2]); s3.sgst = r2(s3.sgst + a[3]);
      if (!reg && inter) { const u = (s3.interStateUnregisteredByState[pos] ??= [0, 0]); u[0] = r2(u[0] + a[0]); u[1] = r2(u[1] + a[1]); }
    }
    if (!rows.length) continue;
    const row = { invoiceNo: d.invoiceNo, date: d.invoiceDate, customerName: c.name, customerGstin: ctin, placeOfSupply: pos, value: d.total, rows };
    if (reg) b2b.push(row); else if (inter && d.total > B2CL_LIMIT) b2cl.push(row);
    else for (const r of rows) { const k = `${inter ? 'INTER' : 'INTRA'}|${pos}|${r.rate}`, x = (b2cs[k] ??= { supplyType: inter ? 'INTER' : 'INTRA', placeOfSupply: pos, rate: r.rate, taxable: 0, igst: 0, cgst: 0, sgst: 0 });
      x.taxable = r2(x.taxable + r.taxable); x.igst = r2(x.igst + r.igst); x.cgst = r2(x.cgst + r.cgst); x.sgst = r2(x.sgst + r.sgst); }
  }
  // Credit and debit notes of the month: CDNR (registered), CDNUR (unregistered on a B2CL invoice), else netted into B2CS.
  const cdnr = [], cdnur = [];
  const notes = (mill.notes ?? []).filter((n) => n.status === 'ISSUED' && n.noteDate.slice(0, 7) === period).sort((a, b) => a.noteNo.localeCompare(b.noteNo));
  for (const n of notes) {
    const d = mill.dispatches.find((x) => x.id === n.dispatchId), c = cust(n.customerId), pos = c.stateCode, inter = pos !== mill.stateCode, reg = !!c.gstin, sg = n.kind === 'CREDIT' ? -1 : 1;
    const byRate = {};
    for (const l of n.lines) {
      const ig = inter ? r2((l.taxable * l.gstPct) / 100) : 0, h = inter ? 0 : r2((l.taxable * l.gstPct) / 200);
      const a = (byRate[l.gstPct] ??= [0, 0, 0, 0]); a[0] += l.taxable; a[1] += ig; a[2] += h; a[3] += h;
      const k = `${reg ? 'B2B' : 'B2C'}|${HSN(l.item)}|${l.gstPct}`, x = (hsn[k] ??= { b2b: reg, hsn: HSN(l.item), description: DESC[HSN(l.item)], rate: l.gstPct, qtyMt: 0, value: 0, taxable: 0, igst: 0, cgst: 0, sgst: 0 });
      if (n.reasonCode === 'RETURN') x.qtyMt = Math.round((x.qtyMt + sg * l.qtyMt) * 1000) / 1000;
      x.taxable = r2(x.taxable + sg * l.taxable); x.igst = r2(x.igst + sg * ig); x.cgst = r2(x.cgst + sg * h); x.sgst = r2(x.sgst + sg * h); x.value = r2(x.value + sg * (l.taxable + ig + 2 * h));
    }
    const rows = [];
    for (const [rt, a] of Object.entries(byRate)) {
      if (Number(rt) === 0) { const k = (inter ? 'INTER' : 'INTRA') + (reg ? 'B2B' : 'B2C'); exempt[k] = r2((exempt[k] ?? 0) + sg * a[0]); s3.exempt = r2(s3.exempt + sg * a[0]); continue; }
      rows.push({ rate: Number(rt), taxable: r2(a[0]), igst: r2(a[1]), cgst: r2(a[2]), sgst: r2(a[3]) });
      s3.taxable = r2(s3.taxable + sg * a[0]); s3.igst = r2(s3.igst + sg * a[1]); s3.cgst = r2(s3.cgst + sg * a[2]); s3.sgst = r2(s3.sgst + sg * a[3]);
      if (!reg && inter) { const u = (s3.interStateUnregisteredByState[pos] ??= [0, 0]); u[0] = r2(u[0] + sg * a[0]); u[1] = r2(u[1] + sg * a[1]); }
    }
    if (!rows.length) continue;
    const row = { noteNo: n.noteNo, kind: n.kind === 'CREDIT' ? 'C' : 'D', date: n.noteDate, customerName: c.name, customerGstin: c.gstin || null, placeOfSupply: pos, originalInvoiceNo: d.invoiceNo, originalDate: d.invoiceDate, value: n.total, rows };
    if (reg) cdnr.push(row); else if (inter && d.total > B2CL_LIMIT) cdnur.push(row);
    else for (const r of rows) { const k = `${inter ? 'INTER' : 'INTRA'}|${pos}|${r.rate}`, x = (b2cs[k] ??= { supplyType: inter ? 'INTER' : 'INTRA', placeOfSupply: pos, rate: r.rate, taxable: 0, igst: 0, cgst: 0, sgst: 0 });
      x.taxable = r2(x.taxable + sg * r.taxable); x.igst = r2(x.igst + sg * r.igst); x.cgst = r2(x.cgst + sg * r.cgst); x.sgst = r2(x.sgst + sg * r.sgst); }
  }
  const series = {};
  const kindOf = {};
  for (const [no, kind] of [...invs.map((d) => [d.invoiceNo, 'INVOICE']), ...notes.map((n) => [n.noteNo, n.kind])]) { const m = no.match(/^(.*?)(\d+)$/); if (m) { (series[m[1]] ??= []).push([Number(m[2]), m[2].length]); kindOf[m[1]] = kind; } }
  const documents = Object.entries(series).map(([p, ns]) => { const n = ns.map((x) => x[0]).sort((a, b) => a - b), w = ns[0][1], f = (x) => p + String(x).padStart(w, '0');
    const missing = n[n.length - 1] - n[0] + 1 - new Set(n).size; if (missing > 0) checks.push({ level: 'WARNING', invoiceNo: `${f(n[0])} to ${f(n[n.length - 1])}`, message: `${missing} ${missing === 1 ? 'number is' : 'numbers are'} missing in this series; report them as cancelled or explain` });
    return { kind: kindOf[p], prefix: p, from: f(n[0]), to: f(n[n.length - 1]), issued: new Set(n).size, missingNumbers: missing }; });
  return { period, gstin: mill.gstin, b2b, b2cl, b2cs: Object.values(b2cs), exempt: Object.entries(exempt).map(([supplyType, value]) => ({ supplyType, value })),
    hsn: Object.values(hsn), documents, gstr3b: s3, checks, invoices: invs.length, cdnr, cdnur, notes: notes.length };
}

export function gstRoute({ p, m, url, body, ctx, mill, rule, need }) {
  if (p === '/api/v1/gst/returns' && m === 'GET') {
    need(ctx, VIEW); const period = url.searchParams.get('period'); rule(/^\d{4}-(0[1-9]|1[0-2])$/.test(period ?? ''), 'Period is a month, for example 2026-11');
    return { report: report(mill, period), filings: mill.gstFilings.filter((f) => f.period === period) };
  }
  if (p === '/api/v1/gst/returns/portal-json' && m === 'GET') {
    need(ctx, VIEW); const r = report(mill, url.searchParams.get('period')); const [y, mo] = r.period.split('-');
    const inv = (i, b2b) => ({ inum: i.invoiceNo, idt: i.date.split('-').reverse().join('-'), val: i.value, pos: i.placeOfSupply, ...(b2b ? { rchrg: 'N', inv_typ: 'R' } : {}),
      itms: i.rows.map((x, n) => ({ num: n + 1, itm_det: { rt: x.rate, txval: x.taxable, iamt: x.igst, ...(b2b ? { camt: x.cgst, samt: x.sgst } : {}), csamt: 0 } })) });
    const group = (rows, key, b2b) => Object.values(rows.reduce((a, i) => { (a[i[key]] ??= { [key === 'customerGstin' ? 'ctin' : 'pos']: i[key], inv: [] }).inv.push(inv(i, b2b)); return a; }, {}));
    return { gstin: r.gstin, fp: `${mo}${y}`, b2b: group(r.b2b, 'customerGstin', true), b2cl: group(r.b2cl, 'placeOfSupply', false),
      cdnr: Object.values(r.cdnr.reduce((a, n) => { (a[n.customerGstin] ??= { ctin: n.customerGstin, nt: [] }).nt.push({ ntty: n.kind, nt_num: n.noteNo, nt_dt: n.date.split('-').reverse().join('-'), val: n.value, pos: n.placeOfSupply, rchrg: 'N', inv_typ: 'R',
        itms: n.rows.map((x, i) => ({ num: i + 1, itm_det: { rt: x.rate, txval: x.taxable, iamt: x.igst, camt: x.cgst, samt: x.sgst, csamt: 0 } })) }); return a; }, {})),
      cdnur: r.cdnur.map((n) => ({ typ: 'B2CL', ntty: n.kind, nt_num: n.noteNo, nt_dt: n.date.split('-').reverse().join('-'), val: n.value, pos: n.placeOfSupply,
        itms: n.rows.map((x, i) => ({ num: i + 1, itm_det: { rt: x.rate, txval: x.taxable, iamt: x.igst, csamt: 0 } })) })),
      b2cs: r.b2cs.map((c) => ({ sply_ty: c.supplyType, pos: c.placeOfSupply, typ: 'OE', rt: c.rate, txval: c.taxable, iamt: c.igst, camt: c.cgst, samt: c.sgst, csamt: 0 })),
      nil: { inv: r.exempt.map((e) => ({ sply_ty: e.supplyType, expt_amt: e.value, nil_amt: 0, ngsup_amt: 0 })) },
      hsn: { hsn_b2b: r.hsn.filter((h) => h.b2b).map((h, n) => ({ num: n + 1, hsn_sc: h.hsn, desc: h.description, uqc: 'MTS', qty: h.qtyMt, rt: h.rate, txval: h.taxable, iamt: h.igst, camt: h.cgst, samt: h.sgst, csamt: 0 })),
        hsn_b2c: r.hsn.filter((h) => !h.b2b).map((h, n) => ({ num: n + 1, hsn_sc: h.hsn, desc: h.description, uqc: 'MTS', qty: h.qtyMt, rt: h.rate, txval: h.taxable, iamt: h.igst, camt: h.cgst, samt: h.sgst, csamt: 0 })) },
      doc_issue: { doc_det: [['INVOICE', 1], ['DEBIT', 4], ['CREDIT', 5]].map(([k, num]) => ({ doc_num: num, docs: r.documents.filter((d) => d.kind === k).map((d, n) => ({ num: n + 1, from: d.from, to: d.to,
        totnum: d.issued + d.missingNumbers, cancel: d.missingNumbers, net_issue: d.issued })) })).filter((x) => x.docs.length) } };
  }
  if (p === '/api/v1/gst/filings' && m === 'POST') {
    need(ctx, WORK); const period = body.period, type = String(body.returnType ?? '').toUpperCase(), arn = String(body.arn ?? '').trim().toUpperCase();
    rule(['GSTR1', 'GSTR3B'].includes(type), 'Return is GSTR1 or GSTR3B'); rule(period && period < istMonth(0), 'A return is filed after its month ends');
    rule(/^[A-Z0-9]{15}$/.test(arn), 'Give the ARN from the GST portal (15 letters and digits)');
    rule(!mill.gstFilings.some((f) => f.period === period && f.returnType === type), `${type} for ${period} is already recorded as filed`);
    const r = report(mill, period), errors = r.checks.filter((c) => c.level === 'ERROR').length;
    rule(type !== 'GSTR1' || !errors, `${errors} ${errors === 1 ? 'error needs' : 'errors need'} correcting before GSTR-1 for ${period} is filed`);
    mill.gstFilings.push({ period, returnType: type, arn, filedOn: body.filedOn || new Date(Date.now() + 5.5 * 3600e3).toISOString().slice(0, 10), filedBy: ctx.user, invoices: r.invoices, taxable: r.gstr3b.taxable,
      tax: r2(r.gstr3b.igst + r.gstr3b.cgst + r.gstr3b.sgst) });
    return { period, returnType: type, arn };
  }
  return undefined;
}
