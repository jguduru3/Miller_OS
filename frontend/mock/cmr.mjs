// CMR for the mock API, same contract and rules as the Spring API: agreements, CMR trucks tied to an agreement, paddy
// received from the weighbridge, deliveries from custody stock with FRK at the scheme ratio and QC-released lots, the
// depot's result once (rejected rice back to stock), one re-delivery per rejected note, closing with a reason if rice is owed.
import { randomUUID } from 'node:crypto';
import { vehicle } from './sales.mjs';

const VIEW = ['OWNER', 'MILL_MANAGER', 'GATE_WATCHMAN', 'WEIGHBRIDGE_OPERATOR', 'STORE_MANAGER', 'PRODUCTION_MANAGER', 'PURCHASE_MANAGER', 'QC_MANAGER'];
const WORK = ['OWNER', 'MILL_MANAGER', 'STORE_MANAGER', 'PRODUCTION_MANAGER'];
const APPROVE = ['OWNER', 'MILL_MANAGER'];
const r3 = (n) => Math.round(n * 1000) / 1000;
const istDay = () => new Date(Date.now() + 5.5 * 3600e3).toISOString().slice(0, 10);

export function seedCmr(mill) {
  const day = (n) => new Date(Date.now() + 5.5 * 3600e3 + n * 864e5).toISOString().slice(0, 10);   // India's date
  mill.cmrAgreements = [
    { id: randomUUID(), season: 'Kharif 2026-27', agency: 'State Civil Supplies Corporation', riceType: 'BOILED', allottedMt: 5000, outturnPct: 68, frkRatio: 100, frkTolerancePct: 5, deadline: day(6), status: 'OPEN', closeReason: null, openingMt: 4820 },
    { id: randomUUID(), season: 'Kharif 2026-27', agency: 'State Civil Supplies Corporation', riceType: 'RAW', allottedMt: 6000, outturnPct: 67, frkRatio: 100, frkTolerancePct: 5, deadline: day(75), status: 'OPEN', closeReason: null, openingMt: 5420 },
  ];
  mill.cmrAcks = [];
  mill.cmrAgreements.forEach((a, k) => { for (let n = 1; n <= (k === 0 ? 40 : 60); n++) {
    const rice = k === 0 ? 71 : 40;
    mill.cmrAcks.push({ id: randomUUID(), agreementId: a.id, ackNo: `ACK-${k === 0 ? 'P' : 'R'}-${String(n).padStart(3, '0')}`, depot: n % 2 ? 'Depot 2 · Miryalguda' : 'Depot 1 · Nalgonda', lorryNo: `TS 05 UB ${1000 + n}`,
      bags: 568, riceMt: rice, frkKg: rice * 10, deliveredOn: day(-(90 - n)), result: n === 7 ? 'REJECTED' : 'ACCEPTED', resultReason: n === 7 ? 'Broken above 25% at depot' : null, resultBy: 'store',
      item: null, location: null, lotId: null, createdBy: 'store', redeliveryOf: null });
  } });
  // The seeded CMR truck at the gate belongs to the raw rice agreement.
  for (const t of mill.tokens.values()) if (t.purchaseType === 'CMR') t.cmrAgreementId = mill.cmrAgreements[1].id;
  // Custody rice and FRK in stock, and a custody lot QC has released, so a delivery can be made in the demo.
  mill.stock.push({ location: 'Godown C', item: 'CUSTODY-RICE-HEAD-BPT5204', qty_mt: 300, bags: 6000, last_movement_at: new Date().toISOString() },
                  { location: 'FRK Store', item: 'FRK', qty_mt: 2, bags: 80, last_movement_at: new Date().toISOString() });
  const lot = { id: randomUUID(), lotNo: `MILL-${mill.plant.code}-0900`, kind: 'MILLING', variety: 'BPT5204', machine: 'Line 2', status: 'CLOSED', custody: true, plannedMt: 450, inputKg: 450000,
    outputsKg: { HEAD_RICE: 300000, BROKEN: 6000, BRAN: 36000, HUSK: 99000, MOISTURE_LOSS: 9000 }, version: 6, movements: [], openedAt: new Date(Date.now() - 6 * 864e5).toISOString(),
    openedBy: 'production', closedAt: new Date(Date.now() - 5 * 864e5).toISOString(), closedBy: 'production', closeReason: null };
  mill.lots?.set(lot.id, lot);
  for (const [code, kind] of [['Godown C', 'GODOWN'], ['FRK Store', 'OTHER']]) if (mill.locations && !mill.locations.some((l) => l.code === code)) mill.locations.push({ id: randomUUID(), code, kind, capacityMt: null, active: true });
  mill.ledger?.push({ id: mill.ledger.length + 1, location: 'Godown C', item: 'CUSTODY-RICE-HEAD-BPT5204', movement: 'OUTPUT', qtyMt: 300, bags: 6000, reference: lot.lotNo, lotRef: lot.lotNo, transferRef: null, at: lot.closedAt },
                    { id: mill.ledger.length + 2, location: 'FRK Store', item: 'FRK', movement: 'RECEIPT', qtyMt: 2, bags: 80, reference: 'FRK kernels bought', lotRef: null, transferRef: null, at: lot.closedAt });
  const spec = mill.specs?.find((x) => x.code === 'DEFAULT');
  mill.qcTests?.push({ id: randomUUID(), reportNo: `QC-${mill.plant.code}-00900`, verdict: 'PASS', results: { brokenPct: 3.5, moisturePct: 13.2 }, breaches: [],
    spec: { code: spec?.code ?? 'DEFAULT', limits: spec?.limits ?? [] }, shift: null, sampleRef: null, testedBy: 'lab', testedAt: new Date(Date.now() - 5 * 864e5).toISOString(), retestOf: null, lotId: lot.id });
  mill.requireCmrAgreement = (body, rule) => {
    if (body.purchaseType !== 'CMR') { rule(!body.cmrAgreementId, 'Only a CMR truck carries a CMR agreement'); return; }
    rule(body.cmrAgreementId, 'Choose the CMR agreement this paddy is for');
    const a = mill.cmrAgreements.find((x) => x.id === body.cmrAgreementId); rule(a, `Unknown CMR agreement ${body.cmrAgreementId}`);
    rule(a.status === 'OPEN', 'This CMR agreement is closed; choose an open agreement');
    rule(received(mill, a) < a.allottedMt, `The agreement's paddy allotment (${a.allottedMt} MT) is fully received`);
  };
}

