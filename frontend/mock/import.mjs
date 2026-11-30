// Spreadsheet imports for the mock API, same contract and rules as the Spring API (ImportService): every row checked,
// problems by spreadsheet row (header = row 1), nothing written unless all rows are clean.
import { randomUUID } from 'node:crypto';

const KINDS = ['FARMER', 'BROKER', 'TRADER', 'SUPPLIER', 'TRANSPORTER', 'AGENCY'];
const APPROVE = { parties: ['OWNER', 'MILL_MANAGER', 'PURCHASE_MANAGER'], customers: ['OWNER', 'MILL_MANAGER'], workers: ['OWNER', 'MILL_MANAGER'], 'opening-stock': ['OWNER', 'MILL_MANAGER', 'STORE_MANAGER'] };
const v = (r, k) => (r[k] ?? '').trim() || null;
const mobile = (p) => { if (!p) return null; const m = p.replace(/[\s-]/g, '').replace(/^(\+91|91|0)(?=\d{10}$)/, ''); if (!/^[6-9]\d{9}$/.test(m)) throw new Error(`'${p}' is not a 10-digit Indian mobile number`); return m; };
const number = (r, k, label) => { const s = v(r, k); if (s == null) return null; const n = Number(s.replace(/,/g, '')); if (Number.isNaN(n)) throw new Error(`${label} '${s}' is not a number`); return n; };
const GSTIN = /^\d{2}[A-Z]{5}\d{4}[A-Z][1-9A-Z]Z[0-9A-Z]$/, PAN = /^[A-Z]{5}\d{4}[A-Z]$/;

function run(kind, body, commit, ctx, mill, prepare) {
  const rows = body.rows ?? [];
  if (!rows.length) throw Object.assign(new Error('The file has no rows under the header'), { status: 422 });
  if (rows.length > 2000) throw Object.assign(new Error('At most 2000 rows at a time; split the file'), { status: 422 });
  const problems = [], writes = [], seen = new Map();
  rows.forEach((r, i) => {
    const row = i + 2;
    try { const p = prepare(r); if (seen.has(p.key)) throw new Error(`Same as row ${seen.get(p.key)}`); seen.set(p.key, row); writes.push(p.write); }
    catch (e) { problems.push({ row, message: e.message }); }
  });
  if (!commit || problems.length) return { kind, rows: rows.length, imported: false, problems };
  writes.forEach((w) => w());
  mill.audit?.(ctx.user, `import.${kind.toLowerCase()}`, body.fileName ?? null, null, `${rows.length} rows`, null);
  return { kind, rows: rows.length, imported: true, problems: [] };
}

