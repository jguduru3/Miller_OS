// Labour for the mock API, same contract and rules as the Spring API (LabourService, LabourRules).
import { randomUUID } from 'node:crypto';

const VIEW = ['OWNER', 'MILL_MANAGER', 'STORE_MANAGER', 'ACCOUNTANT'];
const WORK = ['OWNER', 'MILL_MANAGER', 'STORE_MANAGER', 'ACCOUNTANT'];
const APPROVE = ['OWNER', 'MILL_MANAGER'];
const istDay = (n = 0) => new Date(Date.now() + 5.5 * 3600e3 + n * 864e5).toISOString().slice(0, 10);
const addDays = (d, n) => new Date(Date.parse(d) + n * 864e5).toISOString().slice(0, 10);
const r2 = (n) => Math.round(n * 100) / 100;
const W = { P: 1, H: 0.5, A: 0 };

export function seedLabour(mill) {
  const g = { id: randomUUID(), name: 'Mallesh gang', active: true };
  const mk = (code, name, kind, dailyRate, gangId = null, leader = false, uan = null) => ({ id: randomUUID(), code, name, kind, dailyRate, gangId, leader, uan, esiNo: null, mobile: null, active: true });
  mill.gangs = [g];
  mill.workers = [mk('W-1', 'Mallesh', 'HAMALI', null, g.id, true), mk('W-2', 'Raju', 'HAMALI', null, g.id), mk('W-3', 'Venkat', 'HAMALI', null, g.id),
    mk('W-4', 'Ramulu', 'CASUAL', 500), mk('W-5', 'Sita', 'PERMANENT', 600, null, false, '100200300400')];
  mill.attendance = {}; mill.pieceWork = []; mill.advances = []; mill.wageSheets = []; mill.gateBags = {};
  for (let i = 13; i >= 1; i--) {
    const d = istDay(-i);
    mill.attendance[d] = Object.fromEntries(mill.workers.map((w, k) => [w.id, i % 7 === 0 ? 'A' : k === 2 && i % 3 === 0 ? 'H' : 'P']));
    mill.gateBags[d] = i % 7 === 0 ? 0 : 760;
    if (i % 7 !== 0) mill.pieceWork.push({ id: randomUUID(), gangId: g.id, date: d, activity: 'UNLOAD', bags: 700, ratePerBag: 4, amount: 2800, recordedBags: 760, overrideReason: null, recordedBy: 'store' });
  }
  mill.advances.push({ workerId: mill.workers[3].id, amount: 500, mode: 'CASH', reason: 'Medical', givenOn: istDay(-10) });
  const prev = prepare(mill, istDay(-13), istDay(-7), 'lakshmi@demo.millos.test');
  mill.wageSheets.push(prev);
}

function setting(mill, key) {
  const def = { minimumWagePerDay: 0, pfApplies: false, pfEmployeePct: 12, pfEmployerPct: 12, pfWageCeilingMonthly: 15000, esiApplies: false, esiEmployeePct: 0.75, esiEmployerPct: 3.25, esiWageLimitMonthly: 21000 };
  const v = mill.settings?.labour?.[key]?.value; return v ?? def[key];
}

function shares(amount, weights) {
  const total = Object.values(weights).reduce((a, b) => a + b, 0); if (!total) return null;
  const out = {}; let given = 0;
  for (const [k, w] of Object.entries(weights)) { out[k] = Math.floor((amount * w * 100) / total) / 100; given += out[k]; }
  const first = Object.entries(weights).find(([, w]) => w > 0)[0]; out[first] = r2(out[first] + amount - given); return out;
}

