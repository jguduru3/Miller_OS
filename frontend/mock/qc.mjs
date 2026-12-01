// QC lab for the mock API, same contract and rules as the Spring API: verdicts computed from the specification,
// results immutable, failed lots held until a re-test passes or the owner / mill manager records a concession.
import { randomUUID } from 'node:crypto';

const QC_WORK = ['OWNER', 'MILL_MANAGER', 'QC_MANAGER'];
const QC_VIEW = [...QC_WORK, 'PRODUCTION_MANAGER'];
const CONCESSION = ['OWNER', 'MILL_MANAGER'];

function evaluate(spec, results) {
  const entries = Object.entries(results ?? {});
  if (!entries.length) return { error: 'Enter the measured results' };
  for (const [k, v] of entries) {
    if (typeof v !== 'number' || Number.isNaN(v)) return { error: `Result for ${k} is empty` };
    if (v < 0) return { error: `Result for ${k} cannot be negative` };
    if (k.endsWith('Pct') && v > 100) return { error: `Result for ${k} is a percentage and cannot exceed 100` };
  }
  const missing = [...new Set(spec.limits.filter((l) => l.severity === 'FAIL').map((l) => l.parameter))].filter((p) => !(p in results)).sort();
  if (missing.length) return { error: `Specification ${spec.code} needs ${missing.join(', ')} to be measured` };
  const breaches = []; let verdict = 'PASS';
  for (const l of spec.limits) {
    const x = results[l.parameter];
    if (x === undefined || ((l.min == null || x >= l.min) && (l.max == null || x <= l.max))) continue;
    breaches.push({ parameter: l.parameter, value: x, min: l.min ?? null, max: l.max ?? null, severity: l.severity });
    if (l.severity === 'FAIL') verdict = 'FAIL'; else if (verdict === 'PASS') verdict = 'WATCH';
  }
  return { verdict, breaches };
}

export function seedQc(mill) {
  mill.specs = [
    { id: randomUUID(), code: 'DEFAULT', name: 'Mill standard', variety: null, buyer: null, active: true, version: 1, updatedAt: new Date().toISOString(),
      limits: [{ parameter: 'brokenPct', max: 5, severity: 'FAIL' }, { parameter: 'brokenPct', max: 4, severity: 'WATCH' }, { parameter: 'moisturePct', max: 14, severity: 'FAIL' }] },
  ];
  mill.qcTests = []; mill.releases = []; mill.qcSeq = 1;
  mill.qcState = (lotId) => {
    const t = mill.qcTests.filter((x) => x.lotId === lotId).sort((a, b) => b.testedAt.localeCompare(a.testedAt))[0];
    if (!t) return 'NOT_TESTED';
    if (t.verdict !== 'FAIL') return 'RELEASED';
    return mill.releases.some((r) => r.testId === t.id) ? 'RELEASED_UNDER_CONCESSION' : 'HELD';
  };
}

