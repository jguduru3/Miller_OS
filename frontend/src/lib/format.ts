const grouping = new Intl.NumberFormat('en-IN', { maximumFractionDigits: 0 });

/** Rupees in crore and lakh for headline figures, Indian grouping below one lakh. */
export function inr(n: number): string {
  const a = Math.abs(n), s = n < 0 ? '−' : '';
  if (a >= 1e7) return `${s}₹${(a / 1e7).toFixed(1)} Cr`;
  if (a >= 1e5) return `${s}₹${(a / 1e5).toFixed(1)} L`;
  return `${s}₹${grouping.format(a)}`;
}

export function num(n: number | null | undefined, digits = 0): string {
  if (n == null || Number.isNaN(n)) return '–';
  return new Intl.NumberFormat('en-IN', { minimumFractionDigits: digits, maximumFractionDigits: digits }).format(n);
}

export function signedPct(p: number | null | undefined): string {
  if (p == null) return '';
  return `${p >= 0 ? '+' : '−'}${Math.abs(p).toFixed(1)}%`;
}

/** Blocks of a segmented "loading bar" meter: how many are filled and which block marks the target (-1 for none). */
export function segments(value: number, max: number, target: number | null, n: number): { filled: number; targetIndex: number } {
  const clamp = (x: number) => Math.max(0, Math.min(n, x));
  const filled = max > 0 ? clamp(Math.round((value / max) * n)) : 0;
  const targetIndex = target == null || max <= 0 ? -1 : clamp(Math.round((target / max) * n)) - 1;
  return { filled, targetIndex };
}

/** Exact amount for bills and registers: ₹4,51,100.80 */
export function rupees(n: number): string {
  return `${n < 0 ? '−' : ''}₹${num(Math.abs(n), 2)}`;
}

const pad = (n: number) => String(n).padStart(2, '0');
const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
const valid = (iso: string) => { const d = new Date(iso); return Number.isNaN(d.getTime()) ? null : d; };

/** 18:08 (local time, 24-hour; Latin digits as on mill registers). */
export function time(iso: string): string { const d = valid(iso); return d ? `${pad(d.getHours())}:${pad(d.getMinutes())}` : '–'; }

/** 04 Dec 2026 */
export function date(iso: string): string { const d = valid(iso); return d ? `${pad(d.getDate())} ${MONTHS[d.getMonth()]} ${d.getFullYear()}` : '–'; }

/** 28 Nov, 18:06 */
export function dateTime(iso: string): string { const d = valid(iso); return d ? `${pad(d.getDate())} ${MONTHS[d.getMonth()]}, ${time(iso)}` : '–'; }
