// MillOS mock API — same contract as the Spring Boot API, in memory, no database.
// Lets the frontend run and be tested without Java/Postgres:  npm run dev:mock
// Rules mirror the backend: stage order, stable-or-manual-with-reason weights, tare < gross,
// moisture reject limit, purchase-bill formula (PurchaseBillCalculator), Idempotency-Key replay, role checks.
import http from 'node:http';
import { randomUUID } from 'node:crypto';
import { productionRoute, seedProduction } from './production.mjs';
import { qcRoute, seedQc } from './qc.mjs';
import { inventoryRoute, seedInventory } from './inventory.mjs';
import { salesRoute, seedSales } from './sales.mjs';
import { accountsRoute, seedAccounts } from './accounts.mjs';
import { adminRoute, directoryRoles, seedAdmin } from './admin.mjs';
import { reportsRoute } from './reports.mjs';
import { cmrRoute, seedCmr } from './cmr.mjs';
import { maintenanceRoute, seedMaintenance } from './maintenance.mjs';
import { energyRoute, seedEnergy } from './energy.mjs';
import { labourRoute, seedLabour } from './labour.mjs';
import { gstRoute, seedGst } from './gst.mjs';
import { notesRoute, seedNotes } from './notes.mjs';
import { auditRoute, seedAudit } from './audit.mjs';
import { importRoute } from './import.mjs';
import { platformRoute } from './platform.mjs';
import { planningRoute, seedPlanning } from './planning.mjs';
import { bankRoute } from './bank.mjs';
import { attachmentsRoute } from './attachments.mjs';
import { messagingRoute } from './messaging.mjs';
import { analyticsRoute } from './analytics.mjs';
import { ledgerRoute } from './ledger.mjs';
import { daily as dailySummary } from './reports.mjs';

const PORT = Number(process.env.MOCK_PORT ?? 8090);
const SETTINGS = { moistureStandardPct: 17, moistureRejectPct: 21, foreignMatterStandardPct: 1, bagWeightKg: 0.65, hamaliPerBag: 6, hamaliBorneBy: 'MILL', brokerCommissionPct: 2.5 };
const ORDER = ['GATE_ENTRY', 'QUALITY', 'GROSS_WEIGHT', 'UNLOADING', 'TARE_WEIGHT', 'BILLING', 'GATE_PASS', 'EXITED'];
const GATE_WORK = ['OWNER', 'MILL_MANAGER', 'GATE_WATCHMAN', 'WEIGHBRIDGE_OPERATOR'];
const QC_WORK = [...GATE_WORK, 'QC_MANAGER'];
const YARD_WORK = [...GATE_WORK, 'STORE_MANAGER'];
const BILL_WORK = ['OWNER', 'MILL_MANAGER', 'PURCHASE_MANAGER'];
const APPROVERS = ['OWNER', 'MILL_MANAGER'];

const now = () => new Date();
const minsAgo = (m) => new Date(Date.now() - m * 60000).toISOString();
const r2 = (n) => Math.round(n * 100) / 100;

