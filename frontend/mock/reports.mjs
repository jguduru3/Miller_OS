// Owner's report for the mock API: alerts, the daily summary and message, gross margin per milling lot. Same shapes,
// rules and wording as the Spring API (ReportsService, Alert, DailySummary, LotMargin).
import { cmrRows } from './cmr.mjs';
import { maintTasks } from './maintenance.mjs';
import { energySummary } from './energy.mjs';

const VIEW = ['OWNER', 'MILL_MANAGER', 'PURCHASE_MANAGER', 'PRODUCTION_MANAGER', 'STORE_MANAGER', 'QC_MANAGER', 'ACCOUNTANT', 'CA', 'SALES'];
const ACCOUNTS = ['OWNER', 'MILL_MANAGER', 'ACCOUNTANT', 'CA'];
const SEV = { HIGH: 0, MEDIUM: 1, LOW: 2 };
const r2 = (n) => Math.round(n * 100) / 100;
const istDay = (d = new Date()) => new Date(new Date(d).getTime() + 5.5 * 3600e3).toISOString().slice(0, 10);
const daysAgo = (iso) => Math.floor((Date.parse(istDay()) - Date.parse(String(iso).slice(0, 10))) / 864e5);
const hoursAgo = (iso) => (Date.now() - Date.parse(iso)) / 36e5;
const rupee = (n) => '₹' + Math.round(n).toLocaleString('en-IN');
const mt = (n) => `${(Math.round((n ?? 0) * 10) / 10).toFixed(1)} MT`;

function alerts(mill) {
  const settled = (d) => (mill.receipts ?? []).filter((x) => !x.cancelledBy).flatMap((x) => x.allocations).filter((a) => a.dispatchId === d.id).reduce((a, x) => a + x.amount, 0);
  const open = (mill.dispatches ?? []).map((d) => ({ d, due: r2(d.total - settled(d)), age: daysAgo(d.invoiceDate) })).filter((x) => x.due > 0);
  const owed = (cid) => (mill.dispatches ?? []).filter((d) => d.customerId === cid).reduce((a, d) => a + d.total, 0) - (mill.receipts ?? []).filter((x) => x.customerId === cid && !x.cancelledBy).reduce((a, x) => a + x.amount, 0);
  const over = (mill.customers ?? []).filter((c) => c.creditLimitInr != null && owed(c.id) > c.creditLimitInr);
  const pay = (mill.payments ?? []).filter((p) => p.status === 'PENDING');
  const counts = (mill.counts ?? []).filter((c) => c.status === 'PENDING');
  const manual = [...mill.tokens.values()].filter((t) => t.manualPending);
  const quotes = (mill.orders ?? []).filter((o) => o.status === 'QUOTATION' && hoursAgo(o.createdAt) > 48);
  const held = [...(mill.lots?.values() ?? [])].filter((l) => mill.qcState?.(l.id) === 'HELD');
  const exceptions = [...(mill.lots?.values() ?? [])].filter((l) => l.status === 'CLOSED' && l.closeReason && hoursAgo(l.closedAt) < 24 * 7);
  const silent = (mill.devices ?? []).filter((d) => !d.revoked && (!d.lastSeenAt || hoursAgo(d.lastSeenAt) > 24));
  const qty = (item) => mill.stock.filter((s) => s.item === item).reduce((a, s) => a + s.qty_mt, 0);
  const below = (mill.minimums ?? []).filter((m) => qty(m.item) < m.minMt);
  const oldest = (xs, f) => (xs.length ? Math.max(...xs.map(f)) : 0);
  const waiting = (h) => (h >= 24 ? 'HIGH' : 'MEDIUM');
  const a = (code, severity, count, amount, page, quantityMt = null) => ({ code, severity, count, amount: amount == null ? null : r2(amount), quantityMt, page });
  return [
    a('RECEIVABLE_OVER_90', 'HIGH', open.filter((x) => x.age > 90).length, open.filter((x) => x.age > 90).reduce((s, x) => s + x.due, 0), 'accounts'),
    a('RECEIVABLE_61_90', 'MEDIUM', open.filter((x) => x.age > 60 && x.age <= 90).length, open.filter((x) => x.age > 60 && x.age <= 90).reduce((s, x) => s + x.due, 0), 'accounts'),
    a('CREDIT_OVER_LIMIT', 'MEDIUM', over.length, over.reduce((s, c) => s + owed(c.id) - c.creditLimitInr, 0), 'sales'),
    a('PAYMENTS_PENDING', waiting(oldest(pay, (p) => hoursAgo(p.requestedAt))), pay.length, pay.reduce((s, p) => s + p.amount, 0), 'accounts'),
    a('COUNTS_PENDING', waiting(oldest(counts, (c) => hoursAgo(c.countedAt))), counts.length, counts.reduce((s, c) => s + Math.abs(c.varianceValue), 0), 'stock'),
    a('MANUAL_WEIGHTS_PENDING', waiting(oldest(manual, (t) => hoursAgo(t.stageAt ?? new Date().toISOString()))), manual.length, null, 'gate'),
    a('QUOTATIONS_WAITING', 'LOW', quotes.length, quotes.reduce((s, o) => s + o.total, 0), 'sales'),
    a('QC_HOLDS', 'MEDIUM', held.length, null, 'qc'),
    a('MASS_BALANCE_EXCEPTIONS', 'MEDIUM', exceptions.length, null, 'production'),
    a('WEIGHBRIDGE_SILENT', 'MEDIUM', silent.length, null, 'weighbridges'),
    a('BELOW_MINIMUM', 'MEDIUM', below.length, null, 'stock'),
    a('CMR_AT_RISK', 'HIGH', cmrRows(mill).filter((x) => x.status === 'OPEN' && x.risk === 'HIGH').length, null, 'cmr', r2(cmrRows(mill).filter((x) => x.status === 'OPEN' && x.risk === 'HIGH').reduce((s, x) => s + x.balanceMt, 0))),
    a('STATUTORY_OVERDUE', 'HIGH', (mill.maintTasks ? maintTasks(mill) : []).filter((t) => t.statutory && t.status === 'OVERDUE').length, null, 'maintenance'),
    a('STATUTORY_DUE_SOON', 'MEDIUM', (mill.maintTasks ? maintTasks(mill) : []).filter((t) => t.statutory && t.status === 'DUE_SOON').length, null, 'maintenance'),
    a('MAINTENANCE_OVERDUE', 'MEDIUM', (mill.maintTasks ? maintTasks(mill) : []).filter((t) => !t.statutory && t.status === 'OVERDUE').length, null, 'maintenance'),
    a('MACHINES_STOPPED', 'HIGH', (mill.breakdowns ?? []).filter((b) => !b.endedAt && b.severity === 'STOPPED').length, null, 'maintenance'),
    ...(() => { if (!mill.meters) return []; const y = new Date(Date.now() + 5.5 * 3600e3 - 864e5).toISOString().slice(0, 10); const e = energySummary(mill, y, y);
      return [a('ENERGY_UNUSUAL_DAY', 'MEDIUM', e.days.filter((d) => d.flags.some((f) => f !== 'NO_READING')).length, null, 'energy'), a('ENERGY_METERS_NOT_READ', 'LOW', e.metersNotRead.length, null, 'energy')]; })(),
    a('NOTES_TO_APPROVE', 'MEDIUM', (mill.notes ?? []).filter((n) => n.status === 'REQUESTED').length, (mill.notes ?? []).filter((n) => n.status === 'REQUESTED' && n.kind === 'CREDIT').reduce((x, n) => x + n.total, 0), 'notes'),
    a('WAGE_SHEETS_TO_APPROVE', 'MEDIUM', (mill.wageSheets ?? []).filter((w) => w.status === 'DRAFT').length, (mill.wageSheets ?? []).filter((w) => w.status === 'DRAFT').reduce((x, w) => x + w.net, 0), 'labour'),
    a('CMR_RESULTS_PENDING', 'MEDIUM', (mill.cmrAcks ?? []).filter((k) => k.result === 'PENDING' && daysAgo(k.deliveredOn) > 7).length, null, 'cmr'),
  ].filter((x) => x.count > 0).sort((x, y) => SEV[x.severity] - SEV[y.severity] || (y.amount ?? 0) - (x.amount ?? 0) || y.count - x.count);
}

