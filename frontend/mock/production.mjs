// Production lots and weighbridge devices for the mock API. Same contract and rules as the Spring API:
// outputs never exceed input, custody (government) material never shares a lot with own material, stock never
// goes negative, outside-tolerance close needs an approver's reason, reversals and reopen need approvers.
import { randomUUID } from 'node:crypto';

const PRODUCTION_WORK = ['OWNER', 'MILL_MANAGER', 'PRODUCTION_MANAGER'];
const PRODUCTION_VIEW = [...PRODUCTION_WORK, 'QC_MANAGER'];
const APPROVERS = PRODUCTION_WORK;
const PREFIX = { MILLING: 'MILL', PARBOIL: 'PARB', SORTEX: 'SRTX', PACKING: 'PACK' };
const FRACTIONS = ['HEAD_RICE', 'BROKEN', 'REJECTION', 'BRAN', 'HUSK', 'MOISTURE_LOSS', 'OTHER'];
const TOLERANCE = 1.0;
const r2 = (n) => Math.round(n * 100) / 100;
const r3 = (n) => Math.round(n * 1000) / 1000;

const itemFor = (f, variety, custody) => {
  const v = (variety || 'UNSPECIFIED').trim().toUpperCase().replace(/\s+/g, '-');
  const base = { HEAD_RICE: `RICE-HEAD-${v}`, BROKEN: 'RICE-BROKEN', REJECTION: 'RICE-REJECTION', BRAN: 'BRAN', HUSK: 'HUSK', OTHER: 'OTHER' }[f];
  return base ? (custody ? `CUSTODY-${base}` : base) : null;
};
const balance = (l) => {
  if (!(l.inputKg > 0)) return null;
  const outs = Object.entries(l.outputsKg); const total = outs.reduce((a, [, kg]) => a + kg, 0);
  const rice = outs.filter(([f]) => ['HEAD_RICE', 'BROKEN', 'REJECTION'].includes(f)).reduce((a, [, kg]) => a + kg, 0);
  const pct = (x) => r2((x * 100) / l.inputKg); const unaccountedPct = pct(l.inputKg - total);
  return { headRiceYieldPct: pct(l.outputsKg.HEAD_RICE ?? 0), totalRiceOutturnPct: pct(rice), unaccountedKg: r3(l.inputKg - total), unaccountedPct, exception: Math.abs(unaccountedPct) > TOLERANCE };
};
const view = (l) => ({ id: l.id, lotNo: l.lotNo, kind: l.kind, status: l.status, custody: l.custody, inputKg: l.inputKg, outputsKg: l.outputsKg, version: l.version, balance: balance(l) });

export function seedProduction(mill) {
  mill.lots = new Map(); mill.links = []; mill.moveSeq = 1;
  mill.devices = [{ code: 'WB-1', kind: 'WEIGHBRIDGE', plant: mill.plant.code, lastSeenAt: new Date().toISOString(), revoked: false }];
  const l = { id: randomUUID(), lotNo: `MILL-${mill.plant.code}-0001`, kind: 'MILLING', variety: 'BPT5204', machine: 'Line 1', status: 'CLOSED', custody: false, plannedMt: 40,
    inputKg: 40000, outputsKg: { HEAD_RICE: 20600, BROKEN: 5300, REJECTION: 600, BRAN: 3800, HUSK: 8500, MOISTURE_LOSS: 1150 }, version: 8, movements: [],
    openedAt: new Date(Date.now() - 3 * 864e5).toISOString(), openedBy: 'production', closedAt: new Date(Date.now() - 2 * 864e5).toISOString(), closedBy: 'production', closeReason: null };
  l.closeResult = { ...balance(l), tolerancePct: TOLERANCE };
  mill.lots.set(l.id, l);
}