// ---------- data ----------
function makeMill(code, name, plantName, offset) {
  const plantId = randomUUID();
  const tokens = new Map();
  const bills = [];
  let next = 1101 + offset;
  const add = (o) => {
    const t = { id: randomUUID(), tokenNo: next++, driverName: 'Ramesh', driverPhone: '9848012345', variety: 'BPT5204', bags: 380, moisturePct: null, fmPct: null,
      godown: null, stack: null, rejectReason: null, version: 0, openedAt: minsAgo(o.age ?? 30), stageAt: minsAgo(o.wait ?? 10), events: [], weighments: [], bill: null, ...o };
    t.events.push({ type: 'token.open', actor: 'gate', detail: null, at: t.openedAt });
    tokens.set(t.id, t);
    return t;
  };
  add({ vehicleNo: 'TS 05 UB 4411', party: 'K. Venkat Reddy', purchaseType: 'DIRECT', stage: 'GATE_ENTRY', wait: 6 });
  add({ vehicleNo: 'AP 24 TB 1290', party: 'Sri Lakshmi Traders', purchaseType: 'BROKER', stage: 'QUALITY', wait: 18 });
  const g = add({ vehicleNo: 'TS 29 T 7781', party: 'Civil Supplies (CMR)', purchaseType: 'CMR', stage: 'GROSS_WEIGHT', wait: 52, moisturePct: 17.8, fmPct: 0.9 });
  const u = add({ vehicleNo: 'TS 07 UA 3302', party: 'P. Srinivas', purchaseType: 'DIRECT', stage: 'UNLOADING', wait: 25, moisturePct: 16.9, fmPct: 0.6 });
  u.weighments.push({ kind: 'GROSS', kg: 31240, stable: true, manual: false, reason: null, deviceId: 'WB-1', at: minsAgo(28) });
  const b = add({ vehicleNo: 'TS 05 UC 9012', party: 'M. Anjaiah', purchaseType: 'DIRECT', stage: 'BILLING', wait: 12, moisturePct: 17.4, fmPct: 1.2, godown: 'Silo 2', bags: 410 });
  b.weighments.push({ kind: 'GROSS', kg: 32880, stable: true, manual: false, reason: null, deviceId: 'WB-1', at: minsAgo(70) }, { kind: 'TARE', kg: 9420, stable: true, manual: false, reason: null, deviceId: 'WB-1', at: minsAgo(14) });
  add({ vehicleNo: 'AP 16 TE 4420', party: 'Ganga Agro', purchaseType: 'BROKER', stage: 'REJECTED', rejectReason: 'Moisture 22.4% above acceptance limit', wait: 90 });
  void g;
  for (let i = 0; i < 6; i++) bills.push({ id: randomUUID(), billNo: `PB-${1080 + offset + i}`, tokenNo: 1080 + offset + i, party: ['K. Ramulu', 'Sri Sai Traders', 'B. Yadaiah', 'Laxmi Agro', 'N. Mallesh', 'T. Krishna'][i],
    purchaseType: i % 3 === 1 ? 'BROKER' : 'DIRECT', payableQtl: 210 + i * 12.5, ratePerQtl: 2300 + i * 10, paddyValue: 0, advanceAdjusted: i % 2 ? 20000 : 0, brokerCommission: 0, netPayable: 0, status: i < 2 ? 'PAID' : 'APPROVED', createdAt: minsAgo(60 * 24 * (6 - i)) });
  for (const x of bills) { x.paddyValue = r2(x.payableQtl * x.ratePerQtl); x.brokerCommission = x.purchaseType === 'BROKER' ? r2(x.paddyValue * 0.025) : 0; x.netPayable = r2(x.paddyValue - x.advanceAdjusted); }
  const stock = [
    ['Silo 1', 'PADDY', 412.6, 6100], ['Silo 2', 'PADDY', 288.1, 4250], ['Godown A', 'RICE_RAW', 186.4, 3728], ['Godown B', 'RICE_PARBOILED', 94.2, 1884], ['Godown B', 'BROKEN', 21.7, 434], ['Yard', 'BRAN', 33.9, 0], ['Yard', 'HUSK', 140.0, 0],
  ].map(([location, item, qty_mt, bags]) => ({ location, item, qty_mt: offset ? r2(qty_mt * 0.6) : qty_mt, bags, last_movement_at: minsAgo(90) }));
  return { code, name, tenantId: randomUUID(), plant: { id: plantId, code: 'U1', name: plantName }, tokens, bills, stock, idem: new Map(), billSeq: 1200 + offset };
}
const MILLS = [makeMill('DEMO', 'Demo Rice Mill', 'Unit 1 · Miryalguda', 0), makeMill('OTHER', 'Second Mill (isolation check)', 'Unit 1 · Suryapet', 500)];
const seedAll = (x) => { seedProduction(x); seedQc(x); seedInventory(x); seedSales(x); seedAccounts(x); seedAdmin(x); seedCmr(x); seedMaintenance(x); seedEnergy(x); seedLabour(x); seedGst(x); seedNotes(x); seedAudit(x); seedPlanning(x); };
MILLS.forEach(seedAll);
const RATES = { PADDY: 2320, RICE_RAW: 3900, RICE_PARBOILED: 4100, BROKEN: 2200, BRAN: 1800, HUSK: 450 };