export function daily(mill, day) {
  const on = (iso) => iso && istDay(iso) === day;
  const tokens = [...mill.tokens.values()].filter((t) => on(t.openedAt));
  const bills = mill.bills.filter((b) => on(b.createdAt) && b.paddyValue > 0);
  const lots = [...(mill.lots?.values() ?? [])].filter((l) => l.kind === 'MILLING' && l.status === 'CLOSED' && on(l.closedAt));
  const inKg = lots.reduce((s, l) => s + (l.inputKg ?? 0), 0), headKg = lots.reduce((s, l) => s + (l.outputsKg?.HEAD_RICE ?? 0), 0);
  const riceKg = lots.reduce((s, l) => s + (l.outputsKg?.HEAD_RICE ?? 0) + (l.outputsKg?.BROKEN ?? 0), 0);
  const dsp = (mill.dispatches ?? []).filter((d) => d.invoiceDate === day);
  const rc = (mill.receipts ?? []).filter((x) => x.receivedOn === day && !x.cancelledBy);
  const py = (mill.payments ?? []).filter((x) => x.status === 'PAID' && x.paidOn === day);
  const s = { day, mill: mill.name, trucksIn: tokens.length, paddyReceivedMt: r2(bills.reduce((a, b) => a + b.payableQtl / 10, 0)), purchaseValue: r2(bills.reduce((a, b) => a + b.paddyValue, 0)),
    paddyMilledMt: inKg / 1000, riceProducedMt: riceKg / 1000, headRiceYieldPct: inKg > 0 ? r2((headKg * 100) / inKg) : null,
    dispatchedMt: dsp.reduce((a, d) => a + d.lines.reduce((b, l) => b + l.qtyMt, 0), 0), invoiced: r2(dsp.reduce((a, d) => a + d.total, 0)),
    received: r2(rc.reduce((a, x) => a + x.amount, 0)), paid: r2(py.reduce((a, x) => a + x.amount, 0)),
    cashIn: r2(rc.filter((x) => x.mode === 'CASH').reduce((a, x) => a + x.amount, 0)), cashOut: r2(py.filter((x) => x.mode === 'CASH').reduce((a, x) => a + x.amount, 0)), alerts: alerts(mill) };
  const high = s.alerts.filter((x) => x.severity === 'HIGH').length;
  const date = new Date(day + 'T00:00:00Z').toLocaleDateString('en-GB', { day: 'numeric', month: 'short', year: 'numeric', timeZone: 'UTC' });
  const text = `${s.mill} — ${date}\n`
    + `Paddy in: ${mt(s.paddyReceivedMt)} from ${s.trucksIn} ${s.trucksIn === 1 ? 'truck' : 'trucks'} (${rupee(s.purchaseValue)})\n`
    + `Milled: ${mt(s.paddyMilledMt)} · rice ${mt(s.riceProducedMt)}${s.headRiceYieldPct != null ? ` · head rice ${s.headRiceYieldPct.toFixed(1)}%` : ''}\n`
    + `Dispatched: ${mt(s.dispatchedMt)} · invoiced ${rupee(s.invoiced)}\n`
    + `Received ${rupee(s.received)} · paid ${rupee(s.paid)}\n`
    + `Cash in ${rupee(s.cashIn)} · cash out ${rupee(s.cashOut)}\n`
    + (s.alerts.length === 0 ? 'Nothing waiting for you.' : `${s.alerts.length} ${s.alerts.length === 1 ? 'item needs' : 'items need'} attention${high > 0 ? ` (${high} urgent)` : ''}.`);
  return { summary: s, text };
}

