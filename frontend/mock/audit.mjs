// The audit trail for the mock API, same contract as the Spring API (AuditViewService): newest first, filters, paging,
// chain check. The mock appends entries for setting changes (admin.mjs) and seeds a short history.
const VIEW = ['OWNER', 'CA'];

export function seedAudit(mill) {
  mill.auditLog = [];
  mill.audit = (actor, action, reference, before, after, reason) =>
    mill.auditLog.push({ seq: mill.auditLog.length + 1, at: new Date().toISOString(), actor, action, reference, before: before ?? null, after: after ?? null, reason: reason ?? null });
  const at = (h) => new Date(Date.now() - h * 3600e3).toISOString();
  for (const [h, actor, action, ref, b, a, why] of [
    [50, 'owner@demo.millos.test', 'admin.user.invite', 'lakshmi@demo.millos.test', null, 'ACCOUNTANT', null],
    [30, 'store@demo.millos.test', 'stock.transfer', 'TR-U1-00001', null, '4 MT PADDY-1121 Silo 1 → Godown 2', null],
    [26, 'qc@demo.millos.test', 'qc.test.record', 'MILL-U1-0001', null, 'PASS', null],
    [20, 'owner@demo.millos.test', 'admin.setting.purchase.hamaliPerBag', 'Hamali per bag (₹)', '6 (default)', '7', null],
    [8, 'sales@demo.millos.test', 'sales.dispatch', 'U1/26-27/00001', null, '₹1,89,000', null],
  ]) mill.auditLog.push({ seq: mill.auditLog.length + 1, at: at(h), actor, action, reference: ref, before: b, after: a, reason: why });
}

export function auditRoute({ p, m, url, ctx, mill, need }) {
  if (p === '/api/v1/audit/verify' && m === 'GET') { need(ctx, VIEW); return { verified: true, entries: mill.auditLog.length, brokenAt: null }; }
  if (p === '/api/v1/audit/kinds' && m === 'GET') {
    need(ctx, VIEW); const c = {}; for (const e of mill.auditLog) { const k = e.action.split('.')[0]; c[k] = (c[k] ?? 0) + 1; }
    return Object.entries(c).sort().map(([kind, entries]) => ({ kind, entries }));
  }
  if (p === '/api/v1/audit' && m === 'GET') {
    need(ctx, VIEW); const q = (k) => url.searchParams.get(k);
    const lim = Math.max(1, Math.min(500, Number(q('limit') ?? 100))), has = (s, t) => (s ?? '').toLowerCase().includes(t.toLowerCase());
    let rows = [...mill.auditLog].sort((a, b) => b.seq - a.seq);
    if (q('from')) rows = rows.filter((e) => e.at.slice(0, 10) >= q('from'));
    if (q('to')) rows = rows.filter((e) => e.at.slice(0, 10) <= q('to'));
    if (q('actor')) rows = rows.filter((e) => has(e.actor, q('actor')));
    if (q('action')) rows = rows.filter((e) => e.action.startsWith(q('action').toLowerCase()));
    if (q('text')) rows = rows.filter((e) => [e.reference, e.before, e.after, e.reason].some((x) => has(x, q('text'))));
    if (q('beforeSeq')) rows = rows.filter((e) => e.seq < Number(q('beforeSeq')));
    const page = rows.slice(0, lim);
    return { entries: page, nextBeforeSeq: rows.length > lim ? page[page.length - 1].seq : null };
  }
  return undefined;
}
