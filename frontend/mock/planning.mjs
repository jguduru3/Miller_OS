// The item catalogue (with basmati presets) and production plans for the mock API; same contracts and rules as
// ItemService/ItemPresets and PlanService/Planning.
import { randomUUID } from 'node:crypto';

const GRADES = [['FULL', 'Full grain', 'RICE', 'whole grain'], ['TIBAR', 'Tibar', 'BROKEN', 'about 3/4 of a grain'], ['DUBAR', 'Dubar', 'BROKEN', 'about 1/2 to 3/4 of a grain'],
  ['MINI-DUBAR', 'Mini Dubar', 'BROKEN', 'about 1/2 of a grain'], ['SUPER-MONGRA', 'Super Mongra', 'BROKEN', 'about 1/3 to 1/2 of a grain'],
  ['MONGRA', 'Mongra', 'BROKEN', 'about 1/4 to 1/3 of a grain'], ['KANKI', 'Kanki (tips)', 'BROKEN', 'under 1/4 of a grain']];
const PROC = { RAW: ['', 'Raw'], STEAM: ['STEAM-', 'Steam'], GOLDEN_SELLA: ['GSELLA-', 'Golden Sella'], WHITE_SELLA: ['WSELLA-', 'White Sella'] };
const START = { A: 6, B: 14, C: 22 };
const shiftStart = (day, s) => Date.parse(`${day}T${String(START[s]).padStart(2, '0')}:00:00+05:30`);
const istNow = () => Date.now();

export function presets(variety, process, basmati) {
  const v = (variety ?? '').trim().toUpperCase().replace(/[^A-Z0-9]+/g, '-').replace(/^-|-$/g, '');
  if (!/^[A-Z0-9][A-Z0-9-]{1,15}$/.test(v)) throw new Error('Variety: letters and digits, for example 1121 or PUSA-1509');
  const tail = [{ code: 'BRAN', name: 'Rice bran', kind: 'BYPRODUCT', hsn: '2302' }, { code: 'HUSK', name: 'Rice husk', kind: 'BYPRODUCT', hsn: '1213' }];
  if (basmati === false) return [{ code: `PADDY-${v}`, name: `${v} paddy`, kind: 'PADDY', variety: v, hsn: '100610' },
    { code: `RICE-HEAD-${v}`, name: `${v} head rice`, kind: 'RICE', variety: v, grade: 'Head rice', lengthBand: 'whole grain', hsn: '100630' },
    { code: 'RICE-BROKEN', name: 'Broken rice', kind: 'BROKEN', grade: 'Broken', lengthBand: 'under 3/4 of a grain', hsn: '100640' }, ...tail];
  const p = PROC[(process ?? 'RAW').toUpperCase()]; if (!p) throw new Error('Process is RAW, STEAM, GOLDEN_SELLA or WHITE_SELLA');
  return [{ code: `PADDY-${v}`, name: `${v} paddy`, kind: 'PADDY', variety: v, hsn: '100610' },
    ...GRADES.map(([g, n, k, band]) => ({ code: `RICE-${v}-${p[0]}${g}`, name: `${v} ${p[1]} ${n}`, kind: k, variety: v, grade: n, lengthBand: band, hsn: k === 'RICE' ? '100630' : '100640' })), ...tail];
}

export function seedPlanning(mill) { mill.items = []; mill.plans = []; }

