// API stress test for staging on GCP. Each virtual user is a busy weighbridge desk at one mill running the full intake.
// Run:  k6 run -e API=https://staging-api.millos.in -e TOKENS=tokens.json -e PLANTS=plants.json k6-gate-flow.js
// tokens.json: [{ "jwt": "...", "plantId": "..." }, ...] one entry per test mill (owner role), minted by scripts/mint-test-tokens.
import http from 'k6/http';
import { check, sleep } from 'k6';
import { SharedArray } from 'k6/data';
import { Trend, Rate } from 'k6/metrics';
import crypto from 'k6/crypto';

const mills = new SharedArray('mills', () => JSON.parse(open(__ENV.TOKENS || './tokens.json')));
const intake = new Trend('intake_ms', true);
const ruleRejects = new Rate('rule_rejects');

export const options = {
  scenarios: {
    harvest_peak: {                       // Kharif peak: ramp to 400 desks across mills, hold, spike, recover
      executor: 'ramping-vus',
      stages: [
        { duration: '2m', target: 100 }, { duration: '5m', target: 400 }, { duration: '2m', target: 800 },
        { duration: '3m', target: 400 }, { duration: '1m', target: 0 },
      ],
    },
    owner_dashboards: { executor: 'constant-arrival-rate', rate: 50, timeUnit: '1s', duration: '13m', preAllocatedVUs: 50, exec: 'dashboard' },
  },
  thresholds: {
    'http_req_failed{expected_response:true}': ['rate<0.001'],
    'http_req_duration{name:weighment}': ['p(95)<400', 'p(99)<900'],
    'http_req_duration{name:board}': ['p(95)<300'],
    intake_ms: ['p(95)<3000'],
    rule_rejects: ['rate<0.001'],
  },
};

const API = __ENV.API;
// Each mill in tokens.json carries its weighbridge key ("deviceKey", hex, from POST /api/v1/devices/weighbridges) so the
// load test posts the same signed readings an edge gateway produces. Canonical: millos-wb-v1|device|token|kg|epoch|nonce.
function live(m, token, mt) {
  const kg = Math.round(mt * 1000), signedAt = Math.floor(Date.now() / 1000);
  const nonce = `k6-${__VU}-${__ITER}-${kg}-${Math.floor(Math.random() * 1e9)}`;
  const key = new Uint8Array(m.deviceKey.match(/../g).map((h) => parseInt(h, 16))).buffer;
  const signature = crypto.hmac('sha256', key, ['millos-wb-v1', m.deviceId || 'WB-1', token, kg, signedAt, nonce].join('|'), 'hex');
  return { manual: false, reading: { device: m.deviceId || 'WB-1', token, kg, signedAt, nonce, signature } };
}
function hdr(m, key) { const h = { Authorization: `Bearer ${m.jwt}`, 'Content-Type': 'application/json' }; if (key) h['Idempotency-Key'] = key; return { headers: h }; }
function post(m, path, body, name, key) {
  const r = http.post(`${API}${path}`, body ? JSON.stringify(body) : null, Object.assign(hdr(m, key), { tags: { name } }));
  if (r.status === 422) ruleRejects.add(1); else ruleRejects.add(0);
  return r;
}

export default function () {
  const m = mills[(__VU - 1) % mills.length];
  const t0 = Date.now();
  const open = post(m, '/api/v1/gate/tokens', { plantId: m.plantId, vehicleNo: `TS05UB${__VU}${__ITER}`, tempVehicle: false, driverName: 'Load', driverPhone: '9876543210', partyName: 'Farmer', purchaseType: 'DIRECT', variety: 'BPT5204', bags: 560 }, 'open');
  if (!check(open, { 'token opened': (r) => r.status === 201 })) return;
  const id = open.json('id');
  post(m, `/api/v1/gate/tokens/${id}/send-to-quality`, null, 'to_quality');
  post(m, `/api/v1/gate/tokens/${id}/quality`, { moisturePct: 17.4, foreignMatterPct: 0.7 }, 'quality');
  const key = `k6-${__VU}-${__ITER}`;
  const grossBody = live(m, id, 30.2);
  const g = post(m, `/api/v1/gate/tokens/${id}/weighments`, grossBody, 'weighment', `${key}:g`);
  post(m, `/api/v1/gate/tokens/${id}/weighments`, grossBody, 'weighment_replay', `${key}:g`); // replay must be harmless
  post(m, `/api/v1/gate/tokens/${id}/unload`, { godown: 'Silo 1', bags: 560 }, 'unload');
  post(m, `/api/v1/gate/tokens/${id}/weighments`, live(m, id, 10.05), 'weighment', `${key}:t`);
  const bill = post(m, `/api/v1/gate/tokens/${id}/bill`, { ratePerQuintal: 4420, advanceOutstanding: 0, moisturePct: 17.4, foreignMatterPct: 0.7 }, 'bill');
  check(bill, { 'bill computed': (r) => r.status === 200 && r.json('payableQuintals') > 0, 'gross captured': () => g.status === 200 });
  post(m, `/api/v1/gate/tokens/${id}/exit`, null, 'exit');
  intake.add(Date.now() - t0);
  sleep(Math.random() * 2);
}

export function dashboard() {
  const m = mills[Math.floor(Math.random() * mills.length)];
  const r = http.get(`${API}/api/v1/gate/plants/${m.plantId}/board`, Object.assign(hdr(m), { tags: { name: 'board' } }));
  check(r, { 'board ok': (x) => x.status === 200 });
  http.get(`${API}/api/v1/stock/plants/${m.plantId}/balance`, Object.assign(hdr(m), { tags: { name: 'stock' } }));
  http.get(`${API}/api/v1/cmr/control-tower`, Object.assign(hdr(m), { tags: { name: 'cmr' } }));
}
