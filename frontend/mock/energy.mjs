// Energy for the mock API, same contract and rules as the Spring API (EnergyService, EnergyRules).
import { randomUUID } from 'node:crypto';

const VIEW = ['OWNER', 'MILL_MANAGER', 'MAINTENANCE'];
const WORK = ['OWNER', 'MILL_MANAGER', 'MAINTENANCE'];
const APPROVE = ['OWNER', 'MILL_MANAGER'];
const istDay = (n = 0) => new Date(Date.now() + 5.5 * 3600e3 + n * 864e5).toISOString().slice(0, 10);
const addDays = (d, n) => new Date(Date.parse(d) + n * 864e5).toISOString().slice(0, 10);
const r1 = (n) => Math.round(n * 10) / 10, r2 = (n) => Math.round(n * 100) / 100;

export function seedEnergy(mill) {
  const meter = (code, kind, consumerNo, multiplier, openingKwh) => ({ id: randomUUID(), code, kind, consumerNo, multiplier, openingKwh, status: 'ACTIVE', replacedReason: null, readings: [] });
  const ht = meter('HT-1', 'GRID', '521-HT-0042', 200, 12500), sol = meter('SOL-1', 'SOLAR', null, 1, 0), dg = meter('DG-1', 'DG', null, 1, 0);
  mill.meters = [ht, sol, dg]; mill.energyMilled = {};
  let g = 12500, s = 0, d = 0;
  for (let i = 14; i >= 1; i--) {
    const day = istDay(-i), sunday = i === 3;
    g += sunday ? 6 : 38 + (i % 3); s += sunday ? 900 : 1500 + (i % 4) * 100;
    ht.readings.push({ date: day, register: g, litres: null }); sol.readings.push({ date: day, register: s, litres: null });
    if (i === 6) { d += 300; dg.readings.push({ date: day, register: d, litres: 95 }); }
    mill.energyMilled[day] = sunday ? 0 : 190 + (i % 5) * 4;
  }
}

const units = (m) => m.readings.map((r, i) => ({ date: r.date, kwh: r2((r.register - (i ? m.readings[i - 1].register : m.openingKwh)) * m.multiplier), litres: r.litres, kind: m.kind }));
const setting = (mill, key) => mill.settings?.energy?.[key]?.value ?? { gridRatePerKwh: 7.5, demandChargePerKvaMonth: 475, contractDemandKva: 0, dieselPricePerLitre: 92, targetKwhPerMt: 45 }[key];
const median = (xs) => { if (xs.length < 5) return null; const s = [...xs].sort((a, b) => a - b), n = s.length; return n % 2 ? s[(n - 1) / 2] : r2((s[n / 2 - 1] + s[n / 2]) / 2); };
const intensity = (kwh, mt) => (mt > 0 ? r1(kwh / mt) : null);

function flags(day, all) {
  const recent = all.filter((d) => d.date < day.date && d.date >= addDays(day.date, -14));
  const mi = median(recent.map((d) => intensity(d.kwh, d.milledMt)).filter((x) => x != null)), mk = median(recent.filter((d) => d.milledMt > 0).map((d) => d.kwh));
  const out = [], i = intensity(day.kwh, day.milledMt);
  if (i != null && mi != null && i > mi * 1.2) out.push('HIGH_INTENSITY');
  if (!(day.milledMt > 0) && mk != null && day.kwh > mk * 0.1) out.push('IDLE_CONSUMPTION');
  if (day.dieselLitres > 0 && day.dgKwh / day.dieselLitres < 2.5) out.push('DG_INEFFICIENT');
  return out;
}

export function energySummary(mill, from, to) {
  const since = addDays(from, -14), byDay = {};
  for (const m of mill.meters ?? []) for (const u of units(m)) {
    if (u.date < since || u.date > to) continue;
    const x = (byDay[u.date] ??= { grid: 0, solar: 0, dg: 0, diesel: 0 });
    if (u.kind === 'GRID') x.grid += u.kwh; else if (u.kind === 'SOLAR') x.solar += u.kwh; else { x.dg += u.kwh; x.diesel += u.litres ?? 0; }
  }
  const all = [];
  for (let d = since; d <= to; d = addDays(d, 1)) {
    const e = byDay[d], mt = mill.energyMilled?.[d] ?? 0;
    if (!e && !mt) continue;
    all.push({ date: d, gridKwh: e?.grid ?? 0, solarKwh: e?.solar ?? 0, dgKwh: e?.dg ?? 0, dieselLitres: e?.diesel ?? 0, kwh: (e?.grid ?? 0) + (e?.solar ?? 0) + (e?.dg ?? 0), milledMt: mt, has: !!e });
  }
  const days = all.filter((d) => d.date >= from).map((d) => ({ date: d.date, gridKwh: d.gridKwh, solarKwh: d.solarKwh, dgKwh: d.dgKwh, dieselLitres: d.dieselLitres, kwh: d.kwh, milledMt: d.milledMt,
    kwhPerMt: intensity(d.kwh, d.milledMt), flags: d.has ? flags(d, all) : ['NO_READING'] }));
  const sum = (k) => days.reduce((s, d) => s + d[k], 0);
  const grid = sum('gridKwh'), solar = sum('solarKwh'), dgk = sum('dgKwh'), diesel = sum('dieselLitres'), mt = sum('milledMt'), total = grid + solar + dgk;
  const nDays = Math.round((Date.parse(to) - Date.parse(from)) / 864e5) + 1;
  const gridCost = r2(grid * setting(mill, 'gridRatePerKwh')), demandCost = r2((setting(mill, 'contractDemandKva') * setting(mill, 'demandChargePerKvaMonth') * nDays) / 30);
  const dieselCost = r2(diesel * setting(mill, 'dieselPricePerLitre')), costTotal = r2(gridCost + demandCost + dieselCost);
  const unread = (mill.meters ?? []).filter((m) => m.status === 'ACTIVE' && m.kind !== 'DG' && (m.readings.at(-1)?.date ?? '1900-01-01') < istDay(-1)).map((m) => ({ code: m.code, kind: m.kind, lastReadingDate: m.readings.at(-1)?.date ?? null }));
  return { days, metersNotRead: unread, totals: { gridKwh: r2(grid), solarKwh: r2(solar), dgKwh: r2(dgk), dieselLitres: r2(diesel), kwh: r2(total), milledMt: mt, kwhPerMt: intensity(total, mt),
    targetKwhPerMt: setting(mill, 'targetKwhPerMt'), solarSharePct: total > 0 ? r1((solar * 100) / total) : null,
    cost: { gridCost, demandCost, dieselCost, total: costTotal, perMt: mt > 0 ? r2(costTotal / mt) : null } } };
}

