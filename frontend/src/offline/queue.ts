// Commands captured at a desk are queued here first, so the gate keeps working when the internet drops.
// Each command carries deviceId:sequence as its Idempotency-Key, which the API applies exactly once.
export interface QueuedCommand { idempotencyKey: string; path: string; body: unknown; label: string; queuedAt: string }
export type SendResult = { kind: 'applied' } | { kind: 'rejected'; message: string } | { kind: 'offline' };
export interface StorageLike { getItem(k: string): string | null; setItem(k: string, v: string): void; removeItem(k: string): void }
interface State { seq: number; items: QueuedCommand[] }

export class OfflineQueue {
  private readonly key: string;

  constructor(private readonly storage: StorageLike, private readonly device: string) { this.key = `millos.queue.${device}`; }

  private read(): State { try { return JSON.parse(this.storage.getItem(this.key) ?? '') as State; } catch { return { seq: 0, items: [] }; } }
  private write(s: State) { this.storage.setItem(this.key, JSON.stringify(s)); }

  enqueue(c: { path: string; body: unknown; label: string }): QueuedCommand {
    const s = this.read();
    const q: QueuedCommand = { ...c, idempotencyKey: `${this.device}:${s.seq + 1}`, queuedAt: new Date().toISOString() };
    this.write({ seq: s.seq + 1, items: [...s.items, q] });
    return q;
  }

  pending(): QueuedCommand[] { return this.read().items; }

  async flush(send: (c: QueuedCommand) => Promise<SendResult>) {
    let applied = 0;
    const rejected: { label: string; message: string }[] = [];
    for (const c of this.pending()) {
      const r = await send(c);
      if (r.kind === 'offline') break;
      if (r.kind === 'applied') applied++; else rejected.push({ label: c.label, message: r.message });
      const s = this.read();
      this.write({ ...s, items: s.items.filter((x) => x.idempotencyKey !== c.idempotencyKey) });
    }
    return { applied, rejected, remaining: this.pending().length };
  }
}