function line(mill, days, rate, piece, periodDays, adv) {
  const notes = [], time = r2((rate ?? 0) * days), gross = r2(time + piece), scale = periodDays / 30;
  let pfE = 0, pfR = 0, esiE = 0, esiR = 0;
  if (setting(mill, 'pfApplies') && gross > 0) { const base = Math.min(gross, r2(setting(mill, 'pfWageCeilingMonthly') * scale));
    pfE = Math.round((base * setting(mill, 'pfEmployeePct')) / 100); pfR = Math.round((base * setting(mill, 'pfEmployerPct')) / 100); if (base < gross) notes.push('PF on wages up to the ceiling only'); }
  if (setting(mill, 'esiApplies') && gross > 0) { if (gross / scale <= setting(mill, 'esiWageLimitMonthly')) { esiE = Math.ceil((gross * setting(mill, 'esiEmployeePct')) / 100); esiR = Math.ceil((gross * setting(mill, 'esiEmployerPct')) / 100); } else notes.push('Above the ESI wage limit'); }
  const after = gross - pfE - esiE, rec = adv ? r2(Math.min(adv, Math.max(0, after))) : 0;
  if (adv && rec < adv) notes.push('Advance partly recovered; the rest carries over');
  const min = setting(mill, 'minimumWagePerDay'), below = min > 0 && days > 0 && gross / days < min;
  if (below) notes.push('Pay per day below the minimum wage set for the mill');
  return { days, timeWages: time, pieceWages: r2(piece), gross, pfEmployee: pfE, pfEmployer: pfR, esiEmployee: esiE, esiEmployer: esiR, advanceRecovered: rec, net: r2(after - rec), belowMinimum: below, notes: JSON.stringify(notes) };
}

const outstanding = (mill, wid) => r2(mill.advances.filter((a) => a.workerId === wid).reduce((s, a) => s + a.amount, 0)
  - mill.wageSheets.filter((s) => s.status !== 'DRAFT').flatMap((s) => s.lines).filter((l) => l.workerId === wid).reduce((s, l) => s + l.advanceRecovered, 0));
const locked = (mill, d) => mill.wageSheets.some((s) => s.status !== 'DRAFT' && d >= s.fromDate && d <= s.toDate);

function prepare(mill, from, to, who) {
  const periodDays = Math.round((Date.parse(to) - Date.parse(from)) / 864e5) + 1, days = {}, piece = {};
  for (let d = from; d <= to; d = addDays(d, 1)) for (const [wid, st] of Object.entries(mill.attendance[d] ?? {})) days[wid] = (days[wid] ?? 0) + W[st];
  for (const p of mill.pieceWork.filter((x) => x.date >= from && x.date <= to)) {
    const members = mill.workers.filter((w) => w.gangId === p.gangId).sort((a, b) => Number(b.leader) - Number(a.leader) || a.code.localeCompare(b.code));
    const s = shares(p.amount, Object.fromEntries(members.map((w) => [w.id, W[mill.attendance[p.date]?.[w.id]] ?? 0])));
    if (s) for (const [k, v] of Object.entries(s)) piece[k] = r2((piece[k] ?? 0) + v);
  }
  const lines = mill.workers.filter((w) => (days[w.id] ?? 0) > 0 || (piece[w.id] ?? 0) > 0).map((w) => ({ workerId: w.id, code: w.code, name: w.name, kind: w.kind,
    ...line(mill, days[w.id] ?? 0, w.dailyRate, piece[w.id] ?? 0, periodDays, outstanding(mill, w.id) || null), paidMode: null, paidReference: null, paidOn: null }));
  const sum = (k) => r2(lines.reduce((s, l) => s + l[k], 0));
  return { id: randomUUID(), fromDate: from, toDate: to, status: 'DRAFT', preparedBy: who, approvedBy: null, approvalNote: null, lines,
    gross: sum('gross'), net: sum('net'), pfTotal: r2(sum('pfEmployee') + sum('pfEmployer')), esiTotal: r2(sum('esiEmployee') + sum('esiEmployer')) };
}