function received(mill, a) {
  const weighed = [...mill.tokens.values()].filter((t) => t.cmrAgreementId === a.id && !['REJECTED', 'CANCELLED'].includes(t.stage)).map((t) => {
    const g = t.weighments.find((w) => w.kind === 'GROSS'), tr = t.weighments.find((w) => w.kind === 'TARE');
    return g && tr ? (g.kg - tr.kg) / 1000 : 0; }).reduce((s, x) => s + x, 0);
  return r3(a.openingMt + weighed);
}

function row(mill, a) {
  const acks = mill.cmrAcks.filter((k) => k.agreementId === a.id);
  const rec = received(mill, a), due = r3((rec * a.outturnPct) / 100);
  const accepted = r3(acks.filter((k) => k.result === 'ACCEPTED').reduce((s, k) => s + k.riceMt, 0)), pending = r3(acks.filter((k) => k.result === 'PENDING').reduce((s, k) => s + k.riceMt, 0));
  const balance = Math.max(0, r3(due - accepted)), daysLeft = Math.round((Date.parse(a.deadline) - Date.parse(istDay())) / 864e5);
  const capacity = (120 * a.outturnPct) / 100, pace = daysLeft > 0 ? r3(balance / daysLeft) : balance, shortfall = daysLeft > 0 ? Math.max(0, r3(balance - capacity * daysLeft)) : balance;
  const risk = shortfall > 0 ? 'HIGH' : pace > capacity * 0.85 ? 'MEDIUM' : 'LOW';
  return { id: a.id, season: a.season, agency: a.agency, riceType: a.riceType, allottedMt: a.allottedMt, outturnPct: a.outturnPct, frkRatio: a.frkRatio, frkTolerancePct: a.frkTolerancePct,
    deadline: a.deadline, status: a.status, closeReason: a.closeReason, receivedMt: rec, acceptedMt: accepted, pendingMt: pending,
    rejectedToRedeliver: acks.filter((k) => k.result === 'REJECTED' && !mill.cmrAcks.some((x) => x.redeliveryOf === k.id)).length, riceDueMt: due, balanceMt: balance,
    ...(a.status === 'OPEN' ? { risk, daysLeft, requiredPaceMtPerDay: pace, projectedShortfallMt: shortfall } : {}) };
}

/** Agreement rows as the CMR screen shows them (used by the owner's report alerts too). */
export const cmrRows = (mill) => (mill.cmrAgreements ?? []).map((a) => row(mill, a));

