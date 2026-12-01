// Files kept on this device (the mill's choice: photos and PDFs are not uploaded). IndexedDB holds the file, keyed by its
// SHA-256; the server keeps the description, key numbers and fingerprint. Photos are shrunk before saving (phone photos
// are several MB). The browser is asked to keep this storage (not evict it); clearing the browser's data still removes it.
const DB = 'millos-files', STORE = 'files';

function open(): Promise<IDBDatabase> {
  return new Promise((ok, fail) => {
    const r = indexedDB.open(DB, 1);
    r.onupgradeneeded = () => { r.result.createObjectStore(STORE); };
    r.onsuccess = () => ok(r.result); r.onerror = () => fail(r.error);
  });
}
async function run<T>(mode: IDBTransactionMode, f: (s: IDBObjectStore) => IDBRequest<T>): Promise<T> {
  const db = await open();
  return new Promise((ok, fail) => { const q = f(db.transaction(STORE, mode).objectStore(STORE)); q.onsuccess = () => ok(q.result); q.onerror = () => fail(q.error); });
}

export interface StoredFile { blob: Blob; name: string; type: string; savedAt: string }
// Stored as raw bytes, not a Blob: older Safari cannot keep Blobs in IndexedDB, and bytes clone the same everywhere.
interface Kept { bytes: ArrayBuffer; name: string; type: string; savedAt: string }

export async function sha256(blob: Blob): Promise<string> {
  const bytes = typeof blob.arrayBuffer === 'function' ? await blob.arrayBuffer() : await new Response(blob).arrayBuffer();
  const buf = await crypto.subtle.digest('SHA-256', bytes);
  return [...new Uint8Array(buf)].map((b) => b.toString(16).padStart(2, '0')).join('');
}

export async function saveOnDevice(sha: string, f: StoredFile) {
  const bytes = typeof f.blob.arrayBuffer === 'function' ? await f.blob.arrayBuffer() : await new Response(f.blob).arrayBuffer();
  const kept: Kept = { bytes, name: f.name, type: f.type, savedAt: f.savedAt };
  return run('readwrite', (s) => s.put(kept, sha));
}
export async function fromDevice(sha: string): Promise<StoredFile | undefined> {
  const k = await run<Kept | undefined>('readonly', (s) => s.get(sha) as IDBRequest<Kept | undefined>);
  return k && { blob: new Blob([k.bytes], { type: k.type }), name: k.name, type: k.type, savedAt: k.savedAt };
}

/** This device's id and name, kept with the attachment so others know where the file is. */
export function thisDevice(): { id: string; label: string } {
  let id = '';
  try { id = localStorage.getItem('millos.device') ?? ''; if (!id) { id = 'dev-' + crypto.randomUUID(); localStorage.setItem('millos.device', id); } } catch { id = 'dev-' + crypto.randomUUID(); }
  const ua = navigator.userAgent;
  const label = /Android/.test(ua) ? 'Android phone' : /iPhone|iPad/.test(ua) ? 'iPhone/iPad' : /Windows/.test(ua) ? 'Windows computer' : /Mac/.test(ua) ? 'Mac' : 'Browser';
  return { id, label };
}

/** Asks the browser not to evict the stored files when space runs low (granted on most installed or often-used sites). */
export const keepStorage = async () => { try { return await navigator.storage?.persist?.(); } catch { return false; } };

/** Photos over 400 KB are resized to at most 1600 px and saved as JPEG; PDFs and small images are kept as they are. */
export async function shrink(file: File): Promise<Blob> {
  if (!file.type.startsWith('image/') || file.size <= 400_000 || typeof createImageBitmap !== 'function') return file;
  const img = await createImageBitmap(file);
  const scale = Math.min(1, 1600 / Math.max(img.width, img.height));
  const c = document.createElement('canvas'); c.width = Math.round(img.width * scale); c.height = Math.round(img.height * scale);
  c.getContext('2d')!.drawImage(img, 0, 0, c.width, c.height);
  return new Promise((ok) => c.toBlob((b) => ok(b && b.size < file.size ? b : file), 'image/jpeg', 0.82));
}
