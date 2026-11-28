// Concurrency stress against the real API. Usage: node stress.mjs [intakes] [concurrency]
const API = 'http://localhost:8080';
const N = +(process.argv[2] || 200), C = +(process.argv[3] || 32);
const H = (t) => ({ 'content-type': 'application/json', authorization: 'Bearer ' + t });
async function call(m, p, t, b, h = {}) { const t0 = performance.now(); const r = await fetch(API + p, { method: m, headers: { ...H(t), ...h }, body: b && JSON.stringify(b) }); const tx = await r.text(); let j; try { j = JSON.parse(tx); } catch { j = tx; } return { s: r.status, b: j, ms: performance.now() - t0 }; }
const login = async (role, mill = 'DEMO') => (await (await fetch(API + '/dev/login', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ millCode: mill, role }) })).json()).token;
const pct = (a, p) => { const s = [...a].sort((x, y) => x - y); return s[Math.min(s.length - 1, Math.floor(p / 100 * s.length))]?.toFixed(1); };
async function pool(n, c, fn) { let i = 0; const out = []; await Promise.all(Array.from({ length: c }, async () => { while (i < n) { const k = i++; out[k] = await fn(k).catch(e => ({ error: e.message })); } })); return out; }
let problems = 0; const bad = (m) => { problems++; console.log('  PROBLEM', m); };

const T = { owner: await login('OWNER'), gate: await login('GATE_WATCHMAN'), qc: await login('QC_MANAGER'), wb: await login('WEIGHBRIDGE_OPERATOR'), store: await login('STORE_MANAGER'), pm: await login('PURCHASE_MANAGER') };
const plant = (await call('GET', '/api/v1/me', T.owner)).b.plants[0].id;
const RUN = Date.now().toString(36).slice(-4).toUpperCase(); // one open token per vehicle: unique numbers per run
const base = (i) => ({ plantId: plant, vehicleNo: 'TS' + RUN + i, tempVehicle: false, driverName: 'D' + i, driverPhone: '9876543210', partyName: 'Farmer ' + (i % 25), purchaseType: ['DIRECT', 'BROKER', 'CMR', 'JOB_WORK'][i % 4], variety: ['BPT5204', 'RNR15048', 'MTU1010'][i % 3], bags: 400 + i % 200 });
const open = async (i) => (await call('POST', '/api/v1/gate/tokens', T.gate, base(i))).b.id;
const toGross = async (id) => { await call('POST', `/api/v1/gate/tokens/${id}/send-to-quality`, T.gate); await call('POST', `/api/v1/gate/tokens/${id}/quality`, T.qc, { moisturePct: 16.5, foreignMatterPct: 0.8 }); };

console.log(`\n## A. ${N} full intakes, ${C} in parallel (9 API calls each)`);
const lat = []; const statusCount = {}; const t0 = performance.now();
const res = await pool(N, C, async (i) => {
  const steps = [];
  const rec = (r) => { steps.push(r); lat.push(r.ms); statusCount[r.s] = (statusCount[r.s] || 0) + 1; return r; };
  const o = rec(await call('POST', '/api/v1/gate/tokens', T.gate, base(i))); const id = o.b.id;
  rec(await call('POST', `/api/v1/gate/tokens/${id}/send-to-quality`, T.gate));
  rec(await call('POST', `/api/v1/gate/tokens/${id}/quality`, T.qc, { moisturePct: 16 + (i % 30) / 10, foreignMatterPct: 0.5 + (i % 10) / 10 }));
  const gross = 25 + (i % 100) / 10;
  rec(await call('POST', `/api/v1/gate/tokens/${id}/weighments`, T.wb, { mt: gross, stable: true, manual: false, deviceId: 'WB-1' }, { 'Idempotency-Key': `st:${id}:g` }));
  rec(await call('POST', `/api/v1/gate/tokens/${id}/unload`, T.store, { godown: 'Godown ' + (i % 5), bags: 500 }));
  rec(await call('POST', `/api/v1/gate/tokens/${id}/weighments`, T.wb, { mt: 9.5, stable: true, manual: false, deviceId: 'WB-1' }, { 'Idempotency-Key': `st:${id}:t` }));
  rec(await call('POST', `/api/v1/gate/tokens/${id}/bill`, T.pm, { ratePerQuintal: 2300, advanceOutstanding: i % 7 === 0 ? 5000 : 0, moisturePct: 16.5, foreignMatterPct: 0.8 }));
  rec(await call('POST', `/api/v1/gate/tokens/${id}/exit`, T.gate));
  rec(await call('GET', `/api/v1/gate/tokens/${id}`, T.gate));
  return { ok: steps.every(s => s.s < 300), net: gross - 9.5, steps };
});
const secs = (performance.now() - t0) / 1000;
const okCount = res.filter(r => r.ok).length;
console.log(`  ${okCount}/${N} intakes completed in ${secs.toFixed(1)}s → ${(N / secs).toFixed(1)} intakes/s, ${(lat.length / secs).toFixed(0)} req/s`);
console.log(`  latency ms p50 ${pct(lat, 50)}  p95 ${pct(lat, 95)}  p99 ${pct(lat, 99)}  max ${pct(lat, 100)}   statuses ${JSON.stringify(statusCount)}`);
if (okCount !== N) { bad(`${N - okCount} intakes failed`); const f = res.find(r => !r.ok); console.log('   first failure:', JSON.stringify(f?.steps?.find(s => s.s >= 300) ?? f).slice(0, 300)); }

