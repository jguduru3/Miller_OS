import { OfflineQueue, type SendResult } from './queue';

class MemoryStorage { m = new Map<string, string>(); getItem(k: string) { return this.m.get(k) ?? null; } setItem(k: string, v: string) { this.m.set(k, v); } removeItem(k: string) { this.m.delete(k); } }

const cmd = (n: number) => ({ path: `/api/v1/gate/tokens/t${n}/weighments`, body: { mt: 28.42 + n }, label: `Gross #${n}` });

describe('offline command queue', () => {
  it('gives every command a stable idempotency key and survives a reload', () => {
    const s = new MemoryStorage();
    const q = new OfflineQueue(s, 'desk-1');
    const a = q.enqueue(cmd(1)); const b = q.enqueue(cmd(2));
    expect(a.idempotencyKey).toBe('desk-1:1');
    expect(b.idempotencyKey).toBe('desk-1:2');
    const again = new OfflineQueue(s, 'desk-1');
    expect(again.pending().map((c) => c.idempotencyKey)).toEqual(['desk-1:1', 'desk-1:2']);
    expect(again.enqueue(cmd(3)).idempotencyKey).toBe('desk-1:3');
  });

  it('sends in order, drops applied and rule-rejected commands, keeps the rest when the network fails', async () => {
    const q = new OfflineQueue(new MemoryStorage(), 'desk-1');
    q.enqueue(cmd(1)); q.enqueue(cmd(2)); q.enqueue(cmd(3));
    const seen: string[] = [];
    const send = async (c: { idempotencyKey: string }): Promise<SendResult> => {
      seen.push(c.idempotencyKey);
      if (c.idempotencyKey === 'desk-1:1') return { kind: 'applied' };
      if (c.idempotencyKey === 'desk-1:2') return { kind: 'rejected', message: 'Token is closed' };
      return { kind: 'offline' };
    };
    const r = await q.flush(send);
    expect(seen).toEqual(['desk-1:1', 'desk-1:2', 'desk-1:3']);
    expect(r).toEqual({ applied: 1, rejected: [{ label: 'Gross #2', message: 'Token is closed' }], remaining: 1 });
    expect(q.pending().map((c) => c.idempotencyKey)).toEqual(['desk-1:3']);
  });

  it('stops at the first network failure so order is kept', async () => {
    const q = new OfflineQueue(new MemoryStorage(), 'd');
    q.enqueue(cmd(1)); q.enqueue(cmd(2));
    const seen: string[] = [];
    await q.flush(async (c) => { seen.push(c.idempotencyKey); return { kind: 'offline' }; });
    expect(seen).toEqual(['d:1']);
    expect(q.pending()).toHaveLength(2);
  });
});
