import { ApiError, createClient } from './client';

const res = (status: number, body: unknown) => new Response(body == null ? null : JSON.stringify(body), { status, headers: { 'Content-Type': status >= 400 ? 'application/problem+json' : 'application/json' } });

describe('API client', () => {
  it('sends the bearer token and idempotency key and parses JSON', async () => {
    const calls: RequestInit[] = [];
    const api = createClient({ token: () => 'abc', fetch: async (_u, init) => { calls.push(init!); return res(200, { ok: 1 }); }, onUnauthorized: () => {} });
    expect(await api.post('/api/v1/x', { a: 1 }, { idempotencyKey: 'dev:1' })).toEqual({ ok: 1 });
    const h = calls[0].headers as Record<string, string>;
    expect(h.Authorization).toBe('Bearer abc');
    expect(h['Idempotency-Key']).toBe('dev:1');
  });
  it('returns an export as raw text, and still reports the rule text on refusal', async () => {
    const xml = '<?xml version="1.0"?><ENVELOPE/>';
    const ok = createClient({ token: () => 't', fetch: async () => new Response(xml, { status: 200, headers: { 'Content-Type': 'application/xml' } }), onUnauthorized: () => {} });
    expect(await ok.getText('/x')).toBe(xml);
    const bad = createClient({ token: () => 't', fetch: async () => res(422, { title: 'Business rule', detail: 'Export at most one year at a time' }), onUnauthorized: () => {} });
    await expect(bad.getText('/x')).rejects.toThrow('Export at most one year at a time');
  });

  it('turns a problem response into an ApiError carrying the rule text', async () => {
    const api = createClient({ token: () => 't', fetch: async () => res(422, { title: 'Business rule', detail: 'Wait for a stable reading before capturing' }), onUnauthorized: () => {} });
    const e = (await api.post("/x", {}).catch((x: unknown) => x)) as ApiError;
    expect(e).toBeInstanceOf(ApiError);
    expect(e.status).toBe(422);
    expect(e.message).toBe('Wait for a stable reading before capturing');
  });
  it('signals sign-out on 401 and reports network failure distinctly', async () => {
    let out = 0;
    const api = createClient({ token: () => 't', fetch: async () => res(401, null), onUnauthorized: () => { out++; } });
    await api.get('/x').catch(() => {});
    expect(out).toBe(1);
    const off = createClient({ token: () => 't', fetch: async () => { throw new TypeError('Failed to fetch'); }, onUnauthorized: () => {} });
    const e = (await off.get("/x").catch((x: unknown) => x)) as ApiError;
    expect(e.offline).toBe(true);
  });
});