export function cmrRoute({ p, m, body, ctx, mill, rule, need, Problem }) {
  let r;
  const find = (id) => { const a = mill.cmrAgreements.find((x) => x.id === id); if (!a) throw new Problem(404, `CMR agreement ${id} not found`); return a; };
  const move = (location, item, qty) => { let s = mill.stock.find((x) => x.location === location && x.item === item);
    if (!s) { s = { location, item, qty_mt: 0, bags: 0, last_movement_at: new Date().toISOString() }; mill.stock.push(s); }
    rule(s.qty_mt + qty >= -1e-9, `Not enough stock: ${s.qty_mt.toFixed(3)} MT of ${item} at ${location}, ${(-qty).toFixed(3)} requested`); s.qty_mt = r3(s.qty_mt + qty); s.last_movement_at = new Date().toISOString(); };
  if (p === '/api/v1/cmr/agreements' && m === 'GET') { need(ctx, VIEW); return mill.cmrAgreements.map((a) => row(mill, a)).sort((x, y) => (x.status === y.status ? x.deadline.localeCompare(y.deadline) : x.status === 'OPEN' ? -1 : 1)); }
  if (p === '/api/v1/cmr/control-tower' && m === 'GET') { need(ctx, VIEW); return mill.cmrAgreements.filter((a) => a.status === 'OPEN').map((a) => { const x = row(mill, a);
    return { agreementId: a.id, season: a.season, agency: a.agency, riceType: a.riceType, obligation: { paddyReceivedMt: x.receivedMt, outturnPct: a.outturnPct, deliveredAcceptedMt: x.acceptedMt, deadline: a.deadline, riceCapacityMtPerDay: (120 * a.outturnPct) / 100 },
      position: { riceDueMt: x.riceDueMt, balanceMt: x.balanceMt, daysLeft: x.daysLeft, requiredPaceMtPerDay: x.requiredPaceMtPerDay, projectedShortfallMt: x.projectedShortfallMt, risk: x.risk } }; }); }
  if (p === '/api/v1/cmr/agreements' && m === 'POST') {
    need(ctx, APPROVE); const rt = String(body.riceType ?? '').toUpperCase();
    rule(body.season?.trim(), 'Give the season, for example Kharif 2025-26'); rule(body.agency?.trim(), 'Give the agency (FCI or the state civil supplies corporation)');
    rule(['RAW', 'BOILED'].includes(rt), 'Rice type must be RAW or BOILED'); rule(body.paddyAllottedMt > 0, 'Paddy allotted must be positive');
    rule(body.outturnPct >= 50 && body.outturnPct <= 75, 'Outturn must be between 50% and 75% (usually 67% for raw rice, 68% for boiled)'); rule(body.deadline, 'Give the delivery deadline');
    rule(!mill.cmrAgreements.some((a) => a.status === 'OPEN' && a.season === body.season.trim() && a.agency === body.agency.trim() && a.riceType === rt), `There is already an open ${rt.toLowerCase()} rice agreement with ${body.agency.trim()} for ${body.season.trim()}`);
    const a = { id: randomUUID(), season: body.season.trim(), agency: body.agency.trim(), riceType: rt, allottedMt: body.paddyAllottedMt, outturnPct: body.outturnPct, frkRatio: body.frkRiceKgPerKernelKg ?? null,
      frkTolerancePct: body.frkTolerancePct ?? 5, deadline: body.deadline, status: 'OPEN', closeReason: null, openingMt: body.openingReceivedMt ?? 0 };
    mill.cmrAgreements.push(a); return { id: a.id };
  }
  if ((r = p.match(/^\/api\/v1\/cmr\/agreements\/([^/]+)\/close$/)) && m === 'POST') {
    need(ctx, APPROVE); const a = find(r[1]); const x = row(mill, a);
    rule(a.status === 'OPEN', 'This agreement is already closed'); rule(x.pendingMt === 0, 'Record the depot\'s result for every note before closing');
    rule(x.balanceMt === 0 || (body?.reason ?? '').trim().length >= 10, `${x.balanceMt} MT is still owed; give the reason for closing (at least 10 characters)`);
    Object.assign(a, { status: 'CLOSED', closeReason: body?.reason?.trim() || null }); return { id: a.id, status: 'CLOSED' };
  }
  if ((r = p.match(/^\/api\/v1\/cmr\/agreements\/([^/]+)\/deliveries$/)) && m === 'GET') {
    need(ctx, VIEW); find(r[1]);
    return mill.cmrAcks.filter((k) => k.agreementId === r[1]).sort((x, y) => y.deliveredOn.localeCompare(x.deliveredOn) || y.ackNo.localeCompare(x.ackNo)).map((k) => ({ ...k,
      lotNo: k.lotId ? mill.lots?.get(k.lotId)?.lotNo ?? null : null, redeliveredAs: mill.cmrAcks.find((x) => x.redeliveryOf === k.id)?.ackNo ?? null,
      redeliveryOfAck: k.redeliveryOf ? mill.cmrAcks.find((x) => x.id === k.redeliveryOf)?.ackNo ?? null : null }));
  }
  if (p === '/api/v1/cmr/deliveries' && m === 'POST') {
    need(ctx, WORK); const a = find(body.agreementId); rule(a.status === 'OPEN', 'This CMR agreement is closed');
    const ack = String(body.ackNo ?? '').trim(); rule(ack, 'Give the acknowledgement (ACK) number from the depot');
    rule(!mill.cmrAcks.some((k) => k.ackNo === ack), `Acknowledgement ${ack} is already recorded`);
    rule(body.depot?.trim(), 'Give the depot'); const lorry = vehicle(body.lorryNo); rule(lorry, `'${String(body.lorryNo ?? '').trim()}' is not a vehicle registration number (for example PB 10 AB 4521)`);
    rule(body.bags > 0, 'Give the number of bags'); rule(String(body.item ?? '').toUpperCase().startsWith('CUSTODY-RICE-'), 'CMR rice is delivered from custody rice stock (CUSTODY-RICE-…)');
    rule(body.location, 'Choose where the rice is loaded from'); rule(body.lotId, 'Choose the lot, so QC release and traceability are kept');
    const lot = mill.lots?.get(body.lotId); rule(lot, `Unknown lot ${body.lotId}`);
    const st = mill.qcState?.(lot.id) ?? 'NOT_TESTED'; rule(['RELEASED', 'RELEASED_UNDER_CONCESSION'].includes(st), `Lot ${lot.lotNo} is not released by QC (${st}); it cannot be dispatched`);
    if (body.redeliveryOf) { const rej = mill.cmrAcks.find((k) => k.id === body.redeliveryOf); rule(rej && rej.result === 'REJECTED', 'Only a rejected note can be re-delivered');
      rule(!mill.cmrAcks.some((k) => k.redeliveryOf === rej.id), 'This rejected note has already been re-delivered'); }
    const x = row(mill, a); rule(body.riceMt > 0, 'Rice delivered must be positive');
    const left = r3(x.riceDueMt - x.acceptedMt - x.pendingMt); rule(body.riceMt <= left, `Only ${Math.max(0, left)} MT is still owed on this agreement (rice due less delivered and pending at the depot)`);
    if (a.frkRatio) { const need = r3((body.riceMt * 1000) / a.frkRatio), tol = (need * a.frkTolerancePct) / 100;
      rule(body.frkKg != null && Math.abs(body.frkKg - need) <= tol + 1e-9, `FRK for ${body.riceMt} MT rice should be ${need} kg (within ${a.frkTolerancePct}%); ${body.frkKg == null ? 'none' : body.frkKg + ' kg'} recorded`);
      rule(body.frkLocation, 'Choose where the FRK kernels are taken from'); }
    move(body.location, body.item, -body.riceMt); if (a.frkRatio && body.frkKg > 0) move(body.frkLocation, 'FRK', -body.frkKg / 1000);
    const k = { id: randomUUID(), agreementId: a.id, ackNo: ack, depot: body.depot.trim(), lorryNo: lorry, bags: body.bags, riceMt: body.riceMt, frkKg: body.frkKg ?? null, deliveredOn: body.deliveredOn || istDay(),
      result: 'PENDING', resultReason: null, resultBy: null, item: body.item, location: body.location, lotId: body.lotId, createdBy: ctx.user, redeliveryOf: body.redeliveryOf || null };
    mill.cmrAcks.push(k); return { id: k.id, ackNo: ack, result: 'PENDING' };
  }
  if ((r = p.match(/^\/api\/v1\/cmr\/deliveries\/([^/]+)\/result$/)) && m === 'POST') {
    need(ctx, WORK); const k = mill.cmrAcks.find((x) => x.id === r[1]); if (!k) throw new Problem(404, `Note ${r[1]} not found`);
    rule(k.result === 'PENDING', 'The depot result for this note is already recorded'); const res = String(body.result ?? '').toUpperCase();
    rule(['ACCEPTED', 'REJECTED'].includes(res), 'The depot result is ACCEPTED or REJECTED');
    if (res === 'REJECTED') rule((body.reason ?? '').trim().length >= 5, 'Give the depot\'s reason for rejecting');
    Object.assign(k, { result: res, resultReason: body.reason?.trim() || null, resultBy: ctx.user });
    if (res === 'REJECTED' && k.location) move(k.location, k.item, k.riceMt);
    return { id: k.id, result: res };
  }
  return undefined;
}