function margins(mill, from, to) {
  const price = (item) => { const ls = (mill.dispatches ?? []).filter((d) => daysAgo(d.invoiceDate) <= 90).flatMap((d) => d.lines).filter((l) => l.item === item);
    const q = ls.reduce((a, l) => a + l.qtyMt, 0); return q > 0 ? r2(ls.reduce((a, l) => a + l.qtyMt * l.ratePerQtl, 0) / q) : null; };
  const bills = mill.bills.filter((b) => b.paddyValue > 0 && daysAgo(b.createdAt) <= 90);
  const qtl = bills.reduce((a, b) => a + b.payableQtl, 0);
  const cost = qtl > 0 ? r2(bills.reduce((a, b) => a + b.paddyValue + (b.brokerCommission ?? 0), 0) / qtl) : null;
  const ITEM = { HEAD_RICE: (v) => `RICE-HEAD-${(v ?? 'UNSPECIFIED').toUpperCase()}`, BROKEN: () => 'RICE-BROKEN', REJECTION: () => 'RICE-REJECTION', BRAN: () => 'BRAN', HUSK: () => 'HUSK', OTHER: () => 'OTHER' };
  return [...(mill.lots?.values() ?? [])].filter((l) => l.kind === 'MILLING' && l.status === 'CLOSED' && istDay(l.closedAt) >= from && istDay(l.closedAt) <= to)
    .sort((a, b) => b.closedAt.localeCompare(a.closedAt)).map((l) => {
      const inputQtl = (l.inputKg ?? 0) / 100;
      const row = { lotId: l.id, lotNo: l.lotNo, variety: l.variety, closedAt: l.closedAt, custody: !!l.custody, inputQtl };
      if (l.custody) return row;
      let value = 0; const missing = [];
      for (const [f, kg] of Object.entries(l.outputsKg ?? {})) { if (!ITEM[f] || !(kg > 0)) continue; const item = ITEM[f](l.variety); const p = price(item); if (p == null) missing.push(item); else value += (kg / 100) * p; }
      const paddyCost = cost != null ? r2(inputQtl * cost) : null, complete = cost != null && missing.length === 0, margin = complete ? r2(value - paddyCost) : null;
      return { ...row, paddyCostPerQtl: cost, paddyCost, outputValue: r2(value), margin, marginPct: complete && paddyCost > 0 ? r2((margin * 100) / paddyCost) : null,
        marginPerQtlPaddy: complete ? r2(margin / inputQtl) : null, missingPrices: missing, paddyCostKnown: cost != null, complete };
    });
}

export function reportsRoute({ p, m, url, ctx, mill, rule, need }) {
  let r;
  if ((r = p.match(/^\/api\/v1\/reports\/plants\/([^/]+)\/alerts$/)) && m === 'GET') { need(ctx, VIEW); return alerts(mill); }
  if ((r = p.match(/^\/api\/v1\/reports\/plants\/([^/]+)\/daily$/)) && m === 'GET') { need(ctx, VIEW); return daily(mill, url.searchParams.get('date') || istDay()); }
  if ((r = p.match(/^\/api\/v1\/reports\/plants\/([^/]+)\/lot-margins$/)) && m === 'GET') {
    need(ctx, ACCOUNTS); const from = url.searchParams.get('from'), to = url.searchParams.get('to');
    rule(from && to && from <= to, 'Choose a period: from date on or before to date'); return margins(mill, from, to);
  }
  return undefined;
}