console.log('\n## B. 25 different gross captures racing on ONE token');
let id = await open(9001); await toGross(id);
let rr = await Promise.all(Array.from({ length: 25 }, (_, k) => call('POST', `/api/v1/gate/tokens/${id}/weighments`, T.wb, { mt: 30 + k / 100, stable: true, manual: false, deviceId: 'WB-1' }, { 'Idempotency-Key': `race:${id}:${k}` })));
let d = (await call('GET', `/api/v1/gate/tokens/${id}`, T.owner)).b;
console.log('  statuses', JSON.stringify(rr.reduce((a, r) => (a[r.s] = (a[r.s] || 0) + 1, a), {})), '→ weighments stored:', d.weighments.length, 'stage', d.stage);
if (d.weighments.length !== 1) bad('race B stored ' + d.weighments.length + ' gross weighments');
if (rr.some(r => r.s >= 500)) bad('race B produced 5xx: ' + JSON.stringify(rr.find(r => r.s >= 500).b).slice(0, 200));

console.log('\n## C. same Idempotency-Key replayed 25x concurrently');
id = await open(9002); await toGross(id);
rr = await Promise.all(Array.from({ length: 25 }, () => call('POST', `/api/v1/gate/tokens/${id}/weighments`, T.wb, { mt: 31, stable: true, manual: false, deviceId: 'WB-1' }, { 'Idempotency-Key': `same:${id}` })));
d = (await call('GET', `/api/v1/gate/tokens/${id}`, T.owner)).b;
console.log('  statuses', JSON.stringify(rr.reduce((a, r) => (a[r.s] = (a[r.s] || 0) + 1, a), {})), '→ weighments stored:', d.weighments.length);
if (d.weighments.length !== 1) bad('replay C stored ' + d.weighments.length);
if (rr.some(r => r.s !== 200)) bad('replay C: some replays not 200 ' + JSON.stringify(rr.find(r => r.s !== 200)?.b).slice(0, 200));

console.log('\n## D. 15 concurrent bills on ONE token');
id = await open(9003); await toGross(id);
await call('POST', `/api/v1/gate/tokens/${id}/weighments`, T.wb, { mt: 30, stable: true, manual: false, deviceId: 'WB-1' });
await call('POST', `/api/v1/gate/tokens/${id}/unload`, T.store, { godown: 'G', bags: 500 });
await call('POST', `/api/v1/gate/tokens/${id}/weighments`, T.wb, { mt: 10, stable: true, manual: false, deviceId: 'WB-1' });
rr = await Promise.all(Array.from({ length: 15 }, () => call('POST', `/api/v1/gate/tokens/${id}/bill`, T.pm, { ratePerQuintal: 2300, advanceOutstanding: 0, moisturePct: 16, foreignMatterPct: 1 })));
const bills = (await call('GET', '/api/v1/purchase/bills?limit=500', T.pm)).b;
d = (await call('GET', `/api/v1/gate/tokens/${id}`, T.owner)).b;
const nb = bills.filter(b => b.tokenNo === d.tokenNo).length;
console.log('  statuses', JSON.stringify(rr.reduce((a, r) => (a[r.s] = (a[r.s] || 0) + 1, a), {})), '→ bills for token:', nb);
if (nb !== 1) bad('double billing: ' + nb);
if (rr.some(r => r.s >= 500)) bad('bill race 5xx');

console.log('\n## E. 60 tokens opened at once on one plant → unique numbers');
rr = await Promise.all(Array.from({ length: 60 }, (_, k) => call('POST', '/api/v1/gate/tokens', T.gate, base(10000 + k))));
const nos = rr.filter(r => r.s === 201).map(r => r.b.tokenNo);
console.log('  statuses', JSON.stringify(rr.reduce((a, r) => (a[r.s] = (a[r.s] || 0) + 1, a), {})), 'unique numbers', new Set(nos).size, '/', nos.length);
if (new Set(nos).size !== nos.length) bad('duplicate token numbers');
if (nos.length !== 60) bad(`${60 - nos.length} concurrent opens failed: ` + JSON.stringify(rr.find(r => r.s !== 201)?.b).slice(0, 200));

console.log('\n## F. read burst: 3000 GETs (board, dashboard, stock, bills), 64 parallel');
const reads = [`/api/v1/gate/plants/${plant}/board`, `/api/v1/dashboard?plantId=${plant}&days=30`, `/api/v1/stock/plants/${plant}/balance`, '/api/v1/purchase/bills?limit=50'];
const rl = {}; const t1 = performance.now();
const rres = await pool(3000, 64, async (k) => { const p = reads[k % 4]; const r = await call('GET', p, T.owner); (rl[p.split('?')[0].split('/')[3]] ??= []).push(r.ms); return r.s; });
const rs = (performance.now() - t1) / 1000;
console.log(`  ${(3000 / rs).toFixed(0)} req/s, non-200: ${rres.filter(s => s !== 200).length}`);
for (const [k, v] of Object.entries(rl)) console.log(`   ${k.padEnd(10)} p50 ${pct(v, 50)} p95 ${pct(v, 95)} p99 ${pct(v, 99)} ms`);
if (rres.some(s => s !== 200)) bad('read burst errors');

console.log('\n## G. cross-mill probe under load: OTHER mill hammers DEMO token ids');
const other = await login('OWNER', 'OTHER');
const ids = res.slice(0, 100).map(r => r.steps?.[0]?.b?.id).filter(Boolean);
const leaks = await pool(ids.length, 32, async (k) => (await call('GET', `/api/v1/gate/tokens/${ids[k]}`, other)).s);
console.log('  statuses', JSON.stringify(leaks.reduce((a, s) => (a[s] = (a[s] || 0) + 1, a), {})));
if (leaks.some(s => s !== 404)) bad('cross-tenant read leaked');

console.log(`\nexpected net received by intakes: ${res.filter(r => r.ok).reduce((a, r) => a + r.net, 0).toFixed(3)} MT`);
console.log(problems ? `\n${problems} PROBLEM(S)` : '\nNO PROBLEMS');
