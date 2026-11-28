// Security soak: mill B tries to read and act on mill A's tokens under load. Any 2xx is a failed test.
// Run: k6 run -e API=... -e A_JWT=... -e B_JWT=... -e A_PLANT=... k6-tenant-isolation.js
import http from 'k6/http';
import { check } from 'k6';
export const options = { vus: 20, duration: '3m', thresholds: { checks: ['rate==1.0'] } };
const H = (jwt) => ({ headers: { Authorization: `Bearer ${jwt}`, 'Content-Type': 'application/json' } });
export default function () {
  const open = http.post(`${__ENV.API}/api/v1/gate/tokens`, JSON.stringify({ plantId: __ENV.A_PLANT, vehicleNo: 'TS05X1', tempVehicle: false, driverName: 'a', driverPhone: '9876543210', partyName: 'p', purchaseType: 'DIRECT', bags: 10 }), H(__ENV.A_JWT));
  const id = open.json('id');
  check(http.post(`${__ENV.API}/api/v1/gate/tokens/${id}/send-to-quality`, null, H(__ENV.B_JWT)), { 'B cannot act on A token': (r) => r.status === 404 });
  check(http.get(`${__ENV.API}/api/v1/gate/plants/${__ENV.A_PLANT}/board`, H(__ENV.B_JWT)), { 'B sees nothing of A': (r) => r.status === 200 && r.json().length === 0 });
}
