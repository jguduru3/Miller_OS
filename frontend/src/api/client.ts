/** Error carrying the API's own wording (RFC 9457 problem detail), so desks can show business rules as-is. */
export class ApiError extends Error {
  constructor(message: string, readonly status: number, readonly offline = false) { super(message); }
}

export interface ClientOptions { token: () => string | null; fetch: typeof fetch; onUnauthorized: () => void }
export interface Api {
  get<T>(path: string): Promise<T>;
  post<T>(path: string, body?: unknown, opts?: { idempotencyKey?: string }): Promise<T>;
  put<T>(path: string, body?: unknown): Promise<T>;
  patch<T>(path: string, body?: unknown): Promise<T>;
  del<T>(path: string): Promise<T>;
  /** A file the API returns as text (an export), with the same sign-in and error handling. */
  getText(path: string): Promise<string>;
}

export function createClient(o: ClientOptions): Api {
  async function call<T>(method: string, path: string, body?: unknown, key?: string, raw = false): Promise<T> {
    const headers: Record<string, string> = { Accept: raw ? '*/*' : 'application/json' };
    const t = o.token();
    if (t) headers.Authorization = `Bearer ${t}`;
    if (body !== undefined) headers['Content-Type'] = 'application/json';
    if (key) headers['Idempotency-Key'] = key;
    let res: Response;
    try {
      res = await o.fetch(path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
    } catch {
      throw new ApiError('No connection to the server', 0, true);
    }
    if (res.status === 401) { o.onUnauthorized(); throw new ApiError('Please sign in again', 401); }
    const text = await res.text();
    if (raw && res.ok) return text as T;
    let data: { detail?: string; title?: string } | null = null;
    try { data = text ? JSON.parse(text) : null; } catch { /* not JSON (proxy error page) */ }
    if (!res.ok) throw new ApiError(errorMessage(res.status, data), res.status, res.status >= 502);
    return data as T;
  }
  return {
    get: (p) => call('GET', p),
    post: (p, b, opts) => call('POST', p, b, opts?.idempotencyKey),
    put: (p, b) => call('PUT', p, b),
    patch: (p, b) => call('PATCH', p, b),
    del: (p) => call('DELETE', p),
    getText: (p) => call<string>('GET', p, undefined, undefined, true),
  };
}


/** The API's own wording where it gives one; plain words for framework errors that carry none. */
function errorMessage(status: number, data: { detail?: string; title?: string } | null): string {
  const detail = data?.detail;
  if (status === 403 && (!detail || detail === 'Forbidden' || detail === 'Access Denied')) return 'You do not have permission for this action';
  if (status === 400 && (!detail || /^(Invalid request content|Failed to read request|Required parameter|Method parameter)/.test(detail))) return 'Some fields are missing or invalid';
  return detail ?? data?.title ?? `Request failed (${status})`;
}
