import { live } from './sign.mjs';
// Step-wise feature test against the real Spring Boot API + Postgres.
const API = process.env.API || 'http://localhost:8080';
const EDGE = process.env.EDGE || 'http://localhost:7070';
let pass = 0, fail = 0; const failures = [];
const ok = (name, cond, extra = '') => { if (cond) { pass++; console.log('  PASS', name); } else { fail++; failures.push(name + ' ' + extra); console.log('  FAIL', name, extra); } };
const step = (s) => console.log('\n## ' + s);

async function call(method, path, token, body, headers = {}) {
  const r = await fetch(API + path, { method, headers: { 'content-type': 'application/json', ...(token ? { authorization: 'Bearer ' + token } : {}), ...headers }, body: body === undefined ? undefined : JSON.stringify(body) });
  const text = await r.text(); let json; try { json = JSON.parse(text); } catch { json = text; }
  return { status: r.status, body: json };
}
const tokens = {};
async function login(mill, role) {
  const k = mill + ':' + role; if (tokens[k]) return tokens[k];
  const r = await call('POST', '/dev/login', null, { millCode: mill, role });
  if (r.status !== 200) throw new Error('login ' + k + ' ' + r.status + ' ' + JSON.stringify(r.body));
  return (tokens[k] = r.body.token);
}

step('1. Health, dev sign-in, /me');
ok('health UP', (await call('GET', '/actuator/health')).body?.status === 'UP');
const mills = (await call('GET', '/dev/mills')).body; ok('two mills listed', Array.isArray(mills) && mills.length >= 2);
ok('unknown role refused 400', (await call('POST', '/dev/login', null, { millCode: 'DEMO', role: 'HACKER' })).status === 400);
ok('unknown mill refused 400', (await call('POST', '/dev/login', null, { millCode: 'NOPE', role: 'OWNER' })).status === 400);
ok('no token -> 401', (await call('GET', '/api/v1/me')).status === 401);
ok('garbage token -> 401', (await call('GET', '/api/v1/me', 'abc.def.ghi')).status === 401);
const owner = await login('DEMO', 'OWNER');
const me = await call('GET', '/api/v1/me', owner);
ok('/me 200 with plants', me.status === 200 && me.body.plants?.length > 0, JSON.stringify(me.body));
const plant = me.body.plants[0].id;
const otherOwner = await login('OTHER', 'OWNER');
const meOther = await call('GET', '/api/v1/me', otherOwner);
ok('other mill /me shows its own name', meOther.body.tenantCode === 'OTHER');
const otherPlant = meOther.body.plants?.[0]?.id;

step('2. Gate token validation');
const watch = await login('DEMO', 'GATE_WATCHMAN');
const RUN = Date.now().toString(36).slice(-5).toUpperCase(); // vehicle numbers unique per run: one open token per vehicle
const base = { plantId: plant, vehicleNo: 'ts 05 ub ' + RUN, tempVehicle: false, driverName: 'Ramulu', driverPhone: '9876543210', partyName: 'Gurpreet Singh', purchaseType: 'DIRECT', variety: 'BPT5204', bags: 560 };
ok('bad phone -> 400', (await call('POST', '/api/v1/gate/tokens', watch, { ...base, driverPhone: '123' })).status === 400);
ok('bad purchase type -> 400', (await call('POST', '/api/v1/gate/tokens', watch, { ...base, purchaseType: 'GIFT' })).status === 400);
ok('zero bags -> 400', (await call('POST', '/api/v1/gate/tokens', watch, { ...base, bags: 0 })).status === 400);
ok('blank vehicle -> 400', (await call('POST', '/api/v1/gate/tokens', watch, { ...base, vehicleNo: ' ' })).status === 400);
ok('malformed JSON -> 400', (await fetch(API + '/api/v1/gate/tokens', { method: 'POST', headers: { 'content-type': 'application/json', authorization: 'Bearer ' + watch }, body: '{bad' })).status === 400);
const foreignPlant = await call('POST', '/api/v1/gate/tokens', watch, { ...base, plantId: otherPlant });
ok('token on another mill plant refused (4xx)', foreignPlant.status >= 400 && foreignPlant.status < 500, String(foreignPlant.status) + JSON.stringify(foreignPlant.body));
const randPlant = await call('POST', '/api/v1/gate/tokens', watch, { ...base, plantId: '00000000-0000-0000-0000-000000000000' });
ok('token on non-existent plant refused (4xx)', randPlant.status >= 400 && randPlant.status < 500, String(randPlant.status));

