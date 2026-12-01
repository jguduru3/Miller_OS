// Godowns for the mock API, same contract and rules as the Spring API: capacity, balanced transfers that never go
// negative, counts that post within tolerance or wait for the owner / mill manager (never the counter), minimum levels.
import { randomUUID } from 'node:crypto';

const VIEW = ['OWNER', 'MILL_MANAGER', 'STORE_MANAGER', 'PRODUCTION_MANAGER', 'SALES'];
const WORK = ['OWNER', 'MILL_MANAGER', 'STORE_MANAGER', 'PRODUCTION_MANAGER'];
const MANAGE = ['OWNER', 'MILL_MANAGER', 'STORE_MANAGER'];
const APPROVERS = ['OWNER', 'MILL_MANAGER'];
const TOLERANCE_PCT = 0.5;
const r3 = (n) => Math.round(n * 1000) / 1000;
const r2 = (n) => Math.round(n * 100) / 100;
const kindOf = (c) => (/^silo/i.test(c) ? 'SILO' : /^yard/i.test(c) ? 'YARD' : /^bin/i.test(c) ? 'BIN' : 'GODOWN');

export function seedInventory(mill) {
  mill.locations = [...new Set(mill.stock.map((s) => s.location))].map((code) => ({ id: randomUUID(), code, kind: kindOf(code), capacityMt: kindOf(code) === 'SILO' ? 600 : null, active: true }));
  mill.ledger = mill.stock.map((s, i) => ({ id: i + 1, location: s.location, item: s.item, movement: 'OPENING', qtyMt: s.qty_mt, bags: s.bags, reference: 'opening', lotRef: null, transferRef: null, at: s.last_movement_at }));
  mill.counts = []; mill.minimums = []; mill.transferSeq = 1;
}