export function qcRoute({ p, m, url, body, ctx, mill, rule, need, Problem }) {
  let r;
  const row = (t) => ({ id: t.id, reportNo: t.reportNo, verdict: t.verdict, results: JSON.stringify(t.results), breaches: JSON.stringify(t.breaches), shift: t.shift, sampleRef: t.sampleRef,
    testedBy: t.testedBy, testedAt: t.testedAt, retestOf: t.retestOf, lotNo: t.lotId ? mill.lots.get(t.lotId)?.lotNo ?? null : null, lotId: t.lotId, specCode: t.spec.code,
    lotState: t.lotId ? mill.qcState(t.lotId) : null });
  const specRow = (s) => ({ ...s, limits: JSON.stringify(s.limits) });
  const status = (lotId) => {
    const latest = mill.qcTests.filter((x) => x.lotId === lotId).sort((a, b) => b.testedAt.localeCompare(a.testedAt))[0];
    return { lotId, state: mill.qcState(lotId), latest: latest ? { id: latest.id, reportNo: latest.reportNo, verdict: latest.verdict, testedBy: latest.testedBy, testedAt: latest.testedAt } : null,
      concessions: mill.releases.filter((x) => x.lotId === lotId).map((x) => ({ releasedBy: x.releasedBy, reason: x.reason, at: x.at, reportNo: mill.qcTests.find((t) => t.id === x.testId)?.reportNo })) };
  };
  const validSpec = (b) => {
    rule(b.code?.trim(), 'A specification needs a code'); rule(Array.isArray(b.limits) && b.limits.length, `Specification ${b.code} has no limits`);
    const seen = new Set();
    for (const l of b.limits) {
      rule(/^[a-zA-Z][a-zA-Z0-9]{0,39}$/.test(l.parameter ?? ''), 'Parameter names are letters and digits, starting with a letter');
      rule(l.min != null || l.max != null, `Limit for ${l.parameter} needs a minimum, a maximum or both`);
      rule(l.min == null || l.max == null || l.min <= l.max, `Limit for ${l.parameter}: minimum is above maximum`);
      rule(['FAIL', 'WATCH'].includes(l.severity), 'Severity must be FAIL or WATCH');
      rule(!seen.has(l.parameter + l.severity), `Specification ${b.code} repeats the ${l.severity} limit for ${l.parameter}`); seen.add(l.parameter + l.severity);
    }
    return b.limits.map((l) => ({ parameter: l.parameter, ...(l.min != null ? { min: l.min } : {}), ...(l.max != null ? { max: l.max } : {}), severity: l.severity }));
  };

  if (p === '/api/v1/qc/specs' && m === 'GET') { need(ctx, QC_VIEW); return mill.specs.map(specRow); }
  if (p === '/api/v1/qc/specs' && m === 'POST') {
    need(ctx, QC_WORK); const limits = validSpec(body); const code = body.code.trim().toUpperCase();
    rule(!mill.specs.some((s) => s.code === code), 'The database refused this change');
    const s = { id: randomUUID(), code, name: body.name || code, variety: body.variety || null, buyer: body.buyer || null, active: true, version: 1, updatedAt: new Date().toISOString(), limits };
    mill.specs.push(s); return { id: s.id, code, version: 1 };
  }
  if ((r = p.match(/^\/api\/v1\/qc\/specs\/([^/]+)\/active$/)) && m === 'POST') {
    need(ctx, QC_WORK); const s = mill.specs.find((x) => x.id === r[1]); if (!s) throw new Problem(404, `Specification ${r[1]} not found`);
    s.active = !!body.active; return { id: s.id, active: s.active };
  }
  if ((r = p.match(/^\/api\/v1\/qc\/plants\/([^/]+)\/tests$/))) {
    need(ctx, QC_VIEW); rule(r[1] === mill.plant.id, 'Unknown plant');
    const lotId = url.searchParams.get('lotId'), verdict = url.searchParams.get('verdict');
    return mill.qcTests.filter((t) => (!lotId || t.lotId === lotId) && (!verdict || t.verdict === verdict)).sort((a, b) => b.testedAt.localeCompare(a.testedAt)).map(row);
  }
  if (p === '/api/v1/qc/tests' && m === 'POST') {
    need(ctx, QC_WORK);
    const lot = body.lotId ? mill.lots.get(body.lotId) : null;
    if (body.lotId && !lot) throw new Problem(404, `Production lot ${body.lotId} not found`);
    rule(lot || body.plantId === mill.plant.id, 'Choose the plant or the lot the sample came from');
    if (body.retestOfId) { const prev = mill.qcTests.find((t) => t.id === body.retestOfId); if (!prev) throw new Problem(404, `Test ${body.retestOfId} not found`); rule(!body.lotId || prev.lotId === body.lotId, 'A re-test must be for the same lot as the test it repeats'); }
    const variety = lot?.variety ?? null;
    const spec = body.specId ? mill.specs.find((s) => s.id === body.specId) : mill.specs.filter((s) => s.active && (s.variety === variety || s.code === 'DEFAULT')).sort((a) => (a.variety === variety ? -1 : 1))[0];
    rule(spec, `No active specification for ${variety ? `variety ${variety}` : 'this sample'}; choose one or create a DEFAULT specification`);
    rule(spec.active, `Specification ${spec.code} is not active`);
    const ev = evaluate(spec, body.results); rule(!ev.error, ev.error);
    const t = { id: randomUUID(), reportNo: `QC-${mill.plant.code}-${String(mill.qcSeq++).padStart(5, '0')}`, verdict: ev.verdict, results: body.results, breaches: ev.breaches,
      spec: { code: spec.code, limits: spec.limits }, shift: body.shift ?? null, sampleRef: body.sampleRef ?? null, testedBy: ctx.user, testedAt: new Date().toISOString(), retestOf: body.retestOfId ?? null, lotId: body.lotId ?? null };
    mill.qcTests.push(t);
    return { id: t.id, reportNo: t.reportNo, verdict: t.verdict, breaches: t.breaches, lotState: t.lotId ? mill.qcState(t.lotId) : null };
  }
  if ((r = p.match(/^\/api\/v1\/qc\/tests\/([^/]+)\/certificate$/))) {
    need(ctx, QC_VIEW); const t = mill.qcTests.find((x) => x.id === r[1]); if (!t) throw new Problem(404, `Test ${r[1]} not found`);
    const rel = mill.releases.find((x) => x.testId === t.id);
    rule(t.verdict !== 'FAIL' || rel, `Test ${t.reportNo} failed; a certificate is issued only after a passing re-test or a concession`);
    const lot = t.lotId ? mill.lots.get(t.lotId) : null;
    return { id: t.id, reportNo: t.reportNo, verdict: t.verdict, results: JSON.stringify(t.results), spec: JSON.stringify(t.spec), breaches: JSON.stringify(t.breaches), testedBy: t.testedBy,
      testedAt: t.testedAt, sampleRef: t.sampleRef, shift: t.shift, lotNo: lot?.lotNo ?? null, variety: lot?.variety ?? null, plant: mill.plant.name, mill: mill.name, gstin: null,
      concession: rel?.reason ?? null, concessionBy: rel?.releasedBy ?? null };
  }
  if ((r = p.match(/^\/api\/v1\/qc\/lots\/([^/]+)\/status$/))) { need(ctx, QC_VIEW); if (!mill.lots.has(r[1])) throw new Problem(404, `Production lot ${r[1]} not found`); return status(r[1]); }
  if ((r = p.match(/^\/api\/v1\/qc\/lots\/([^/]+)\/release$/)) && m === 'POST') {
    need(ctx, QC_WORK); if (!mill.lots.has(r[1])) throw new Problem(404, `Production lot ${r[1]} not found`);
    const latest = mill.qcTests.filter((x) => x.lotId === r[1]).sort((a, b) => b.testedAt.localeCompare(a.testedAt))[0];
    rule(latest, 'This lot has not been tested'); rule(!mill.releases.some((x) => x.testId === latest.id), `Test ${latest.reportNo} is already released under concession`);
    rule(latest.verdict === 'FAIL', 'Only a lot whose latest test failed needs a concession');
    rule(ctx.roles.some((x) => CONCESSION.includes(x)), 'Only the owner or mill manager can release a failed lot under concession');
    rule(latest.testedBy !== ctx.user, 'The person who ran the test cannot also release it under concession');
    rule((body.reason ?? '').trim().length >= 10, 'Write the concession reason (at least 10 characters), as the buyer may see it');
    mill.releases.push({ lotId: r[1], testId: latest.id, releasedBy: ctx.user, reason: body.reason.trim(), at: new Date().toISOString() });
    return status(r[1]);
  }
  return undefined;
}