export function importRoute({ p, m, url, body, ctx, mill, need, Problem }) {
  const r = p.match(/^\/api\/v1\/import\/(parties|customers|workers|opening-stock)$/);
  if (!r || m !== 'POST') return undefined;
  need(ctx, APPROVE[r[1]]);
  const commit = url.searchParams.get('commit') === 'true';
  try {
    if (r[1] === 'parties') return run('PARTIES', body, commit, ctx, mill, (x) => {
      const kind = v(x, 'kind')?.toUpperCase(), name = v(x, 'name')?.replace(/\s+/g, ' ');
      if (!KINDS.includes(kind)) throw new Error('Party type must be one of FARMER, BROKER, TRADER, SUPPLIER, TRANSPORTER, AGENCY');
      if (!name) throw new Error('Give the party name');
      const phone = mobile(v(x, 'mobile')), pan = v(x, 'pan')?.toUpperCase() ?? null, gstin = v(x, 'gstin')?.toUpperCase() ?? null;
      if (pan && !PAN.test(pan)) throw new Error(`PAN ${pan} is not valid`);
      if (gstin && !GSTIN.test(gstin)) throw new Error(`GSTIN ${gstin} is not valid`);
      if (mill.parties.some((y) => y.kind === kind && y.name.toLowerCase() === name.toLowerCase())) throw new Error(`There is already a ${kind.toLowerCase()} named ${name}`);
      return { key: kind + '|' + name.toLowerCase(), write: () => mill.parties.push({ id: randomUUID(), kind, name, phone, pan, gstin, address: v(x, 'address'), active: true, createdAt: new Date().toISOString() }) };
    });
    if (r[1] === 'customers') return run('CUSTOMERS', body, commit, ctx, mill, (x) => {
      const name = v(x, 'name')?.replace(/\s+/g, ' '); if (!name) throw new Error("Give the customer's name");
      const gstin = v(x, 'gstin')?.toUpperCase() ?? null; if (gstin && !GSTIN.test(gstin)) throw new Error(`GSTIN ${gstin} is not valid`);
      const state = v(x, 'state_code') ?? gstin?.slice(0, 2); if (!state || !/^\d{2}$/.test(state)) throw new Error('Give the two-digit GST state code (for example 36 for Telangana)');
      if (gstin && !gstin.startsWith(state)) throw new Error(`The GSTIN belongs to state ${gstin.slice(0, 2)}, not ${state}`);
      const limit = number(x, 'credit_limit', 'Credit limit'); if (limit != null && limit < 0) throw new Error('Credit limit cannot be negative');
      if (mill.customers.some((c) => c.name.toLowerCase() === name.toLowerCase())) throw new Error(`There is already a customer named ${name}`);
      const phone = mobile(v(x, 'mobile'));
      return { key: name.toLowerCase(), write: () => mill.customers.push({ id: randomUUID(), name, gstin, stateCode: state, creditLimitInr: limit, phone, address: v(x, 'address') }) };
    });
    if (r[1] === 'workers') {
      const leaders = new Set(mill.workers.filter((w) => w.leader).map((w) => mill.gangs.find((g) => g.id === w.gangId)?.name.toLowerCase()));
      return run('WORKERS', body, commit, ctx, mill, (x) => {
        const kind = v(x, 'kind')?.toUpperCase(), name = v(x, 'name'), code = v(x, 'code')?.toUpperCase().replace(/\s+/g, '-');
        if (!name) throw new Error("Give the worker's name");
        if (!['PERMANENT', 'CASUAL', 'HAMALI'].includes(kind)) throw new Error('A worker is PERMANENT, CASUAL or HAMALI');
        const rate = number(x, 'daily_rate', 'Daily rate'); if (kind !== 'HAMALI' && !(rate > 0)) throw new Error('Give the daily rate for a permanent or casual worker');
        if (!code || !/^[A-Z0-9][A-Z0-9-]{0,15}$/.test(code)) throw new Error('Worker code: letters, digits and dashes, for example W-101');
        if (mill.workers.some((w) => w.code === code)) throw new Error(`Worker ${code} already exists`);
        const gang = v(x, 'gang'); if (kind === 'HAMALI' && !gang) throw new Error('A hamali worker belongs to a gang');
        const leader = ['yes', 'y', 'true', '1'].includes((v(x, 'leader') ?? '').toLowerCase());
        if (leader && !gang) throw new Error('Only a gang member can lead a gang');
        if (leader && leaders.has(gang.toLowerCase())) throw new Error(`Gang ${gang} already has a leader`); if (leader) leaders.add(gang.toLowerCase());
        return { key: code, write: () => {
          let g = gang ? mill.gangs.find((y) => y.name.toLowerCase() === gang.toLowerCase()) : null;
          if (gang && !g) { g = { id: randomUUID(), name: gang, active: true }; mill.gangs.push(g); }
          mill.workers.push({ id: randomUUID(), code, name, kind, dailyRate: kind === 'HAMALI' ? null : rate, gangId: g?.id ?? null, leader, uan: v(x, 'uan'), esiNo: v(x, 'esi_no'), mobile: v(x, 'mobile'), active: true });
        } };
      });
    }
    const codes = new Map((mill.locations ?? []).filter((l) => l.active !== false).map((l) => [l.code.toLowerCase(), l]));
    const free = new Map([...codes.values()].map((l) => [l.code, l.capacityMt == null ? null : l.capacityMt - mill.stock.filter((s) => s.location === l.code).reduce((a, s) => a + s.qty_mt, 0)]));
    return run('OPENING_STOCK', body, commit, ctx, mill, (x) => {
      const loc = codes.get((v(x, 'location') ?? '').toLowerCase()); if (!loc) throw new Error(`Location '${v(x, 'location') ?? ''}' is not a location of this plant; add it under Inventory first`);
      const item = v(x, 'item')?.toUpperCase().replace(/\s+/g, '-'); if (!item) throw new Error('Give the item, for example PADDY-1121 or RICE-HEAD-1121');
      const qty = number(x, 'qty_mt', 'Quantity'); if (!(qty > 0)) throw new Error('Quantity (MT) must be more than zero');
      const bags = number(x, 'bags', 'Bags'); if (bags != null && (bags <= 0 || !Number.isInteger(bags))) throw new Error('Bags must be a whole number above zero');
      if ((mill.ledger ?? []).some((e) => e.location === loc.code && e.item === item && e.movement === 'OPENING' && e.reference !== 'opening')) throw new Error(`${item} at ${loc.code} already has an opening balance`);
      const f = free.get(loc.code); if (f != null) { free.set(loc.code, f - qty); if (f - qty < 0) throw new Error(`${loc.code} holds at most ${loc.capacityMt} MT; this row takes it over`); }
      return { key: loc.code.toLowerCase() + '|' + item, write: () => {
        let row = mill.stock.find((s) => s.location === loc.code && s.item === item);
        if (!row) { row = { location: loc.code, item, qty_mt: 0, bags: 0, last_movement_at: new Date().toISOString() }; mill.stock.push(row); }
        row.qty_mt += qty; row.bags += bags ?? 0;
        mill.ledger?.push({ id: mill.ledger.length + 1, location: loc.code, item, movement: 'OPENING', qtyMt: qty, bags, reference: 'Opening balance (import)', lotRef: null, transferRef: null, at: new Date().toISOString() });
      } };
    });
  } catch (e) { if (e.status) throw new Problem(e.status, e.message); throw e; }
}
