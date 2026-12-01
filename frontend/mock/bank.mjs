// Grade-wise yield and the bank stock statement for the mock API (same contracts as ReportsService.gradeYield and
// BankStatementService, and the same rules: reversed outputs netted off; custody stock apart; items without a rate named).
import { invoiceDue } from './accounts.mjs';

const istDay = (iso) => new Date(Date.parse(iso) + 5.5 * 3600e3).toISOString().slice(0, 10);
const r2 = (n) => Math.round(n * 100) / 100;

export function gradeYield(mill, from, to) {
  const lots = [...(mill.lots?.values() ?? [])].filter((l) => l.kind === 'MILLING' && l.status === 'CLOSED' && istDay(l.closedAt) >= from && istDay(l.closedAt) <= to);
  const byV = new Map();
  for (const l of lots) {
    const v = (l.variety ?? 'UNSPECIFIED').toUpperCase(), e = byV.get(v) ?? { variety: v, lots: 0, inputKg: 0, kg: new Map() };
    e.lots++; e.inputKg += l.inputKg ?? 0;
    const reversed = new Set(l.movements.filter((x) => x.kind === 'REVERSAL').map((x) => x.reverses));
    for (const mv of l.movements.filter((x) => x.kind === 'OUTPUT' && !reversed.has(x.id))) {
      const item = mv.item ?? mv.fraction, k = `${mv.fraction}|${item}`;
      e.kg.set(k, (e.kg.get(k) ?? 0) + mv.kg);
    }
    byV.set(v, e);
  }
  const order = ['HEAD_RICE', 'BROKEN', 'REJECTION', 'BRAN', 'HUSK', 'OTHER', 'MOISTURE_LOSS'];
  return [...byV.values()].map((e) => ({ variety: e.variety, lots: e.lots, inputKg: e.inputKg,
    grades: [...e.kg.entries()].map(([k, kg]) => { const [fraction, item] = k.split('|'); const c = (mill.items ?? []).find((i) => i.code === item);
      return { item, name: c?.name ?? null, grade: c?.grade ?? null, fraction, kg, pct: r2((kg * 100) / e.inputKg) }; })
      .filter((g) => g.kg > 0).sort((a, b) => order.indexOf(a.fraction) - order.indexOf(b.fraction) || b.kg - a.kg) }));
}

export function bankStatement(mill, asOf) {
  const s = mill.settings?.bank ?? {}, val = (k, d) => Number(s[k]?.value ?? d);
  const stockMargin = val('stockMarginPct', 25), recMargin = val('receivablesMarginPct', 40), maxAge = val('receivableMaxAgeDays', 90), limit = val('sanctionedLimitInr', 0);
  const since = new Date(Date.parse(asOf) - 90 * 864e5).toISOString().slice(0, 10);
  const bills = mill.bills.filter((b) => b.paddyValue > 0 && b.createdAt.slice(0, 10) >= since && b.createdAt.slice(0, 10) <= asOf);
  const qtl = bills.reduce((a, b) => a + b.payableQtl, 0), paddyCost = qtl > 0 ? r2(bills.reduce((a, b) => a + b.paddyValue + (b.brokerCommission ?? 0), 0) / qtl) : null;
  const saleRate = (item) => { const ls = (mill.dispatches ?? []).filter((d) => d.invoiceDate >= since && d.invoiceDate <= asOf).flatMap((d) => d.lines).filter((l) => l.item === item);
    const q = ls.reduce((a, l) => a + l.qtyMt, 0); return q > 0 ? r2(ls.reduce((a, l) => a + l.qtyMt * l.ratePerQtl, 0) / q) : null; };
  const stock = [], custody = [], unpriced = []; let stockValue = 0;
  const held = new Map();
  for (const r of mill.stock ?? []) { const h = held.get(r.item) ?? { item: r.item, qty_mt: 0, bags: 0 }; h.qty_mt += r.qty_mt; h.bags += r.bags ?? 0; held.set(r.item, h); }
  for (const h of [...held.values()].filter((x) => x.qty_mt > 0.0005).sort((a, b) => a.item.localeCompare(b.item))) {
    const line = { ...h, qty_mt: Math.round(h.qty_mt * 1000) / 1000 };
    if (h.item.toUpperCase().startsWith('CUSTODY-')) { custody.push(line); continue; }
    let rate = h.item.toUpperCase().startsWith('PADDY') ? paddyCost : saleRate(h.item), basis = h.item.toUpperCase().startsWith('PADDY') ? 'purchase cost, last 90 days' : 'selling price, last 90 days';
    if (rate == null) { rate = (mill.ledger ?? []).filter((e) => e.item === h.item && e.movement === 'OPENING' && e.ratePerQtl > 0).map((e) => e.ratePerQtl)[0] ?? null; basis = 'opening rate'; }
    const value = rate == null ? null : r2(line.qty_mt * 10 * rate);
    Object.assign(line, { rate_per_qtl: rate, basis: rate == null ? null : basis, value });
    if (value == null) unpriced.push(h.item); else stockValue += value;
    stock.push(line);
  }
  const ageOk = new Date(Date.parse(asOf) - maxAge * 864e5).toISOString().slice(0, 10);
  const open = (mill.dispatches ?? []).filter((d) => d.invoiceDate <= asOf).map((d) => ({ d, due: invoiceDue(mill, d) })).filter((x) => x.due > 0.005);
  const eligible = r2(open.filter((x) => x.d.invoiceDate > ageOk).reduce((a, x) => a + x.due, 0)), older = r2(open.reduce((a, x) => a + x.due, 0) - eligible);
  const creditors = r2(mill.bills.filter((b) => b.netPayable > 0 && b.status !== 'CANCELLED' && b.status !== 'PAID' && b.createdAt.slice(0, 10) <= asOf).reduce((a, b) => a + b.netPayable - (mill.paidOnBill?.get(b.id) ?? 0), 0));
  const sAfter = r2((stockValue * (100 - stockMargin)) / 100), rAfter = r2((eligible * (100 - recMargin)) / 100);
  const computed = r2(Math.max(0, sAfter + rAfter - creditors)), lim = limit > 0 ? limit : null;
  return { asOf, stock, custody, unpriced, stockValue: r2(stockValue), receivablesEligible: eligible, receivablesOlder: older, receivableMaxAgeDays: maxAge, creditors,
    stockMarginPct: stockMargin, receivablesMarginPct: recMargin, stockAfterMargin: sAfter, receivablesAfterMargin: rAfter, computed, sanctionedLimit: lim, drawingPower: lim ? Math.min(lim, computed) : computed };
}

export function bankRoute({ p, m, url, ctx, mill, need }) {
  let r;
  if ((r = p.match(/^\/api\/v1\/reports\/plants\/([^/]+)\/grade-yield$/)) && m === 'GET') return gradeYield(mill, url.searchParams.get('from'), url.searchParams.get('to'));
  if ((r = p.match(/^\/api\/v1\/accounts\/plants\/([^/]+)\/bank-statement$/)) && m === 'GET') { need(ctx, ['OWNER', 'MILL_MANAGER', 'ACCOUNTANT', 'CA']); return bankStatement(mill, url.searchParams.get('asOf')); }
  return undefined;
}