// ---------- edge weighbridge simulator (same contract as millos-edge :7070) ----------
const scale = { target: 0, from: 0, at: 0 };
function weight() {
  const dt = Date.now() - scale.at;
  const p = Math.min(1, dt / 2500);
  const settled = dt > 3200;
  const jitter = settled ? 0 : Math.round((Math.random() - 0.5) * 160);
  const kg = Math.max(0, Math.round((scale.from + (scale.target - scale.from) * p) / 20) * 20 + (scale.target ? jitter : 0));
  return { kg, stable: settled, connected: true };
}
// Like the real gateway, a stable reading requested for a token comes back signed (the mock signature is not checked).
function weightFor(token) {
  const w = weight();
  if (!token || !w.stable || !(w.kg > 0)) return w;
  return { ...w, reading: { device: 'WB-1', token, kg: w.kg, signedAt: Math.floor(Date.now() / 1000), nonce: randomUUID(), signature: 'mock' } };
}

// ---------- helpers ----------
class Problem extends Error { constructor(status, detail) { super(detail); this.status = status; } }
const rule = (cond, msg) => { if (!cond) throw new Problem(422, msg); };
const need = (ctx, roles) => { if (!ctx.roles.some((r) => roles.includes(r))) throw new Problem(403, 'Your role cannot perform this action'); };
const encode = (o) => 'mock.' + Buffer.from(JSON.stringify(o)).toString('base64url');
function auth(req) {
  const h = req.headers.authorization ?? '';
  if (!h.startsWith('Bearer mock.')) throw new Problem(401, 'Sign in required');
  const c = JSON.parse(Buffer.from(h.slice(12), 'base64url').toString());
  const mill = MILLS.find((m) => m.code === c.mill);
  if (!mill) throw new Problem(401, 'Unknown mill');
  // As UserDirectory: the platform team's role comes from the sign-in and is never on a mill's user list, so it is kept.
  const roles = directoryRoles(mill, c.user, c.roles);
  return { mill, roles: c.roles.includes('PLATFORM_ADMIN') && !roles.includes('PLATFORM_ADMIN') ? [...roles, 'PLATFORM_ADMIN'] : roles, user: c.user };
}
function tokenOf(mill, id) { const t = mill.tokens.get(id); if (!t) throw new Problem(404, 'Token not found'); return t; }
function advance(t, to, actor, detail) {
  t.stage = to; t.version++; t.stageAt = now().toISOString();
  t.events.push({ type: `token.${to.toLowerCase()}`, actor, detail: detail ?? null, at: t.stageAt });
}
const expect = (t, stage) => rule(t.stage === stage, `Token ${t.tokenNo} is at ${t.stage}, not ${stage}`);
const view = (t) => ({ id: t.id, tokenNo: t.tokenNo, stage: t.stage, version: t.version, netMt: null, manualWeight: t.weighments.some((w) => w.manual), manualPendingApproval: !!t.manualPending });
const waiting = (t) => Math.max(0, Math.round((Date.now() - new Date(t.stageAt)) / 60000));

function computeBill(t, body) {
  const s = SETTINGS;
  const gross = t.weighments.find((w) => w.kind === 'GROSS').kg / 1000, tare = t.weighments.find((w) => w.kind === 'TARE').kg / 1000;
  const net = gross - tare, bagWt = (s.bagWeightKg * t.bags) / 1000, netPaddy = net - bagWt;
  const md = Math.max(0, body.moisturePct - s.moistureStandardPct), fd = Math.max(0, body.foreignMatterPct - s.foreignMatterStandardPct);
  const payableQtl = r2(netPaddy * (1 - (md + fd) / 100) * 10);
  const custody = t.purchaseType === 'CMR' || t.purchaseType === 'JOB_WORK';
  const value = custody ? 0 : r2(payableQtl * body.ratePerQuintal);
  const hamali = r2(s.hamaliPerBag * t.bags);
  const commission = t.purchaseType === 'BROKER' ? r2((value * s.brokerCommissionPct) / 100) : 0;
  const adv = custody ? 0 : r2(Math.min(body.advanceOutstanding, value));
  const sellerHamali = s.hamaliBorneBy === 'SELLER' ? hamali : 0, millHamali = s.hamaliBorneBy === 'MILL' ? hamali : 0;
  const netPayable = r2(Math.max(0, value - adv - sellerHamali));
  const landed = custody || payableQtl === 0 ? 0 : r2((value + commission + millHamali) / payableQtl);
  return { netWeightMt: +net.toFixed(3), bagWeightMt: +bagWt.toFixed(3), moistureDeductionPct: r2(md), foreignMatterDeductionPct: r2(fd), payableQuintals: payableQtl, paddyValue: value,
    advanceAdjusted: adv, hamali, brokerCommission: commission, netPayableToSeller: netPayable, landedCostPerQuintal: landed, custodyStock: custody };
}