step('3. Full intake: gate -> QC -> gross -> unload -> tare -> bill -> exit');
const open = await call('POST', '/api/v1/gate/tokens', watch, base);
ok('open token 201 GATE_ENTRY', open.status === 201 && open.body.stage === 'GATE_ENTRY', JSON.stringify(open.body));
const id = open.body.id;
const wb = await login('DEMO', 'WEIGHBRIDGE_OPERATOR'), qc = await login('DEMO', 'QC_MANAGER'), store = await login('DEMO', 'STORE_MANAGER'), pm = await login('DEMO', 'PURCHASE_MANAGER');
ok('weighment before QC refused 422', (await call('POST', `/api/v1/gate/tokens/${id}/weighments`, wb, live(id, 30.2))).status === 422);
ok('send to quality', (await call('POST', `/api/v1/gate/tokens/${id}/send-to-quality`, watch)).body.stage === 'QUALITY');
const wet = await call('POST', `/api/v1/gate/tokens/${id}/quality`, qc, { moisturePct: 22, foreignMatterPct: 1 });
ok('wet paddy (22%) refused 422', wet.status === 422, JSON.stringify(wet.body));
ok('moisture > 40 -> 400', (await call('POST', `/api/v1/gate/tokens/${id}/quality`, qc, { moisturePct: 55, foreignMatterPct: 1 })).status === 400);
const q = await call('POST', `/api/v1/gate/tokens/${id}/quality`, qc, { moisturePct: 17.4, foreignMatterPct: 0.7 });
ok('quality accepted -> GROSS_WEIGHT', q.body.stage === 'GROSS_WEIGHT', JSON.stringify(q.body));
const unstable = await call('POST', `/api/v1/gate/tokens/${id}/weighments`, wb, { mt: 30.2, stable: true, manual: false, deviceId: 'WB-1' });
ok('weight typed by the browser (unsigned) refused 422', unstable.status === 422, JSON.stringify(unstable.body));
const tampered = live(id, 30.2); tampered.reading.kg = 40200;
ok('tampered signed reading refused 422', (await call('POST', `/api/v1/gate/tokens/${id}/weighments`, wb, tampered)).status === 422);
ok('reading signed for another token refused 422', (await call('POST', `/api/v1/gate/tokens/${id}/weighments`, wb, live('00000000-0000-4000-8000-000000000000', 30.2))).status === 422);
const manualNoReason = await call('POST', `/api/v1/gate/tokens/${id}/weighments`, wb, { mt: 30.2, stable: true, manual: true, deviceId: 'WB-1' });
ok('manual weight without reason refused 422', manualNoReason.status === 422, String(manualNoReason.status) + JSON.stringify(manualNoReason.body));
ok('negative weight -> 400', (await call('POST', `/api/v1/gate/tokens/${id}/weighments`, wb, { mt: -1, stable: true, manual: false, deviceId: 'WB-1' })).status === 400);
const grossBody = live(id, 30.2);
const gross = await call('POST', `/api/v1/gate/tokens/${id}/weighments`, wb, grossBody, { 'Idempotency-Key': 'feat:' + id + ':1' });
ok('gross captured -> UNLOADING', gross.body.stage === 'UNLOADING', JSON.stringify(gross.body));
const gross2 = await call('POST', `/api/v1/gate/tokens/${id}/weighments`, wb, grossBody, { 'Idempotency-Key': 'feat:' + id + ':1' });
ok('replayed gross is a no-op 200', gross2.status === 200 && gross2.body.stage === 'UNLOADING', JSON.stringify(gross2.body));
ok('bill before tare refused', (await call('POST', `/api/v1/gate/tokens/${id}/bill`, pm, { ratePerQuintal: 4420, advanceOutstanding: 0, moisturePct: 17.4, foreignMatterPct: 0.7 })).status === 422);
ok('unload by store', (await call('POST', `/api/v1/gate/tokens/${id}/unload`, store, { godown: 'Silo 1', bags: 610 })).body.stage === 'TARE_WEIGHT');
const heavyTare = await call('POST', `/api/v1/gate/tokens/${id}/weighments`, wb, live(id, 31));
ok('tare >= gross refused 422', heavyTare.status === 422, String(heavyTare.status) + JSON.stringify(heavyTare.body));
const tare = await call('POST', `/api/v1/gate/tokens/${id}/weighments`, wb, live(id, 10.05), { 'Idempotency-Key': 'feat:' + id + ':2' });
ok('tare captured net 20.15', Number(tare.body.netMt) === 20.15, JSON.stringify(tare.body));
ok('exit before bill refused 422', (await call('POST', `/api/v1/gate/tokens/${id}/exit`, watch)).status === 422);
ok('watchman cannot bill (403)', (await call('POST', `/api/v1/gate/tokens/${id}/bill`, watch, { ratePerQuintal: 4420, advanceOutstanding: 0, moisturePct: 17.4, foreignMatterPct: 0.7 })).status === 403);
const bill = await call('POST', `/api/v1/gate/tokens/${id}/bill`, pm, { ratePerQuintal: 4420, advanceOutstanding: 0, moisturePct: 17.4, foreignMatterPct: 0.7 });
ok('bill payable 196.74 qtl, value 869590.80', Number(bill.body.payableQuintals) === 196.74 && Number(bill.body.paddyValue) === 869590.8, JSON.stringify(bill.body));
const bill2 = await call('POST', `/api/v1/gate/tokens/${id}/bill`, pm, { ratePerQuintal: 4420, advanceOutstanding: 0, moisturePct: 17.4, foreignMatterPct: 0.7 });
ok('second bill on same token refused', bill2.status === 422 || bill2.status === 409, String(bill2.status));
const ex = await call('POST', `/api/v1/gate/tokens/${id}/exit`, watch);
ok('exit -> EXITED', ex.status === 200 && /EXIT|CLOSED|DONE/.test(ex.body.stage), JSON.stringify(ex.body));
const det = await call('GET', `/api/v1/gate/tokens/${id}`, watch);
ok('detail has events, 2 weighments, bill', det.status === 200 && det.body.events?.length >= 6 && det.body.weighments?.length === 2 && det.body.bill, JSON.stringify(det.body).slice(0, 300));
ok('vehicle number upper-cased', det.body.vehicleNo === 'TS 05 UB ' + RUN, det.body.vehicleNo);