export function productionRoute({ p, m, url, body, ctx, mill, rule, need, Problem }) {
  let r;
  const stockRow = (location, item) => mill.stock.find((s) => s.location === location && s.item === item);
  const move = (location, item, deltaMt) => {
    let row = stockRow(location, item);
    if (!row) { row = { location, item, qty_mt: 0, bags: 0, last_movement_at: new Date().toISOString() }; mill.stock.push(row); }
    rule(row.qty_mt + deltaMt >= -1e-9, `Not enough stock: ${row.qty_mt.toFixed(3)} MT of ${item} at ${location}, ${(-deltaMt).toFixed(3)} requested`);
    row.qty_mt = r3(row.qty_mt + deltaMt); row.last_movement_at = new Date().toISOString();
  };
  const lotOf = (id) => { const l = mill.lots.get(id); if (!l) throw new Problem(404, `Production lot ${id} not found`); return l; };
  const approver = () => ctx.roles.some((x) => APPROVERS.includes(x));
  const requireOpen = (l) => rule(l.status === 'OPEN', `Lot ${l.lotNo} is closed; reopen it to make a correction`);
  const record = (l, mv) => { l.movements.push({ id: mill.moveSeq++, actor: ctx.user, at: new Date().toISOString(), reason: null, reverses: null, location: null, item: null, fraction: null, ...mv }); l.version++; };
  const lineage = (lotNo, dir) => { const seen = new Set(); const q = [lotNo]; while (q.length) { const n = q.shift(); for (const e of mill.links) { const [a, b] = dir === 'up' ? [e.child, e.parent] : [e.parent, e.child]; if (a === n && !seen.has(b)) { seen.add(b); q.push(b); } } } return [...seen]; };

  if (p === '/api/v1/devices' && m === 'GET') { need(ctx, ['OWNER', 'MILL_MANAGER', 'GATE_WATCHMAN', 'WEIGHBRIDGE_OPERATOR', 'PURCHASE_MANAGER', 'QC_MANAGER', 'STORE_MANAGER']); return mill.devices.map((d) => ({ ...d })); }
  if (p === '/api/v1/devices/weighbridges' && m === 'POST') {
    need(ctx, ['OWNER']); rule(/^[A-Za-z0-9-]{1,32}$/.test(body.code ?? ''), 'Some fields are missing or invalid'); rule(body.plantId === mill.plant.id, 'Unknown plant');
    const key = [...crypto.getRandomValues(new Uint8Array(32))].map((b) => b.toString(16).padStart(2, '0')).join('');
    const d = mill.devices.find((x) => x.code === body.code);
    if (d) d.revoked = false; else mill.devices.push({ code: body.code, kind: 'WEIGHBRIDGE', plant: mill.plant.code, lastSeenAt: null, revoked: false });
    return { code: body.code, deviceKey: key, note: 'Shown once.' };
  }
  if ((r = p.match(/^\/api\/v1\/devices\/weighbridges\/([^/]+)\/revoke$/)) && m === 'POST') {
    need(ctx, ['OWNER']); rule(body?.reason?.trim(), 'A reason is required to revoke a weighbridge key');
    const d = mill.devices.find((x) => x.code === decodeURIComponent(r[1]) && !x.revoked); rule(d, `No active key for weighbridge ${decodeURIComponent(r[1])}`);
    d.revoked = true; return { code: d.code, revoked: true };
  }

  if ((r = p.match(/^\/api\/v1\/production\/plants\/([^/]+)\/lots$/))) {
    need(ctx, PRODUCTION_VIEW); rule(r[1] === mill.plant.id, 'Unknown plant');
    const status = url.searchParams.get('status');
    return [...mill.lots.values()].filter((l) => !status || l.status === status).sort((a, b) => b.openedAt.localeCompare(a.openedAt))
      .map((l) => ({ id: l.id, lotNo: l.lotNo, kind: l.kind, variety: l.variety, machine: l.machine, status: l.status, custody: l.custody, plannedMt: l.plannedMt, inputKg: l.inputKg,
        headRiceKg: l.outputsKg.HEAD_RICE ?? 0, openedAt: l.openedAt, closedAt: l.closedAt, massBalanceException: l.closeResult ? l.closeResult.exception : null }));
  }
  if (p === '/api/v1/production/lots' && m === 'POST') {
    need(ctx, PRODUCTION_WORK); rule(body.plantId === mill.plant.id, 'Unknown plant');
    rule(PREFIX[body.kind], 'Production step must be one of PARBOIL, MILLING, SORTEX, PACKING');
    const prefix = `${PREFIX[body.kind]}-${mill.plant.code}-`;
    const n = Math.max(0, ...[...mill.lots.values()].filter((l) => l.lotNo.startsWith(prefix)).map((l) => Number(l.lotNo.slice(prefix.length)))) + 1;
    const l = { id: randomUUID(), lotNo: prefix + String(n).padStart(4, '0'), kind: body.kind, variety: body.variety ?? null, machine: body.machine ?? null, status: 'OPEN', custody: null,
      plannedMt: body.plannedMt ?? null, inputKg: 0, outputsKg: {}, version: 0, movements: [], openedAt: new Date().toISOString(), openedBy: ctx.user, closedAt: null, closedBy: null, closeReason: null, closeResult: null };
    mill.lots.set(l.id, l); return view(l);
  }
  if ((r = p.match(/^\/api\/v1\/production\/lots\/([^/]+)$/)) && m === 'GET') {
    need(ctx, PRODUCTION_VIEW); const l = lotOf(r[1]);
    return { ...view(l), variety: l.variety, machine: l.machine, plannedMt: l.plannedMt, plant: mill.plant.code, openedAt: l.openedAt, openedBy: l.openedBy, closedAt: l.closedAt, closedBy: l.closedBy,
      closeReason: l.closeReason, closeResult: l.closeResult, movements: l.movements, qc: [], upstream: lineage(l.lotNo, 'up'), downstream: lineage(l.lotNo, 'down') };
  }
  if (!(r = p.match(/^\/api\/v1\/production\/lots\/([^/]+)\/(inputs|outputs|reversals|close|reopen)$/)) || m !== 'POST') return undefined;
  const l = lotOf(r[1]); const action = r[2];
  if (action === 'reversals' || action === 'reopen') need(ctx, APPROVERS); else need(ctx, PRODUCTION_WORK);

  if (action === 'inputs') {
    requireOpen(l); rule(body.kg > 0, 'Input quantity must be positive'); rule(body.location && body.item, 'Choose the location and item to issue from');
    const custody = /^CUSTODY-/i.test(body.item);
    rule(l.custody == null || l.custody === custody, `Lot ${l.lotNo} holds ${l.custody ? 'government (custody)' : "the mill's own"} material; ${custody ? 'custody' : 'own'} material must go into a separate lot`);
    if (body.sourceLotId) {
      const src = lotOf(body.sourceLotId);
      rule(mill.qcState?.(src.id) !== 'HELD', 'The source lot failed QC and is on hold; it moves on after a passing re-test or a concession');
      rule(src.lotNo !== l.lotNo && !lineage(l.lotNo, 'down').includes(src.lotNo), `Link ${src.lotNo} -> ${l.lotNo} would create a cycle`);
      mill.links.push({ parent: src.lotNo, child: l.lotNo });
    }
    move(body.location, body.item, -body.kg / 1000);
    l.custody = custody; l.inputKg = r3(l.inputKg + body.kg); record(l, { kind: 'INPUT', kg: body.kg, location: body.location, item: body.item });
    return view(l);
  }
  if (action === 'outputs') {
    requireOpen(l); rule(FRACTIONS.includes(body.fraction), 'Fraction must be one of HEAD_RICE, BROKEN, REJECTION, BRAN, HUSK, MOISTURE_LOSS, OTHER');
    rule(body.kg > 0, 'Output quantity must be positive'); rule(l.inputKg > 0, `Issue material into lot ${l.lotNo} before recording output`);
    const total = Object.values(l.outputsKg).reduce((a, b) => a + b, 0) + body.kg;
    rule(total <= l.inputKg, `Outputs of lot ${l.lotNo} would be ${total} kg, more than the ${l.inputKg} kg issued in; check the entry or issue more material`);
    let item = itemFor(body.fraction, l.variety, l.custody);
    if (body.item) {   // a catalogue grade instead of the standard item (as OutputItems.fits)
      const code = String(body.item).trim().toUpperCase(), c = (mill.items ?? []).find((i) => i.code === code && i.active !== false);
      rule(!l.custody, "A custody lot's output stays custody rice; it does not take a grade");
      rule(c, `${code} is not in the item catalogue; add it under Items and grades`);
      const fits = { HEAD_RICE: ['RICE'], BROKEN: ['BROKEN'], REJECTION: ['BROKEN'], BRAN: ['BYPRODUCT'], HUSK: ['BYPRODUCT'], OTHER: ['OTHER', 'BYPRODUCT'] }[body.fraction] ?? [];
      rule(fits.includes(c.kind), `${code} is a ${c.kind.toLowerCase()} item and cannot record ${body.fraction.toLowerCase().replace('_', ' ')}`);
      item = code;
    }
    if (item) { rule(body.location, `Choose where the ${body.fraction} was stored`); move(body.location, item, body.kg / 1000); }
    l.outputsKg[body.fraction] = r3((l.outputsKg[body.fraction] ?? 0) + body.kg);
    record(l, { kind: 'OUTPUT', fraction: body.fraction, kg: body.kg, location: item ? body.location : null, item });
    return view(l);
  }
  if (action === 'reversals') {
    requireOpen(l); rule(body.reason?.trim(), 'A reversal needs a reason');
    const mv = l.movements.find((x) => x.id === body.movementId); rule(mv, `Entry ${body.movementId} does not belong to lot ${l.lotNo}`);
    rule(mv.kind !== 'REVERSAL', 'A reversal cannot itself be reversed; record the correct entry instead');
    rule(!l.movements.some((x) => x.reverses === mv.id), 'This entry was already reversed');
    if (mv.kind === 'INPUT') {
      const left = l.inputKg - mv.kg; const outs = Object.values(l.outputsKg).reduce((a, b) => a + b, 0);
      rule(outs <= left, 'Reverse the outputs first: they would exceed the remaining input'); l.inputKg = r3(left);
    } else { l.outputsKg[mv.fraction] = r3(l.outputsKg[mv.fraction] - mv.kg); if (!l.outputsKg[mv.fraction]) delete l.outputsKg[mv.fraction]; }
    if (mv.item) move(mv.location, mv.item, (mv.kind === 'INPUT' ? 1 : -1) * mv.kg / 1000);
    record(l, { kind: 'REVERSAL', fraction: mv.kind === 'INPUT' ? 'INPUT' : mv.fraction, kg: mv.kg, location: mv.location, item: mv.item, reason: body.reason, reverses: mv.id });
    return view(l);
  }
  if (action === 'close') {
    requireOpen(l); rule(l.inputKg > 0, `Lot ${l.lotNo} has no input; cancel it instead of closing`);
    rule(['HEAD_RICE', 'BROKEN', 'REJECTION'].some((f) => l.outputsKg[f]), `Record the rice produced by lot ${l.lotNo} before closing it`);
    const b = balance(l);
    if (b.exception) {
      rule(approver(), `Lot ${l.lotNo} has ${b.unaccountedPct.toFixed(2)}% unaccounted; the owner, mill manager or production manager must close it with a reason`);
      rule(body?.reason?.trim(), `Lot ${l.lotNo} has ${b.unaccountedPct.toFixed(2)}% unaccounted; give the reason for the loss`);
    }
    Object.assign(l, { status: 'CLOSED', closedAt: new Date().toISOString(), closedBy: ctx.user, closeReason: b.exception ? body.reason : null, closeResult: { ...b, tolerancePct: TOLERANCE } }); l.version++;
    return view(l);
  }
  rule(l.status === 'CLOSED', `Lot ${l.lotNo} is not closed`); rule(body?.reason?.trim(), 'Reopening a lot needs a reason');
  Object.assign(l, { status: 'OPEN', closedAt: null, closedBy: null, closeReason: null, closeResult: null }); l.version++;
  return view(l);
}