function dashboard(mill, days) {
  const f = days / 30;
  const k = (key, label, value, unit, previous, target, targetLabel, goodWhen) => ({ key, label, value, unit, previous, changePct: previous ? Math.round(((value - previous) / previous) * 1000) / 10 : null, target, targetLabel, goodWhen });
  const toks = [...mill.tokens.values()];
  const by = (s) => toks.filter((t) => t.stage === s).length;
  const stock = mill.stock.map((s) => ({ item: s.item, qtyMt: s.qty_mt, value: r2(s.qty_mt * 10 * (RATES[s.item] ?? 0)) }));
  const merged = Object.values(stock.reduce((a, s) => { (a[s.item] ??= { item: s.item, qtyMt: 0, value: 0 }); a[s.item].qtyMt = r2(a[s.item].qtyMt + s.qtyMt); a[s.item].value = r2(a[s.item].value + s.value); return a; }, {}));
  const payables = r2(mill.bills.filter((b) => b.status !== 'PAID').reduce((a, b) => a + b.netPayable, 0));
  const lots = Array.from({ length: 8 }, (_, i) => ({ lotNo: `MILL-LT${String(12 - i).padStart(2, '0')}`, status: i < 1 ? 'OPEN' : 'CLOSED', headRicePct: r2(61.5 + ((i * 7) % 5) * 0.6), outturnPct: r2(66.2 + ((i * 3) % 4) * 0.4), unaccountedPct: i === 2 ? 2.4 : r2(0.4 + (i % 3) * 0.2), massBalanceException: i === 2 }));
  const cmr = [
    { agreementId: 'A1', season: 'Kharif 2026', agency: 'Telangana Civil Supplies', riceType: 'RAW', obligation: { paddyReceivedMt: 4200, outturnPct: 67, deliveredAcceptedMt: 1610, deadline: '2027-01-31', riceCapacityMtPerDay: 38 }, position: { riceDueMt: 2814, balanceMt: 1204, daysLeft: 64, requiredPaceMtPerDay: 18.8, projectedShortfallMt: 0, risk: 'LOW' } },
    { agreementId: 'A2', season: 'Rabi 2025-26', agency: 'FCI', riceType: 'PARBOILED', obligation: { paddyReceivedMt: 2600, outturnPct: 68, deliveredAcceptedMt: 1320, deadline: '2026-12-20', riceCapacityMtPerDay: 14 }, position: { riceDueMt: 1768, balanceMt: 448, daysLeft: 22, requiredPaceMtPerDay: 20.4, projectedShortfallMt: 140, risk: 'HIGH' } },
  ];
  return {
    periodDays: days,
    kpis: [
      k('paddyMilled', 'Paddy milled', r2(2840 * f), 'MT', r2(2710 * f), null, null, 'up'),
      k('headRiceYield', 'Head rice yield', 62.4, '%', 61.8, 64, 'Target', 'up'),
      k('brokenInPack', 'Broken in pack', 4.27, '%', 4.3, 5, 'Spec', 'down'),
      k('packedRice', 'Packed rice', r2(1830 * f), 'MT', r2(1765 * f), null, null, 'up'),
      k('dispatchValue', 'Dispatch value', Math.round(7.12e7 * f), 'INR', Math.round(6.84e7 * f), null, null, 'up'),
      k('energyIntensity', 'Energy intensity', 41.6, 'kWh/MT', 43.1, 40, 'Target', 'down'),
    ],
    gate: { arrived: toks.length, inYard: toks.filter((t) => !['EXITED', 'REJECTED', 'CANCELLED'].includes(t.stage)).length, rejected: by('REJECTED'), unloaded: toks.filter((t) => ORDER.indexOf(t.stage) > 3).length, exited: by('EXITED'), receivedMt: r2(toks.filter((t) => t.weighments.length === 2).reduce((a, t) => a + (t.weighments[0].kg - t.weighments[1].kg) / 1000, 0)) },
    money: { stockValue: r2(stock.reduce((a, s) => a + s.value, 0)), payables },
    stock: merged,
    openByStage: Object.fromEntries(ORDER.slice(0, 7).map((s) => [s, by(s)])),
    lots, cmr,
    attention: [
      { severity: 'critical', title: 'CMR deadline risk · Parboiled', detail: 'Projected shortfall 140 MT, 22 days left', link: '/cmr' },
      { severity: 'critical', title: 'Mass balance exception · MILL-LT10', detail: '2.4% of paddy unaccounted', link: '/dashboard' },
      ...toks.filter((t) => t.stage === 'REJECTED').map((t) => ({ severity: 'attention', title: `Vehicle rejected · Token ${t.tokenNo}`, detail: t.rejectReason ?? '', link: '/gate' })),
    ],
  };
}