export function labourRoute({ p, m, url, body, ctx, mill, rule, need, Problem }) {
  let r;
  const sheetOf = (id) => { const s = mill.wageSheets.find((x) => x.id === id); if (!s) throw new Problem(404, `Wage sheet ${id} not found`); return s; };
  if ((r = p.match(/^\/api\/v1\/labour\/plants\/([^/]+)\/roster$/)) && m === 'GET') {
    need(ctx, VIEW);
    return { gangs: mill.gangs, workers: mill.workers.map((w) => ({ ...w, gangName: mill.gangs.find((g) => g.id === w.gangId)?.name ?? null, advanceOutstanding: outstanding(mill, w.id) })) };
  }
  if (p === '/api/v1/labour/gangs' && m === 'POST') {
    need(ctx, APPROVE); rule(body.name?.trim(), "Give the gang a name, for example the leader's"); rule(!mill.gangs.some((g) => g.name === body.name.trim()), `There is already a gang called ${body.name.trim()}`);
    const g = { id: randomUUID(), name: body.name.trim(), active: true }; mill.gangs.push(g); return { id: g.id };
  }
  if (p === '/api/v1/labour/workers' && m === 'POST') {
    need(ctx, APPROVE); const kind = String(body.kind ?? '').toUpperCase(), code = String(body.code ?? '').trim().toUpperCase().replace(/\s+/g, '-');
    rule(body.name?.trim(), "Give the worker's name"); rule(['PERMANENT', 'CASUAL', 'HAMALI'].includes(kind), 'A worker is PERMANENT, CASUAL or HAMALI');
    if (kind !== 'HAMALI') rule(body.dailyRate > 0, 'Give the daily rate for a permanent or casual worker'); else rule(body.gangId, 'A hamali worker belongs to a gang');
    rule(!body.uan || /^\d{12}$/.test(body.uan), 'UAN (PF number) is 12 digits'); rule(/^[A-Z0-9][A-Z0-9-]{0,15}$/.test(code), 'Worker code: letters, digits and dashes, for example W-101');
    rule(!mill.workers.some((w) => w.code === code), `Worker ${code} already exists`);
    if (body.leader) rule(!mill.workers.some((w) => w.gangId === body.gangId && w.leader), 'This gang already has a leader');
    const w = { id: randomUUID(), code, name: body.name.trim(), kind, dailyRate: kind === 'HAMALI' ? null : body.dailyRate, gangId: body.gangId || null, leader: !!body.leader, uan: body.uan || null, esiNo: null, mobile: body.mobile || null, active: true };
    mill.workers.push(w); return { id: w.id, code };
  }
  if ((r = p.match(/^\/api\/v1\/labour\/plants\/([^/]+)\/attendance$/)) && m === 'GET') {
    need(ctx, VIEW); const d = url.searchParams.get('date');
    return mill.workers.filter((w) => w.active).map((w) => ({ workerId: w.id, code: w.code, name: w.name, kind: w.kind, gangName: mill.gangs.find((g) => g.id === w.gangId)?.name ?? null,
      status: mill.attendance[d]?.[w.id] ?? null, locked: locked(mill, d) }));
  }
  if (p === '/api/v1/labour/attendance' && m === 'POST') {
    need(ctx, WORK); rule(body.date && body.date <= istDay(), 'Attendance cannot be marked for a future day'); rule(!locked(mill, body.date), `Attendance for ${body.date} is in an approved wage sheet`);
    rule((body.marks ?? []).length, 'Mark at least one worker');
    for (const mk of body.marks) { rule(['P', 'H', 'A'].includes(mk.status), 'Attendance is P (present), H (half day) or A (absent)'); (mill.attendance[body.date] ??= {})[mk.workerId] = mk.status; }
    return { date: body.date, marked: body.marks.length };
  }
  if ((r = p.match(/^\/api\/v1\/labour\/plants\/([^/]+)\/piece-work$/)) && m === 'GET') {
    need(ctx, VIEW); const from = url.searchParams.get('from'), to = url.searchParams.get('to');
    return mill.pieceWork.filter((x) => x.date >= from && x.date <= to).sort((a, b) => b.date.localeCompare(a.date)).map((x) => ({ ...x, gangName: mill.gangs.find((g) => g.id === x.gangId)?.name }));
  }
  if (p === '/api/v1/labour/piece-work' && m === 'POST') {
    need(ctx, WORK); const g = mill.gangs.find((x) => x.id === body.gangId); if (!g) throw new Problem(404, `Gang ${body.gangId} not found`);
    rule(body.date && body.date <= istDay(), 'Piece work cannot be recorded for a future day'); rule(!locked(mill, body.date), `Piece work for ${body.date} is in an approved wage sheet`);
    const act = String(body.activity ?? '').toUpperCase(); rule(['UNLOAD', 'LOAD', 'STACK', 'OTHER'].includes(act), 'Activity is UNLOAD, LOAD, STACK or OTHER');
    rule(body.bags > 0, 'Bags must be more than zero'); rule(body.ratePerBag > 0 && body.ratePerBag <= 100, 'Rate per bag must be between ₹0 and ₹100');
    rule(mill.workers.some((w) => w.gangId === g.id && ['P', 'H'].includes(mill.attendance[body.date]?.[w.id])), `No one in ${g.name} is marked present on ${body.date}; mark attendance first`);
    let recorded = null;
    if (act === 'LOAD') {
      // Bags that left that day (sales dispatch lines; CMR deliveries); not checked if a dispatch that day has no bag count.
      const lines = mill.dispatches.filter((d) => d.invoiceDate === body.date).flatMap((d) => d.lines);
      if (!lines.some((x) => x.bags == null)) {
        const loaded = lines.reduce((a, x) => a + x.bags, 0) + (mill.cmr?.acks ?? []).filter((k) => k.deliveredOn === body.date).reduce((a, k) => a + (k.bags ?? 0), 0);
        recorded = Math.max(0, loaded - mill.pieceWork.filter((x) => x.date === body.date && x.activity === 'LOAD').reduce((s, x) => s + x.bags, 0));
        rule(body.bags <= recorded * 1.05 || (body.overrideReason ?? '').trim().length >= 10,
          `Dispatches recorded ${recorded} bags loaded on ${body.date} not yet claimed; ${body.bags} claimed. Give the reason (at least 10 characters) to record more`);
      }
    }
    if (act === 'UNLOAD') {
      const gate = (mill.gateBags[body.date] ?? 0) + [...mill.tokens.values()].filter((t) => t.weighments.some((w) => w.kind === 'TARE') && (t.stageAt ?? '').slice(0, 10) === body.date).reduce((s, t) => s + (t.bags ?? 0), 0);
      recorded = Math.max(0, gate - mill.pieceWork.filter((x) => x.date === body.date && x.activity === 'UNLOAD').reduce((s, x) => s + x.bags, 0));
      rule(body.bags <= recorded * 1.05 || (body.overrideReason ?? '').trim().length >= 10,
        `The gate recorded ${recorded} bags unloaded on ${body.date} not yet claimed; ${body.bags} claimed. Give the reason (at least 10 characters) to record more`);
    }
    const x = { id: randomUUID(), gangId: g.id, date: body.date, activity: act, bags: body.bags, ratePerBag: body.ratePerBag, amount: r2(body.bags * body.ratePerBag), recordedBags: recorded,
      overrideReason: body.overrideReason?.trim() || null, recordedBy: ctx.user };
    mill.pieceWork.push(x); return { id: x.id, amount: x.amount, recordedBags: recorded ?? -1 };
  }
  if (p === '/api/v1/labour/advances' && m === 'POST') {
    need(ctx, WORK); rule(body.amount > 0, 'Advance must be more than zero');
    rule((body.mode ?? 'CASH') !== 'CASH' || body.amount <= 10000, 'Cash above ₹10,000 to one person in a day is refused (Income Tax Act s.40A(3)); pay by bank');
    rule((body.reason ?? '').trim().length >= 3, 'Give the reason for the advance');
    mill.advances.push({ workerId: body.workerId, amount: body.amount, mode: body.mode ?? 'CASH', reason: body.reason.trim(), givenOn: istDay() }); return { workerId: body.workerId, amount: body.amount };
  }
  if ((r = p.match(/^\/api\/v1\/labour\/plants\/([^/]+)\/wage-sheets$/)) && m === 'GET') {
    need(ctx, VIEW);
    return [...mill.wageSheets].sort((a, b) => b.fromDate.localeCompare(a.fromDate)).map(({ lines, approvalNote, ...s }) => ({ ...s, workers: lines.length, belowMinimum: lines.filter((l) => l.belowMinimum).length }));
  }
  if ((r = p.match(/^\/api\/v1\/labour\/wage-sheets\/([^/]+)$/)) && m === 'GET') { need(ctx, VIEW); return sheetOf(r[1]); }
  if (p === '/api/v1/labour/wage-sheets' && m === 'POST') {
    need(ctx, WORK); rule(body.from && body.to && body.from <= body.to, 'Choose a period: from date on or before to date'); rule(body.to <= istDay(), 'A wage sheet cannot include days still to come');
    const overl = (s) => !(s.toDate < body.from || s.fromDate > body.to);
    rule(!mill.wageSheets.some((s) => s.status !== 'DRAFT' && overl(s)), 'Part of this period is in an approved wage sheet');
    mill.wageSheets = mill.wageSheets.filter((s) => !(s.status === 'DRAFT' && overl(s)));
    const s = prepare(mill, body.from, body.to, ctx.user); mill.wageSheets.push(s);
    return { id: s.id, lines: s.lines.length, gross: s.gross, net: s.net, belowMinimum: s.lines.filter((l) => l.belowMinimum).length };
  }
  if ((r = p.match(/^\/api\/v1\/labour\/wage-sheets\/([^/]+)\/approve$/)) && m === 'POST') {
    need(ctx, APPROVE); const s = sheetOf(r[1]); rule(s.status === 'DRAFT', 'This wage sheet is already approved');
    rule(s.preparedBy !== ctx.user, 'The wage sheet must be approved by someone other than who prepared it');
    const below = s.lines.filter((l) => l.belowMinimum).length;
    rule(!below || (body?.note ?? '').trim().length >= 10, `${below} ${below === 1 ? 'worker is' : 'workers are'} paid below the minimum wage per day; give the reason to approve (at least 10 characters)`);
    Object.assign(s, { status: 'APPROVED', approvedBy: ctx.user, approvalNote: body?.note?.trim() || null }); return { id: s.id, status: 'APPROVED' };
  }
  if ((r = p.match(/^\/api\/v1\/labour\/wage-sheets\/([^/]+)\/pay$/)) && m === 'POST') {
    need(ctx, WORK); const s = sheetOf(r[1]); rule(s.status !== 'DRAFT', 'Approve the wage sheet before paying it');
    const l = s.lines.find((x) => x.workerId === body.workerId); if (!l) throw new Problem(404, 'No line for this worker in the sheet');
    rule(!l.paidMode, "This worker's wages are already paid"); rule(['CASH', 'BANK'].includes(body.mode), 'Pay in CASH or by BANK');
    rule(body.mode !== 'CASH' || l.net <= 10000, 'Cash above ₹10,000 to one person in a day is refused (Income Tax Act s.40A(3)); pay by bank');
    rule(body.mode !== 'BANK' || (body.reference ?? '').trim().length >= 6, 'Give the bank reference (UTR) of the payment');
    Object.assign(l, { paidMode: body.mode, paidReference: body.reference?.trim() || null, paidOn: istDay() });
    if (s.lines.every((x) => x.paidMode)) s.status = 'PAID';
    return { workerId: l.workerId, paid: true };
  }
  return undefined;
}