export function energyRoute({ p, m, url, body, ctx, mill, rule, need, Problem }) {
  let r;
  const meter = (id) => { const x = (mill.meters ?? []).find((y) => y.id === id); if (!x) throw new Problem(404, `Meter ${id} not found`); return x; };
  const add = (b) => {
    const code = String(b.code ?? '').trim().toUpperCase().replace(/\s+/g, '-'); rule(/^[A-Z0-9][A-Z0-9-]{0,23}$/.test(code), 'Meter code: letters, digits and dashes, for example HT-1');
    const kind = String(b.kind ?? '').toUpperCase(); rule(['GRID', 'SOLAR', 'DG'].includes(kind), 'A meter is GRID, SOLAR or DG (diesel generator)');
    const mf = b.multiplier ?? 1; rule(mf > 0 && mf <= 10000, 'The multiplying factor must be between 0 and 10,000 (1 for a direct meter)');
    rule(!mill.meters.some((x) => x.code === code), `Meter ${code} already exists`);
    const x = { id: randomUUID(), code, kind, consumerNo: b.consumerNo?.trim() || null, multiplier: mf, openingKwh: b.openingKwh ?? 0, status: 'ACTIVE', replacedReason: null, readings: [] };
    mill.meters.push(x); return { id: x.id, code };
  };
  if ((r = p.match(/^\/api\/v1\/energy\/plants\/([^/]+)\/meters$/)) && m === 'GET') {
    need(ctx, VIEW);
    return mill.meters.map((x) => ({ id: x.id, code: x.code, kind: x.kind, consumerNo: x.consumerNo, multiplier: x.multiplier, openingKwh: x.openingKwh, status: x.status, replacedReason: x.replacedReason,
      lastReadingDate: x.readings.at(-1)?.date ?? null, lastRegisterKwh: x.readings.at(-1)?.register ?? null })).sort((a, b) => a.status.localeCompare(b.status) || a.kind.localeCompare(b.kind) || a.code.localeCompare(b.code));
  }
  if (p === '/api/v1/energy/meters' && m === 'POST') { need(ctx, APPROVE); return add(body); }
  if ((r = p.match(/^\/api\/v1\/energy\/meters\/([^/]+)\/replace$/)) && m === 'POST') {
    need(ctx, APPROVE); const x = meter(r[1]); rule(x.status === 'ACTIVE', `Meter ${x.code} was already replaced`);
    rule((body.reason ?? '').trim().length >= 10, 'Give the reason for replacing the meter (at least 10 characters)');
    Object.assign(x, { status: 'REPLACED', replacedReason: body.reason.trim() });
    return add({ code: body.newCode, kind: x.kind, consumerNo: x.consumerNo, multiplier: body.multiplier, openingKwh: body.openingKwh });
  }
  if ((r = p.match(/^\/api\/v1\/energy\/meters\/([^/]+)\/readings$/)) && m === 'POST') {
    need(ctx, WORK); const x = meter(r[1]); rule(x.status === 'ACTIVE', `Meter ${x.code} was replaced; read the new meter`);
    const date = body.readingDate || istDay(), reg = Number(body.registerKwh), last = x.readings.at(-1), lastReg = last?.register ?? x.openingKwh;
    rule(date <= istDay(), 'A reading cannot be dated in the future'); rule(reg >= 0, 'Give the meter register (kWh), zero or more');
    rule(!last || date > last.date, `This meter already has a reading for ${last?.date}; readings go in date order, one a day`);
    rule(reg >= lastReg, `The meter cannot go back: last ${lastReg} kWh, now ${reg} kWh. If the meter was replaced, register the new meter`);
    rule(body.dieselLitres == null || x.kind === 'DG', 'Diesel is recorded only for a generator');
    x.readings.push({ date, register: reg, litres: body.dieselLitres ?? null });
    return { meterId: x.id, readingDate: date, kwh: r2((reg - lastReg) * x.multiplier) };
  }
  if ((r = p.match(/^\/api\/v1\/energy\/plants\/([^/]+)\/summary$/)) && m === 'GET') {
    need(ctx, VIEW); const from = url.searchParams.get('from'), to = url.searchParams.get('to'); rule(from && to && from <= to, 'Choose a period: from date on or before to date');
    return energySummary(mill, from, to);
  }
  return undefined;
}