export function inventoryRoute({ p, m, url, body, ctx, mill, rule, need, Problem }) {
  let r;
  const qtyAt = (loc) => mill.stock.filter((s) => s.location === loc).reduce((a, s) => a + s.qty_mt, 0);
  const post = (location, item, movement, qtyMt, extra = {}) => {
    let row = mill.stock.find((s) => s.location === location && s.item === item);
    if (!row) { row = { location, item, qty_mt: 0, bags: 0, last_movement_at: new Date().toISOString() }; mill.stock.push(row); }
    rule(row.qty_mt + qtyMt >= -1e-9, `Not enough stock: ${row.qty_mt.toFixed(3)} MT of ${item} at ${location}, ${(-qtyMt).toFixed(3)} requested`);
    const loc = mill.locations.find((l) => l.code === location);
    if (qtyMt > 0 && loc?.capacityMt) rule(qtyAt(location) + qtyMt <= loc.capacityMt, `Location over capacity: ${location} holds ${qtyAt(location).toFixed(3)} of ${loc.capacityMt} MT, ${qtyMt} more requested`);
    row.qty_mt = r3(row.qty_mt + qtyMt); row.last_movement_at = new Date().toISOString();
    mill.ledger.push({ id: mill.ledger.length + 1, location, item, movement, qtyMt: r3(qtyMt), bags: null, reference: extra.reference ?? movement, lotRef: null, transferRef: extra.transferRef ?? null, at: new Date().toISOString() });
  };
  const plant = (id) => rule(id === mill.plant.id, 'Unknown plant');

  if ((r = p.match(/^\/api\/v1\/stock\/plants\/([^/]+)\/(locations|counts|ageing|minimums|movements)$/)) && m === 'GET') {
    need(ctx, VIEW); plant(r[1]);
    if (r[2] === 'locations') return mill.locations.map((l) => ({ ...l, qtyMt: r3(qtyAt(l.code)) }));
    if (r[2] === 'counts') { const st = url.searchParams.get('status'); return mill.counts.filter((c) => !st || c.status === st).slice().reverse(); }
    if (r[2] === 'minimums') return mill.minimums.map((x) => { const q = r3(mill.stock.filter((s) => s.item === x.item).reduce((a, s) => a + s.qty_mt, 0)); return { item: x.item, minMt: x.minMt, qtyMt: q, below: q < x.minMt }; })
      .sort((a, b) => Number(b.below) - Number(a.below));
    if (r[2] === 'movements') { const loc = url.searchParams.get('location'); return mill.ledger.filter((x) => !loc || x.location === loc).slice().reverse().slice(0, 300); }
    return mill.stock.filter((s) => s.qty_mt > 0).map((s) => {
      const days = Math.floor((Date.now() - new Date(s.last_movement_at).getTime()) / 864e5);
      return { location: s.location, item: s.item, qtyMt: s.qty_mt, upTo30: days <= 30 ? s.qty_mt : 0, d31to90: days > 30 && days <= 90 ? s.qty_mt : 0, d91to180: days > 90 && days <= 180 ? s.qty_mt : 0, over180: days > 180 ? s.qty_mt : 0, oldestDays: days };
    });
  }
  if (p === '/api/v1/stock/locations' && m === 'POST') {
    need(ctx, MANAGE); plant(body.plantId); const code = (body.code ?? '').trim(); rule(code && code.length <= 40, 'Location name is required (up to 40 characters)');
    const kind = (body.kind ?? 'GODOWN').toUpperCase(); rule(['SILO', 'GODOWN', 'YARD', 'BIN', 'OTHER'].includes(kind), 'Location type must be one of SILO, GODOWN, YARD, BIN, OTHER');
    rule(body.capacityMt == null || body.capacityMt > 0, 'Capacity must be positive, or left empty');
    rule(body.capacityMt == null || qtyAt(code) <= body.capacityMt, `${code} already holds ${qtyAt(code)} MT, more than the capacity entered`);
    const l = mill.locations.find((x) => x.code === code);
    if (l) Object.assign(l, { kind, capacityMt: body.capacityMt ?? null, active: body.active ?? true }); else mill.locations.push({ id: randomUUID(), code, kind, capacityMt: body.capacityMt ?? null, active: body.active ?? true });
    return { code, kind };
  }
  if (p === '/api/v1/stock/transfers' && m === 'POST') {
    need(ctx, WORK); plant(body.plantId);
    rule(body.from && body.to, 'Choose where the stock moves from and to'); rule(body.from.trim().toLowerCase() !== body.to.trim().toLowerCase(), 'Choose a different location to move the stock to');
    rule(body.qtyMt > 0, 'Quantity to move must be positive');
    const src = mill.stock.find((s) => s.location === body.from && s.item === body.item);
    rule(src && src.qty_mt >= body.qtyMt, `Not enough stock: ${(src?.qty_mt ?? 0).toFixed(3)} MT of ${body.item} at ${body.from}, ${Number(body.qtyMt).toFixed(3)} requested`);
    const loc = mill.locations.find((l) => l.code === body.to);
    if (loc?.capacityMt) rule(qtyAt(body.to) + body.qtyMt <= loc.capacityMt, `Location over capacity: ${body.to} holds ${qtyAt(body.to).toFixed(3)} of ${loc.capacityMt} MT, ${body.qtyMt} more requested`);
    const ref = `TR-${mill.plant.code}-${String(mill.transferSeq++).padStart(5, '0')}`;
    post(body.from, body.item, 'TRANSFER_OUT', -body.qtyMt, { transferRef: ref, reference: `${ref} to ${body.to}` });
    post(body.to, body.item, 'TRANSFER_IN', body.qtyMt, { transferRef: ref, reference: `${ref} from ${body.from}` });
    return { transferRef: ref, from: body.from, to: body.to, item: body.item, qtyMt: body.qtyMt };
  }
  if (p === '/api/v1/stock/counts' && m === 'POST') {
    need(ctx, WORK); plant(body.plantId); rule(body.physicalMt >= 0, 'Physical quantity cannot be negative');
    const row = mill.stock.find((s) => s.location === body.location && s.item === body.item); const book = row?.qty_mt ?? 0;
    const varianceMt = r3(body.physicalMt - book), variancePct = book ? r2((varianceMt * 100) / book) : 0;
    const needs = Math.abs(variancePct) > TOLERANCE_PCT; const status = needs ? 'PENDING' : 'POSTED';
    const c = { id: randomUUID(), location: body.location, item: body.item, bookMt: book, physicalMt: body.physicalMt, varianceMt, variancePct, varianceValue: r2(varianceMt * 10 * body.ratePerQuintal),
      status, countedBy: ctx.user, countedAt: new Date().toISOString(), decidedBy: null, decidedAt: null, decisionReason: null, postedMt: needs ? null : varianceMt };
    mill.counts.push(c);
    if (!needs && varianceMt) post(body.location, body.item, 'ADJUSTMENT', varianceMt, { reference: 'Count within tolerance' });
    return { id: c.id, status, bookMt: book, physicalMt: body.physicalMt, varianceMt, variancePct, varianceValue: c.varianceValue, needsOwnerApproval: needs };
  }
  if ((r = p.match(/^\/api\/v1\/stock\/counts\/([^/]+)\/decision$/)) && m === 'POST') {
    need(ctx, MANAGE); const c = mill.counts.find((x) => x.id === r[1]); if (!c) throw new Problem(404, `Count ${r[1]} not found`);
    rule(c.status === 'PENDING', 'This count has already been decided');
    rule(ctx.roles.some((x) => APPROVERS.includes(x)), 'Only the owner or mill manager can decide a count outside tolerance');
    rule(c.countedBy !== ctx.user, 'The person who counted cannot also approve the count');
    if (!body.approve) { rule(body.reason?.trim(), 'Give the reason for rejecting the count'); Object.assign(c, { status: 'REJECTED', decidedBy: ctx.user, decidedAt: new Date().toISOString(), decisionReason: body.reason.trim() }); return { id: c.id, status: 'REJECTED' }; }
    const book = mill.stock.find((s) => s.location === c.location && s.item === c.item)?.qty_mt ?? 0; const postMt = r3(c.physicalMt - book);
    if (postMt) post(c.location, c.item, 'ADJUSTMENT', postMt, { reference: `Count approved by ${ctx.user}` });
    Object.assign(c, { status: 'POSTED', decidedBy: ctx.user, decidedAt: new Date().toISOString(), decisionReason: body.reason ?? null, postedMt: postMt });
    return { id: c.id, status: 'POSTED', postedMt: postMt };
  }
  if (p === '/api/v1/stock/minimums' && m === 'POST') {
    need(ctx, MANAGE); plant(body.plantId); rule(body.item?.trim(), 'Choose the item'); rule(body.minMt >= 0, 'Minimum stock cannot be negative');
    const x = mill.minimums.find((y) => y.item === body.item.trim()); if (x) x.minMt = body.minMt; else mill.minimums.push({ item: body.item.trim(), minMt: body.minMt });
    return { item: body.item.trim(), minMt: body.minMt };
  }
  return undefined;
}