export function planningRoute({ p, m, url, body, ctx, mill, rule, need }) {
  const APPROVE = ['OWNER', 'MILL_MANAGER', 'STORE_MANAGER'], PLAN = ['OWNER', 'MILL_MANAGER', 'PRODUCTION_MANAGER'];
  if (p === '/api/v1/items' && m === 'GET') return [...mill.items].sort((a, b) => ['PADDY', 'RICE', 'BROKEN', 'BYPRODUCT', 'OTHER'].indexOf(a.kind) - ['PADDY', 'RICE', 'BROKEN', 'BYPRODUCT', 'OTHER'].indexOf(b.kind) || a.code.localeCompare(b.code));
  if (p === '/api/v1/items/presets' && m === 'POST') {
    need(ctx, APPROVE);
    let list; try { list = presets(body.variety, body.process, body.basmati); } catch (e) { rule(false, e.message); }
    let added = 0; for (const x of list) if (!mill.items.some((i) => i.code === x.code)) { mill.items.push({ variety: null, grade: null, lengthBand: null, active: true, ...x }); added++; }
    mill.audit?.(ctx.user, 'items.preset', body.variety, null, `${added} items added`, null);
    return { added, kept: list.length - added };
  }
  if (p === '/api/v1/items' && m === 'PUT') {
    need(ctx, APPROVE);
    const code = (body.code ?? '').trim().toUpperCase().replace(/\s+/g, '-');
    rule(/^[A-Z0-9][A-Z0-9-]{1,39}$/.test(code), 'Item code: letters, digits and dashes, for example RICE-1121-DUBAR');
    rule(['PADDY', 'RICE', 'BROKEN', 'BYPRODUCT', 'OTHER'].includes((body.kind ?? '').toUpperCase()), 'Kind is PADDY, RICE, BROKEN, BYPRODUCT or OTHER');
    rule((body.name ?? '').trim().length >= 2, "Give the item's name");
    const hsn = (body.hsn ?? '').replace(/\s/g, '') || null; rule(!hsn || /^\d{4,8}$/.test(hsn), 'HSN is 4 to 8 digits');
    const item = { code, name: body.name.trim(), kind: body.kind.toUpperCase(), variety: body.variety || null, grade: body.grade || null, lengthBand: body.lengthBand || null, hsn, active: body.active !== false };
    mill.items = mill.items.filter((i) => i.code !== code).concat(item);
    return item;
  }
  let r;
  if ((r = p.match(/^\/api\/v1\/production\/plants\/([^/]+)\/plans$/)) && m === 'GET') {
    const from = url.searchParams.get('from'), to = url.searchParams.get('to'), now = istNow();
    return mill.plans.filter((x) => x.plan_date >= from && x.plan_date <= to).sort((a, b) => (a.plan_date + a.shift).localeCompare(b.plan_date + b.shift)).map((x) => {
      const s0 = shiftStart(x.plan_date, x.shift), s1 = s0 + 8 * 3600e3;
      const lots = [...(mill.lots?.values() ?? [])].filter((l) => l.kind === 'MILLING' && (l.variety ?? '').toUpperCase() === x.variety && Date.parse(l.openedAt) >= s0 && Date.parse(l.openedAt) < s1);
      const paddy = lots.reduce((a, l) => a + (l.inputKg ?? 0), 0) / 1000, head = lots.reduce((a, l) => a + (l.outputsKg?.HEAD_RICE ?? 0), 0) / 1000;
      const adherence = Math.round((paddy * 1000) / x.planned_paddy_mt) / 10, yieldPct = paddy > 0 ? Math.round((head * 1000) / paddy) / 10 : null;
      const status = now < s0 ? 'UPCOMING' : now < s1 ? 'RUNNING' : paddy === 0 ? 'NOT_RUN' : adherence >= 95 ? 'MET' : 'SHORT';
      return { ...x, actual_paddy_mt: paddy, actual_head_rice_mt: head, lots: lots.length, status, adherence_pct: adherence, yield_pct: yieldPct,
        yield_low: yieldPct != null && yieldPct < x.target_yield_pct - 2, editable: now < s1 };
    });
  }
  if (p === '/api/v1/production/plans' && m === 'PUT') {
    need(ctx, PLAN);
    const shift = (body.shift ?? '').toUpperCase(), variety = (body.variety ?? '').trim().toUpperCase();
    if (body.id) { const old = mill.plans.find((x) => x.id === body.id); rule(old, 'No such plan'); rule(Date.now() < shiftStart(old.plan_date, old.shift) + 8 * 3600e3, "This plan's shift has ended; it stays as it was planned"); }
    rule(['A', 'B', 'C'].includes(shift), 'Shift is A (06-14), B (14-22) or C (22-06)'); rule(variety, 'Give the variety to mill');
    rule(body.plannedPaddyMt > 0 && body.plannedPaddyMt <= 1000, 'Planned paddy is more than 0 and at most 1,000 MT a shift');
    rule(body.targetYieldPct >= 40 && body.targetYieldPct <= 80, 'Target head rice yield is 40% to 80%');
    rule(Date.now() < shiftStart(body.date, shift) + 8 * 3600e3, `Shift ${shift} on ${body.date} has already ended; plan a shift that is still to come or running`);
    rule(body.id || !mill.plans.some((x) => x.plan_date === body.date && x.shift === shift && x.variety === variety), `Shift ${shift} on ${body.date} already has a plan for ${variety}; change that one`);
    const plan = { id: body.id ?? randomUUID(), plan_date: body.date, shift, variety, planned_paddy_mt: body.plannedPaddyMt, target_yield_pct: body.targetYieldPct, line: body.line || null, note: body.note || null, created_by: ctx.user };
    mill.plans = mill.plans.filter((x) => x.id !== plan.id).concat(plan);
    mill.audit?.(ctx.user, 'production.plan', `${plan.plan_date} ${shift} ${variety}`, null, `${plan.planned_paddy_mt} MT at ${plan.target_yield_pct}%`, null);
    return { id: plan.id };
  }
  if ((r = p.match(/^\/api\/v1\/production\/plans\/([^/]+)$/)) && m === 'DELETE') {
    need(ctx, PLAN);
    const x = mill.plans.find((y) => y.id === r[1]); rule(x, 'No such plan');
    rule(Date.now() < shiftStart(x.plan_date, x.shift) + 8 * 3600e3, "This plan's shift has ended; it stays as it was planned");
    mill.plans = mill.plans.filter((y) => y.id !== x.id);
    return null;
  }
  return undefined;
}