// ---------- routes ----------
async function route(req, url, body) {
  const p = url.pathname, m = req.method;
  if (p === '/edge/weight') return weightFor(url.searchParams.get('token'));
  if (p === '/edge/sim/load' && m === 'POST') { const w = weight(); Object.assign(scale, { from: w.kg, target: Number(url.searchParams.get('kg') ?? 30000), at: Date.now() }); return { ok: true }; }
  if (p === '/edge/sim/unload' && m === 'POST') { const w = weight(); Object.assign(scale, { from: w.kg, target: 0, at: Date.now() }); return { ok: true }; }
  if (p === '/dev/mills') return MILLS.map((x) => ({ code: x.code, name: x.name }));
  if (p === '/dev/login' && m === 'POST') { rule(MILLS.some((x) => x.code === body.millCode), 'Unknown mill'); return { token: encode({ mill: body.millCode, roles: [body.role], user: `${body.role.toLowerCase()}@${body.millCode.toLowerCase()}.millos.test` }) }; }
  if (p === '/actuator/health') return { status: 'UP' };

  const ctx = auth(req), mill = ctx.mill;
  if (p === '/api/v1/me') return { user: ctx.user, roles: ctx.roles, tenantId: mill.tenantId, tenantCode: mill.code, tenantName: mill.name, plan: 'CONTROL', plants: [mill.plant] };
  if (p === '/api/v1/dashboard') return dashboard(mill, Number(url.searchParams.get('days') ?? 30));
  if (p === '/api/v1/purchase/bills') return [...mill.bills].reverse();
  { const out = productionRoute({ p, m, url, body, ctx, mill, rule, need, Problem }); if (out !== undefined) return out; }
  { const out = qcRoute({ p, m, url, body, ctx, mill, rule, need, Problem }); if (out !== undefined) return out; }
  { const out = inventoryRoute({ p, m, url, body, ctx, mill, rule, need, Problem }); if (out !== undefined) return out; }
  { const out = salesRoute({ p, m, url, body, ctx, mill, rule, need, Problem }); if (out !== undefined) return out; }
  { const out = accountsRoute({ p, m, url, body, ctx, mill, rule, need, Problem }); if (out !== undefined) return out; }
  { const out = adminRoute({ p, m, url, body, ctx, mill, rule, need, Problem }); if (out !== undefined) return out; }
  { const out = reportsRoute({ p, m, url, ctx, mill, rule, need }); if (out !== undefined) return out; }
  { const out = cmrRoute({ p, m, body, ctx, mill, rule, need, Problem }); if (out !== undefined) return out; }
  { const out = maintenanceRoute({ p, m, url, body, ctx, mill, rule, need, Problem }); if (out !== undefined) return out; }
  { const out = energyRoute({ p, m, url, body, ctx, mill, rule, need, Problem }); if (out !== undefined) return out; }
  { const out = labourRoute({ p, m, url, body, ctx, mill, rule, need, Problem }); if (out !== undefined) return out; }
  { const out = gstRoute({ p, m, url, body, ctx, mill, rule, need }); if (out !== undefined) return out; }
  { const out = notesRoute({ p, m, body, ctx, mill, rule, need, Problem }); if (out !== undefined) return out; }
  { const out = auditRoute({ p, m, url, ctx, mill, need }); if (out !== undefined) return out; }
  { const out = importRoute({ p, m, url, body, ctx, mill, need, Problem }); if (out !== undefined) return out; }
  { const out = ledgerRoute({ p, m, url, body, ctx, mill, rule, need }); if (out !== undefined) return out; }
  { const out = analyticsRoute({ p, m, url, mill }); if (out !== undefined) return out; }
  { const out = messagingRoute({ p, m, body, ctx, mill, rule, need, dailyText: (x) => dailySummary(x, new Date(Date.now() + 5.5 * 3600e3).toISOString().slice(0, 10)).text }); if (out !== undefined) return out; }
  { const out = attachmentsRoute({ p, m, url, body, ctx, mill, rule }); if (out !== undefined) return out; }
  { const out = bankRoute({ p, m, url, ctx, mill, need }); if (out !== undefined) return out; }
  { const out = planningRoute({ p, m, url, body, ctx, mill, rule, need }); if (out !== undefined) return out; }
  { const out = platformRoute({ p, m, body, ctx, mill, MILLS, makeMill, seedAll, rule, need }); if (out !== undefined) return out; }
  let r;
  if ((r = p.match(/^\/api\/v1\/stock\/plants\/([^/]+)\/balance$/))) { rule(r[1] === mill.plant.id, 'Unknown plant'); return mill.stock; }
  if ((r = p.match(/^\/api\/v1\/gate\/plants\/([^/]+)\/board$/))) {
    rule(r[1] === mill.plant.id, 'Unknown plant');
    return [...mill.tokens.values()].filter((t) => !['EXITED', 'REJECTED', 'CANCELLED'].includes(t.stage))
      .map((t) => ({ id: t.id, tokenNo: t.tokenNo, vehicleNo: t.vehicleNo, party: t.party, purchaseType: t.purchaseType, variety: t.variety, bags: t.bags, stage: t.stage, waitingMinutes: waiting(t) }));
  }
  if (p === '/api/v1/gate/tokens' && m === 'POST') {
    need(ctx, GATE_WORK);
    rule(body.vehicleNo?.trim(), 'Vehicle number is required'); rule(/^\d{10}$/.test(body.driverPhone ?? '') && body.bags > 0, 'Some fields are missing or invalid');
    { const v = body.vehicleNo.trim().replace(/\s+/g, ' ').toUpperCase(); const dup = [...mill.tokens.values()].find((t) => t.vehicleNo.replace(/\s/g, '').toUpperCase() === v.replace(/\s/g, '') && !['EXITED', 'REJECTED', 'CANCELLED'].includes(t.stage)); rule(!dup, `Vehicle ${v} already has an open token #${dup?.tokenNo}`); }
    mill.requireCmrAgreement?.(body, rule);
    const t = { id: randomUUID(), tokenNo: Math.max(...[...mill.tokens.values()].map((x) => x.tokenNo)) + 1, vehicleNo: body.vehicleNo.toUpperCase(), driverName: body.driverName, driverPhone: body.driverPhone, party: body.partyName,
      purchaseType: body.purchaseType, variety: body.variety || null, bags: body.bags, stage: 'GATE_ENTRY', moisturePct: null, fmPct: null, godown: null, stack: null, rejectReason: null, version: 0,
      openedAt: now().toISOString(), stageAt: now().toISOString(), events: [{ type: 'token.open', actor: ctx.user, detail: null, at: now().toISOString() }], weighments: [], bill: null,
      cmrAgreementId: body.purchaseType === 'CMR' ? body.cmrAgreementId : null };
    mill.tokens.set(t.id, t);
    return view(t);
  }
  if ((r = p.match(/^\/api\/v1\/gate\/tokens\/([^/]+)$/))) { const t = tokenOf(mill, r[1]); const { events, weighments, ...rest } = t; return { ...rest, events: [...events].reverse(), weighments }; }
  if ((r = p.match(/^\/api\/v1\/gate\/tokens\/([^/]+)\/([a-z-]+)$/)) && m === 'POST') {
    const t = tokenOf(mill, r[1]), action = r[2];
    switch (action) {
      case 'send-to-quality': need(ctx, GATE_WORK); expect(t, 'GATE_ENTRY'); advance(t, 'QUALITY', ctx.user); return view(t);
      case 'quality':
        need(ctx, QC_WORK); expect(t, 'QUALITY');
        rule(body.moisturePct <= SETTINGS.moistureRejectPct, `Moisture ${body.moisturePct}% is above the ${SETTINGS.moistureRejectPct}% limit; reject or re-test`);
        t.moisturePct = body.moisturePct; t.fmPct = body.foreignMatterPct; if (body.variety) t.variety = body.variety;
        advance(t, 'GROSS_WEIGHT', ctx.user, `moisture ${body.moisturePct}% · FM ${body.foreignMatterPct}%`); return view(t);
      case 'reject': need(ctx, QC_WORK); rule(['GATE_ENTRY', 'QUALITY'].includes(t.stage), 'Only a load at the gate or quality desk can be rejected'); rule(body.reason?.trim(), 'A rejection needs a reason');
        t.rejectReason = body.reason; advance(t, 'REJECTED', ctx.user, body.reason); return view(t);
      case 'weighments': {
        need(ctx, GATE_WORK);
        const key = req.headers['idempotency-key'];
        if (key && mill.idem.has(key)) return mill.idem.get(key);
        rule(t.stage === 'GROSS_WEIGHT' || t.stage === 'TARE_WEIGHT', `Token ${t.tokenNo} is not waiting for a weighment`);
        if (!body.manual) {
          rule(body.reading, 'Capture the weight from the weighbridge indicator (signed reading), or enter it manually with a reason');
          rule(body.reading.token === t.id, 'This weighbridge reading was taken for another token');
          rule(!mill.nonces?.has(body.reading.nonce), 'This weighbridge reading was already used; capture a new one');
          (mill.nonces ??= new Set()).add(body.reading.nonce);
          { const dv = mill.devices?.find((d) => d.code === body.reading.device && !d.revoked); if (dv) dv.lastSeenAt = now().toISOString(); } // a signed reading means the weighbridge is live
        } else rule(body.reason?.trim(), 'A manual weight needs a reason');
        const kg = body.manual ? Math.round(body.mt * 1000) : body.reading.kg;
        rule(kg > 0, 'Weight must be positive');
        if (t.stage === 'TARE_WEIGHT') { const g = t.weighments.find((w) => w.kind === 'GROSS').kg; rule(kg < g, `Tare ${kg / 1000} MT must be lower than gross ${g / 1000} MT`); }
        if (body.manual) { t.manualPending = true; t.manualEnteredBy = ctx.user; }
        const kind = t.stage === 'GROSS_WEIGHT' ? 'GROSS' : 'TARE';
        t.weighments.push({ kind, kg, stable: !body.manual, manual: !!body.manual, reason: body.reason ?? null, deviceId: body.manual ? (body.deviceId ?? 'WB-1') : body.reading.device, at: now().toISOString() });
        advance(t, kind === 'GROSS' ? 'UNLOADING' : 'BILLING', ctx.user, `${kind.toLowerCase()} ${kg} kg${body.manual ? ' · manual: ' + body.reason : ''}`);
        const res = view(t); if (key) mill.idem.set(key, res); return res;
      }
      case 'unload': need(ctx, YARD_WORK); expect(t, 'UNLOADING'); rule(body.bags > 0, 'Bags unloaded must be positive');
        t.godown = body.godown; t.stack = body.stack || null; t.bags = body.bags; advance(t, 'TARE_WEIGHT', ctx.user, `${body.godown} · ${body.bags} bags`); return view(t);
      case 'bill': {
        need(ctx, BILL_WORK); expect(t, 'BILLING'); rule(body.ratePerQuintal > 0, 'Some fields are missing or invalid');
        rule(!t.manualPending, `Token ${t.tokenNo} has a manual weight waiting for approval by the owner or mill manager`);
        // Like the API: moisture and foreign matter come from the lab result on the token, never from the bill form.
        const b = computeBill(t, { ...body, moisturePct: t.moisturePct, foreignMatterPct: t.fmPct });
        const billNo = `PB-${mill.plant.code}-${t.tokenNo}`;
        t.bill = { billNo, payableQtl: b.payableQuintals, paddyValue: b.paddyValue, netPayable: b.netPayableToSeller, status: 'DRAFT' };
        mill.bills.push({ id: randomUUID(), billNo, tokenNo: t.tokenNo, party: t.party, purchaseType: t.purchaseType, payableQtl: b.payableQuintals, ratePerQtl: body.ratePerQuintal, paddyValue: b.paddyValue,
          advanceAdjusted: b.advanceAdjusted, brokerCommission: b.brokerCommission, netPayable: b.netPayableToSeller, status: 'DRAFT', createdAt: now().toISOString() });
        const silo = mill.stock.find((s) => s.location === t.godown && s.item === 'PADDY'); if (silo) { silo.qty_mt = r2(silo.qty_mt + b.netWeightMt); silo.bags += t.bags; }
        advance(t, 'GATE_PASS', ctx.user, billNo); return b;
      }
      case 'exit': need(ctx, GATE_WORK); expect(t, 'GATE_PASS'); advance(t, 'EXITED', ctx.user); return view(t);
      case 'approve-manual-weight': need(ctx, APPROVERS);
        rule(t.manualPending, `Token ${t.tokenNo} has no manual weight waiting for approval`);
        rule(t.manualEnteredBy !== ctx.user, 'A manual weight must be approved by someone other than the person who entered it');
        t.manualPending = false; t.events.push({ type: 'weighment.manual_approved', actor: ctx.user, detail: body?.note || 'approved', at: now().toISOString() }); t.version++; return view(t);
      case 'cancel': need(ctx, APPROVERS); rule(body.reason?.trim(), 'A cancellation needs a reason');
        rule(['GATE_ENTRY', 'QUALITY', 'GROSS_WEIGHT', 'UNLOADING', 'TARE_WEIGHT'].includes(t.stage), `Token ${t.tokenNo} is already in stock; correct it with a stock adjustment instead of cancelling`);
        t.cancelReason = body.reason; advance(t, 'CANCELLED', ctx.user, body.reason); return view(t);
    }
  }
  throw new Problem(404, `No route ${m} ${p}`);
}

http.createServer(async (req, res) => {
  res.setHeader('Access-Control-Allow-Origin', '*');
  res.setHeader('Access-Control-Allow-Headers', 'Authorization, Content-Type, Idempotency-Key');
  res.setHeader('Access-Control-Allow-Methods', 'GET, POST, OPTIONS');
  if (req.method === 'OPTIONS') { res.writeHead(204).end(); return; }
  const url = new URL(req.url, 'http://x');
  let raw = ''; for await (const c of req) raw += c;
  try {
    const out = await route(req, url, raw ? JSON.parse(raw) : {});
    if (out && typeof out === 'object' && '__raw' in out) { res.writeHead(200, { 'Content-Type': out.contentType }).end(out.__raw); return; }
    res.writeHead(200, { 'Content-Type': 'application/json' }).end(JSON.stringify(out));
  } catch (e) {
    const status = e.status ?? 500;
    res.writeHead(status, { 'Content-Type': 'application/problem+json' }).end(JSON.stringify({ title: status === 422 ? 'Business rule' : 'Error', status, detail: e.message }));
  }
}).listen(PORT, () => console.log(`MillOS mock API on http://localhost:${PORT}  (edge simulator at /edge)`));