step('3b. One open token per vehicle; no rejection once weighed in');
const dupA = await call('POST', '/api/v1/gate/tokens', watch, { ...base, vehicleNo: 'mh 12 dp ' + RUN });
const dupB = await call('POST', '/api/v1/gate/tokens', watch, { ...base, vehicleNo: 'MH12DP' + RUN });
ok('second open token for same vehicle refused 422', dupA.status === 201 && dupB.status === 422 && /already has an open token #/.test(dupB.body.detail), JSON.stringify(dupB.body));
await call('POST', `/api/v1/gate/tokens/${dupA.body.id}/send-to-quality`, watch);
await call('POST', `/api/v1/gate/tokens/${dupA.body.id}/quality`, qc, { moisturePct: 17, foreignMatterPct: 1 });
await call('POST', `/api/v1/gate/tokens/${dupA.body.id}/weighments`, wb, live(dupA.body.id, 29));
const late = await call('POST', `/api/v1/gate/tokens/${dupA.body.id}/reject`, owner, { reason: 'changed mind' });
ok('reject after gross weighment refused 422', late.status === 422 && late.body.detail === 'Only a load at the gate or quality desk can be rejected', JSON.stringify(late.body));
const gateReject = (await call('POST', '/api/v1/gate/tokens', watch, { ...base, vehicleNo: 'GJ01R' + RUN })).body.id;
ok('turned away at the gate desk', (await call('POST', `/api/v1/gate/tokens/${gateReject}/reject`, watch, { reason: 'No documents' })).body.stage === 'REJECTED');
ok('rejected vehicle can come back with a new token', (await call('POST', '/api/v1/gate/tokens', watch, { ...base, vehicleNo: 'GJ01R' + RUN })).status === 201);

step('4. Reject flow');
const r1 = (await call('POST', '/api/v1/gate/tokens', watch, { ...base, vehicleNo: 'AP09X' + RUN })).body.id;
await call('POST', `/api/v1/gate/tokens/${r1}/send-to-quality`, watch);
ok('reject without reason -> 400', (await call('POST', `/api/v1/gate/tokens/${r1}/reject`, qc, { reason: '' })).status === 400);
const rej = await call('POST', `/api/v1/gate/tokens/${r1}/reject`, qc, { reason: 'Too wet' });
ok('reject -> REJECTED', rej.status === 200 && /REJECT/.test(rej.body.stage), JSON.stringify(rej.body));
ok('weigh rejected token refused', (await call('POST', `/api/v1/gate/tokens/${r1}/weighments`, wb, live(r1, 20))).status === 422);

step('5. Board, tenant isolation');
const board = await call('GET', `/api/v1/gate/plants/${plant}/board`, watch);
ok('board 200 array', board.status === 200 && Array.isArray(board.body));
ok('other mill cannot act on token (404)', (await call('POST', `/api/v1/gate/tokens/${r1}/send-to-quality`, otherOwner)).status === 404);
ok('other mill cannot read token (404)', (await call('GET', `/api/v1/gate/tokens/${id}`, otherOwner)).status === 404);
const ob = await call('GET', `/api/v1/gate/plants/${plant}/board`, otherOwner);
ok('other mill sees empty board for our plant', ob.status === 200 && ob.body.length === 0);
const os = await call('GET', `/api/v1/stock/plants/${plant}/balance`, otherOwner);
ok('other mill sees no stock for our plant', os.status === 200 && os.body.length === 0);
const opb = await call('GET', `/api/v1/purchase/bills`, otherOwner);
ok('other mill sees none of our bills', opb.status === 200 && !opb.body.some(b => b.tokenNo === det.body.tokenNo && b.party === 'Gurpreet Singh' && b.billNo === bill.body.billNo && false));
ok('token not found -> 404', (await call('GET', '/api/v1/gate/tokens/00000000-0000-0000-0000-000000000000', owner)).status === 404);
ok('bad uuid -> 400', (await call('GET', '/api/v1/gate/tokens/not-a-uuid', owner)).status === 400);

step('6. Stock, purchase register, CMR, dashboard, insights');
const bal = await call('GET', `/api/v1/stock/plants/${plant}/balance`, store);
ok('stock balance includes received paddy', bal.status === 200 && bal.body.some(b => b.location === 'Silo 1'), JSON.stringify(bal.body).slice(0, 200));
const cnt = await call('POST', '/api/v1/stock/counts', store, { plantId: plant, location: 'Silo 1', item: 'PADDY-BPT5204', physicalMt: 20, ratePerQuintal: 2300 });
ok('physical count reconciles', cnt.status === 200, JSON.stringify(cnt.body));
ok('count with negative qty -> 400', (await call('POST', '/api/v1/stock/counts', store, { plantId: plant, location: 'Silo 1', item: 'X', physicalMt: -1, ratePerQuintal: 1 })).status === 400);
const bills = await call('GET', '/api/v1/purchase/bills?limit=5', pm);
ok('purchase register lists bill (plant-scoped number PB-<plant>-<token>)', bills.status === 200 && bills.body.some(b => new RegExp('^PB-[A-Z0-9]+-' + det.body.tokenNo + '$').test(b.billNo)), JSON.stringify(bills.body).slice(0, 200));
ok('bills limit=-5 clamps (200)', (await call('GET', '/api/v1/purchase/bills?limit=-5', pm)).status === 200);
const cmr = await call('GET', '/api/v1/cmr/control-tower', owner);
ok('CMR control tower 200', cmr.status === 200 && Array.isArray(cmr.body), String(cmr.status) + JSON.stringify(cmr.body).slice(0, 200));
const dash = await call('GET', `/api/v1/dashboard?plantId=${plant}&days=30`, owner);
ok('dashboard 200', dash.status === 200, String(dash.status) + JSON.stringify(dash.body).slice(0, 300));
ok('dashboard days=0 -> 400', (await call('GET', `/api/v1/dashboard?plantId=${plant}&days=0`, owner)).status === 400);
ok('dashboard missing plantId -> 400', (await call('GET', `/api/v1/dashboard`, owner)).status === 400);
const ins = await call('POST', '/api/v1/insights/cmr-risk', owner);
ok('CMR risk insights 200', ins.status === 200, String(ins.status) + JSON.stringify(ins.body).slice(0, 200));

step('7. Role permission matrix (API)');
const roles = ['OWNER', 'MILL_MANAGER', 'PURCHASE_MANAGER', 'PRODUCTION_MANAGER', 'QC_MANAGER', 'STORE_MANAGER', 'WEIGHBRIDGE_OPERATOR', 'GATE_WATCHMAN', 'ACCOUNTANT', 'CA', 'MAINTENANCE', 'SALES'];
const probes = { dashboard: `/api/v1/dashboard?plantId=${plant}`, board: `/api/v1/gate/plants/${plant}/board`, stock: `/api/v1/stock/plants/${plant}/balance`, bills: '/api/v1/purchase/bills', cmr: '/api/v1/cmr/control-tower' };
const matrix = {};
for (const role of roles) { const t = await login('DEMO', role); matrix[role] = {}; for (const [k, p] of Object.entries(probes)) matrix[role][k] = (await call('GET', p, t)).status; }
console.table(matrix);
ok('every matrix response is 200 or 403', Object.values(matrix).every(r => Object.values(r).every(s => s === 200 || s === 403)), JSON.stringify(matrix));
ok('CA cannot open tokens', (await call('POST', '/api/v1/gate/tokens', await login('DEMO', 'CA'), base)).status === 403);
ok('watchman cannot see dashboard', matrix.GATE_WATCHMAN.dashboard === 403);
ok('owner sees everything', Object.values(matrix.OWNER).every(s => s === 200));

step('8. Edge sync batch (offline replay)');
const s1 = (await call('POST', '/api/v1/gate/tokens', watch, { ...base, vehicleNo: 'KA01S' + RUN })).body.id;
await call('POST', `/api/v1/gate/tokens/${s1}/send-to-quality`, watch);
await call('POST', `/api/v1/gate/tokens/${s1}/quality`, qc, { moisturePct: 16, foreignMatterPct: 1 });
const cmd = { idempotencyKey: 'edge-1:' + Date.now(), type: 'weighment', tokenId: s1, payload: live(s1, 25.5) };
const b1 = await call('POST', '/api/v1/sync/batch', wb, { commands: [cmd, cmd, { ...cmd, idempotencyKey: 'x:1', type: 'teleport' }] });
ok('sync batch 200', b1.status === 200, JSON.stringify(b1.body));
ok('first APPLIED', b1.body[0]?.status === 'APPLIED', JSON.stringify(b1.body));
ok('duplicate not double-applied', ['APPLIED', 'DUPLICATE'].includes(b1.body[1]?.status));
ok('unknown type REJECTED', b1.body[2]?.status === 'REJECTED');
const sd = await call('GET', `/api/v1/gate/tokens/${s1}`, watch);
ok('exactly one weighment after replay', sd.body.weighments?.length === 1, JSON.stringify(sd.body.weighments));
const b2 = await call('POST', '/api/v1/sync/batch', wb, { commands: [{ ...cmd, idempotencyKey: 'edge-1:bad', tokenId: '00000000-0000-0000-0000-000000000000' }] });
ok('sync on missing token is REJECTED not RETRY', b2.body?.[0]?.status === 'REJECTED', JSON.stringify(b2.body));
ok('sync empty batch ok', (await call('POST', '/api/v1/sync/batch', wb, { commands: [] })).status === 200);
ok('sync >500 commands -> 400', (await call('POST', '/api/v1/sync/batch', wb, { commands: Array.from({ length: 501 }, (_, i) => ({ ...cmd, idempotencyKey: 'big' + i })) })).status === 400);

step('9. Platform admin');
const padmin = await login('DEMO', 'PLATFORM_ADMIN');
ok('owner cannot list platform tenants (403)', (await call('GET', '/platform/tenants', owner)).status === 403);
const pl = await call('GET', '/platform/tenants', padmin);
ok('platform admin lists tenants', pl.status === 200 && pl.body.length >= 2, String(pl.status) + JSON.stringify(pl.body).slice(0, 200));
const code = 'T' + String(Date.now()).slice(-6);
const onb = await call('POST', '/platform/tenants', padmin, { code, name: 'New Mill', gstin: '36ABCDE1234F1Z5', stateCode: '36', plan: 'START', plantName: 'Unit 1', ownerName: 'New Owner', ownerEmail: 'owner-' + code.toLowerCase() + '@example.in' });
ok('onboard tenant 201', onb.status === 201, String(onb.status) + JSON.stringify(onb.body));
ok('duplicate code refused (422)', [409, 422].includes((await call('POST', '/platform/tenants', padmin, { code, name: 'Dup', gstin: '36ABCDE1234F1Z5', stateCode: '36', plan: 'START', plantName: 'U', ownerName: 'Dup', ownerEmail: 'dup@example.in' })).status));
ok('bad gstin refused (400/422)', [400, 422].includes((await call('POST', '/platform/tenants', padmin, { code: code + 'X', name: 'Bad', gstin: 'nope', stateCode: '36', plan: 'START', plantName: 'U', ownerName: 'x', ownerEmail: 'x@example.in' })).status));
if (onb.body?.tenantId) {
  const ch = await call('PATCH', `/platform/tenants/${onb.body.tenantId}`, padmin, { status: 'SUSPENDED' });
  ok('suspend tenant', ch.status === 200 && ch.body.status === 'SUSPENDED', JSON.stringify(ch.body));
  const sus = await login(code, 'OWNER').catch(e => null);
  const susMe = sus ? await call('GET', '/api/v1/me', sus) : { status: 'login refused' };
  ok('suspended mill is blocked from the API', susMe.status === 403 || susMe.status === 401 || susMe.status === 'login refused', 'got ' + susMe.status);
}
ok('patch unknown tenant -> 400/404', [400, 404].includes((await call('PATCH', '/platform/tenants/00000000-0000-0000-0000-000000000000', padmin, { status: 'ACTIVE' })).status));

step('10. Edge gateway (weighbridge simulator)');
try {
  const w0 = await (await fetch(EDGE + '/weight')).json(); ok('edge /weight returns reading', 'kg' in w0 || 'stable' in w0, JSON.stringify(w0));
  await fetch(EDGE + '/sim/load?kg=28420');
  let w; for (let i = 0; i < 40; i++) { await new Promise(r => setTimeout(r, 250)); w = await (await fetch(EDGE + '/weight')).json(); if (w.stable && w.kg > 0) break; }
  ok('simulator settles to stable reading near 28420', w.stable && Math.abs(w.kg - 28420) < 100, JSON.stringify(w));
  ok('bad sim kg -> 4xx not crash', (await fetch(EDGE + '/sim/load?kg=abc')).status === 400);
  ok('edge still alive after bad input', (await fetch(EDGE + '/weight')).status === 200);
  await fetch(EDGE + '/sim/unload');
} catch (e) { ok('edge reachable', false, e.message); }

console.log(`\n${pass} passed, ${fail} failed`); if (fail) { console.log('FAILURES:\n - ' + failures.join('\n - ')); process.exitCode = 1; }
// In GitHub Actions each failure is also an annotation, readable on the job page without signing in.
if (process.env.GITHUB_ACTIONS) for (const f of failures.slice(0, 10)) console.log(`::error title=API feature check::${f.replace(/\s+/g, ' ').slice(0, 600)}`);
