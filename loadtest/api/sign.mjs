// Produces the same signed weighbridge reading the edge gateway returns for GET /weight?token=…, so API tests post
// exactly what a desk relays. Canonical form: millos-wb-v1|device|token|kg|epochSecond|nonce (HMAC-SHA256, hex).
// DEVICE_KEY defaults to the local dev key seeded for WB-1 at the DEMO mill (db/dev/V1002).
import { createHmac, randomUUID } from 'node:crypto';

const RAW = process.env.DEVICE_KEY || 'local-dev-weighbridge-key-WB-1-change-me';
const KEY = /^[0-9a-f]{64}$/i.test(RAW) ? Buffer.from(RAW, 'hex') : Buffer.from(RAW, 'utf8');
const DEVICE = process.env.DEVICE_ID || 'WB-1';

export function reading(token, kg, { nonce = randomUUID(), signedAt = Math.floor(Date.now() / 1000) } = {}) {
  const k = Math.round(kg);
  const signature = createHmac('sha256', KEY).update(['millos-wb-v1', DEVICE, token, k, signedAt, nonce].join('|')).digest('hex');
  return { device: DEVICE, token, kg: k, signedAt, nonce, signature };
}

/** Request body for a live weighment of mt tonnes on this token. */
export const live = (token, mt, opts) => ({ manual: false, reading: reading(token, mt * 1000, opts) });
