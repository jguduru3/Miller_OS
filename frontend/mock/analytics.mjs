// Analytics for the mock API (same contract and rules as AnalyticsService and the domain Forecast: Holt's linear
// smoothing, an 80% range widening with distance, no forecast under 8 weeks; custody paddy not counted as stock).
const IST = 5.5 * 3600e3, DAY = 864e5;
const istDate = (iso) => new Date(Date.parse(iso) + IST).toISOString().slice(0, 10);
const monday = (d) => { const t = new Date(d + 'T00:00:00Z'); const k = (t.getUTCDay() + 6) % 7; return new Date(t - k * DAY).toISOString().slice(0, 10); };
const r1 = (v) => Math.round(v * 10) / 10;

export function holt(series, horizon, alpha, beta) {
  if (series.length < 8) return { enough: false, points: [], note: 'Not enough history: at least 8 weeks are needed for a forecast' };
  let level = series[0], trend = series[1] - series[0], sq = 0, n = 0;
  for (let i = 1; i < series.length; i++) { const p = level + trend, a = series[i]; if (i >= 2) { sq += (a - p) ** 2; n++; } const last = level;
    level = alpha * a + (1 - alpha) * (level + trend); trend = beta * (level - last) + (1 - beta) * trend; }
  const sigma = n ? Math.sqrt(sq / n) : 0;
  return { enough: true, trend: r1(trend), points: Array.from({ length: horizon }, (_, i) => { const h = i + 1, v = Math.max(0, level + h * trend), s = 1.2816 * sigma * Math.sqrt(h);
    return { step: h, value: r1(v), low: r1(Math.max(0, v - s)), high: r1(v + s) }; }), note: '' };
}

function trends(mill, weeks) {
  const thisMon = monday(istDate(new Date().toISOString()));
  const out = Array.from({ length: weeks }, (_, i) => ({ week: new Date(Date.parse(thisMon) - (weeks - 1 - i) * 7 * DAY).toISOString().slice(0, 10),
    arrivals_mt: 0, paddy_cost_per_qtl: null, milled_mt: 0, head_yield_pct: null, dispatch_value: 0, rice_price_per_qtl: null, kwh_per_mt: null, _q: 0, _v: 0, _in: 0, _head: 0, _rq: 0, _rv: 0 }));
  const at = (d) => out.find((w) => w.week === monday(d));
  for (const b of mill.bills ?? []) { if (b.status === 'CANCELLED' || !(b.payableQtl > 0)) continue; const w = at(istDate(b.createdAt)); if (w) { w._q += b.payableQtl; w._v += b.paddyValue ?? 0; } }
  for (const l of mill.lots?.values() ?? []) { if (l.kind !== 'MILLING') continue;
    const w = at(istDate(l.openedAt)); if (w) w.milled_mt += (l.inputKg ?? 0) / 1000;
    if (l.status === 'CLOSED' && l.closedAt) { const c = at(istDate(l.closedAt)); if (c) { c._in += l.inputKg ?? 0; c._head += l.outputsKg?.HEAD_RICE ?? 0; } } }
  for (const d of mill.dispatches ?? []) { const w = at(d.invoiceDate); if (!w) continue; w.dispatch_value += d.total ?? 0;
    for (const x of d.lines ?? []) if (String(x.item).startsWith('RICE')) { w._rq += x.qtyMt; w._rv += x.qtyMt * (x.ratePerQtl ?? 0); } }
  return out.map(({ _q, _v, _in, _head, _rq, _rv, ...w }) => ({ ...w, arrivals_mt: r1(_q / 10), paddy_cost_per_qtl: _q ? Math.round(_v / _q) : null, milled_mt: r1(w.milled_mt),
    head_yield_pct: _in ? r1((_head * 100) / _in) : null, dispatch_value: Math.round(w.dispatch_value), rice_price_per_qtl: _rq ? Math.round(_rv / _rq) : null }));
}

export function analyticsRoute({ p, m, url, mill }) {
  const r = p.match(/^\/api\/v1\/analytics\/plants\/[^/]+\/(trends|forecast|performance)$/);
  if (!r || m !== 'GET') return undefined;
  if (r[1] === 'trends') return trends(mill, Math.max(4, Math.min(104, Number(url.searchParams.get('weeks') ?? 26))));
  if (r[1] === 'forecast') {
    const done = trends(mill, 53).slice(0, -1); let s = 0; while (s < done.length && done[s].arrivals_mt === 0) s++;
    const series = done.slice(s).map((w) => w.arrivals_mt), f = holt(series, 4, 0.4, 0.2);
    const next = new Date(Date.parse(monday(istDate(new Date().toISOString()))) + 7 * DAY);
    const paddy = (mill.stock ?? []).filter((x) => String(x.item).startsWith('PADDY')).reduce((a, x) => a + x.qty_mt, 0);
    const since = Date.now() - 14 * DAY, milled = [...(mill.lots?.values() ?? [])].filter((l) => l.kind === 'MILLING' && Date.parse(l.openedAt) >= since).reduce((a, l) => a + (l.inputKg ?? 0), 0) / 1000;
    const daily = milled / 14;
    return { arrivals: { enough: f.enough, weeksOfHistory: series.length, trendPerWeek: f.trend ?? 0, note: f.note,
      points: f.points.map((x) => ({ week: new Date(+next + (x.step - 1) * 7 * DAY).toISOString().slice(0, 10), arrivals_mt: x.value, low: x.low, high: x.high })) },
      paddyStockMt: r1(paddy), dailyMilledMt: r1(daily), daysOfCover: daily > 0 ? r1(paddy / daily) : null };
  }
  const from = url.searchParams.get('from'), to = url.searchParams.get('to');
  const lots = [...(mill.lots?.values() ?? [])].filter((l) => l.kind === 'MILLING' && l.status === 'CLOSED' && l.closedAt && istDate(l.closedAt) >= from && istDate(l.closedAt) <= to);
  const group = (key) => { const g = new Map(); for (const l of lots) { const k = key(l), e = g.get(k) ?? { name: k, lots: 0, _in: 0, _head: 0, _h: 0 };
    e.lots++; e._in += l.inputKg ?? 0; e._head += l.outputsKg?.HEAD_RICE ?? 0; e._h += (Date.parse(l.closedAt) - Date.parse(l.openedAt)) / 3600e3; g.set(k, e); }
    return [...g.values()].sort((a, b) => a.name.localeCompare(b.name)).map((e) => ({ name: e.name, lots: e.lots, input_mt: r1(e._in / 1000), head_yield_pct: e._in ? r1((e._head * 100) / e._in) : null,
      mt_per_hour: e._h > 0 ? Math.round((e._in / 1000 / e._h) * 100) / 100 : null })); };
  const hour = (iso) => new Date(Date.parse(iso) + IST).getUTCHours();
  return { byShift: group((l) => { const h = hour(l.openedAt); return h >= 6 && h < 14 ? 'A' : h >= 14 && h < 22 ? 'B' : 'C'; }), byMachine: group((l) => l.machine || 'Not recorded') };
}
