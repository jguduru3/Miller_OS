// A mill's colour applied to the whole app: the accent, its hover shade and its light tint come from one colour.
export interface Branding { millName: string; demo: boolean; displayName: string | null; primaryColor: string | null; dashboardTiles: string[]; allTiles: string[] }

const parse = (hex: string) => [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16));
const toHex = (c: number[]) => '#' + c.map((v) => Math.max(0, Math.min(255, Math.round(v))).toString(16).padStart(2, '0')).join('');
export const mix = (hex: string, other: string, share: number) => { const a = parse(hex), b = parse(other); return toHex(a.map((v, i) => v + (b[i] - v) * share)); };

/** Contrast with white text, as the server checks it (WCAG); 4.5 or more reads well. */
export function contrastWithWhite(hex: string) {
  const l = parse(hex).map((c) => { const s = c / 255; return s <= 0.03928 ? s / 12.92 : ((s + 0.055) / 1.055) ** 2.4; });
  return 1.05 / (0.2126 * l[0] + 0.7152 * l[1] + 0.0722 * l[2] + 0.05);
}

export function applyBranding(color: string | null) {
  const r = document.documentElement.style;
  if (!color) { ['--blue', '--blue-hover', '--blue-050', '--blue-300', '--c1'].forEach((v) => r.removeProperty(v)); return; }
  r.setProperty('--blue', color); r.setProperty('--c1', color);
  r.setProperty('--blue-hover', mix(color, '#000000', 0.18));
  r.setProperty('--blue-300', mix(color, '#ffffff', 0.45));
  r.setProperty('--blue-050', mix(color, '#ffffff', 0.9));
}
