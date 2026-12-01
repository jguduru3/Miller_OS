import 'fake-indexeddb/auto';
import { describe, expect, it } from 'vitest';
import { fromDevice, saveOnDevice, sha256 } from './deviceFiles';

describe('files kept on the device', () => {
  it('fingerprints a file with SHA-256', async () => {
    expect(await sha256(new Blob(['abc']))).toBe('ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad');
  });
  it('saves a file under its fingerprint and reads it back unchanged', async () => {
    const blob = new Blob([new Uint8Array([137, 80, 78, 71, 1, 2, 3])], { type: 'image/png' });
    const sha = await sha256(blob);
    await saveOnDevice(sha, { blob, name: 'slip.png', type: 'image/png', savedAt: '2026-12-01T10:00:00Z' });
    const back = await fromDevice(sha);
    expect(back?.name).toBe('slip.png');
    expect(await sha256(back!.blob)).toBe(sha);
    expect(await fromDevice('0'.repeat(64))).toBeUndefined();
  });
});
