import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { MESSAGES } from './messages';
import { LANGUAGES, TABLES, fill, loadLanguage, translate, translateLoose, translateServer, type Lang } from './translate';

const placeholders = (s: string) => [...s.matchAll(/\{(\w+)\}/g)].map((m) => m[1]).sort();

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((f) => {
    const p = join(dir, f);
    if (statSync(p).isDirectory()) return f === 'locales' ? [] : sources(p);
    return /\.tsx?$/.test(f) && !f.includes('.test.') ? [p] : [];
  });
}

beforeAll(async () => { for (const code of Object.keys(LANGUAGES)) await loadLanguage(code as Lang); });

describe('interface languages', () => {
  it('offers English and ten Indian languages', () => {
    expect(Object.keys(LANGUAGES)).toEqual(['en', 'hi', 'te', 'ta', 'kn', 'ml', 'bn', 'pa', 'mr', 'gu', 'or']);
  });

  it('has no duplicate catalogue strings', () => {
    expect(new Set(MESSAGES).size).toBe(MESSAGES.length);
  });

  for (const code of Object.keys(LANGUAGES).filter((c) => c !== 'en') as Lang[]) {
    it(`${code}: translates every string, keeps every placeholder, has no stray keys`, () => {
      expect(LANGUAGES[code].missing()).toEqual([]);
      const table = TABLES[code] as Record<string, string>;
      const bad = MESSAGES.filter((k) => table[k] && placeholders(table[k]).join() !== placeholders(k).join());
      expect(bad).toEqual([]);
      expect(Object.keys(table).filter((k) => !(MESSAGES as readonly string[]).includes(k))).toEqual([]);
    });
  }

  const STATUTORY = ['GSTIN', 'HSN', 'IGST', 'CGST', 'SGST', 'IRN', 'PAN', 'MTBF', 'MTTR', 'ARN'];
  it('every visible string in the pages goes through the catalogue', () => {
    // JSX text that starts with a letter and is not inside {…}: an untranslated label.
    const offenders: string[] = [];
    for (const f of sources(join(__dirname, '..'))) {
      if (!f.endsWith('.tsx')) continue;
      const src = readFileSync(f, 'utf8');
      for (const m of src.matchAll(/(?<![=-])>\s*([A-Za-z][A-Za-z ,.'()/&-]{2,}?)\s*<(?=\/|[a-z])/g)) {
        if (m[1] === 'MillOS' || /^\w+\.\w+$/.test(m[1])) continue; // brand name; `api.get<T>(` generics
        if (STATUTORY.includes(m[1])) continue; // GST law's and maintenance's standard abbreviations, printed the same in every language
        offenders.push(`${f}: ${m[1]}`);
      }
    }
    expect(offenders).toEqual([]);
  });

  it('has every label the API sends as text (dashboard KPIs, target captions)', () => {
    // Mirrors DashboardService.kpi(...) and the mock; these reach the page through tl(), which the compiler cannot check.
    const fromApi = ['Paddy milled', 'Head rice yield', 'Broken in pack', 'Packed rice', 'Dispatch value', 'Energy intensity', 'Target', 'Spec'];
    expect(fromApi.filter((s) => !(MESSAGES as readonly string[]).includes(s))).toEqual([]);
    expect(translateLoose('hi', 'Paddy milled')).not.toBe('Paddy milled');
  });

  it('has every mill-setting label the backend catalogue sends', () => {
    // The Mill settings screen shows labels from SettingsCatalog.java; a setting added there must be translated here too.
    const java = readFileSync(join(__dirname, '../../../backend/millos-domain/src/main/java/in/millos/domain/admin/SettingsCatalog.java'), 'utf8');
    const labels = [...java.matchAll(/(?:num|bool|choice)\("[a-z]+", "[A-Za-z]+",.*?"([^"]+)", (?:true|false)\);/g)].map((m) => m[1]);
    expect(labels.length).toBeGreaterThanOrEqual(13);
    expect(labels.filter((l) => !(MESSAGES as readonly string[]).includes(l))).toEqual([]);
    expect(translateLoose('hi', 'Payments above this need approval (₹)')).not.toBe('Payments above this need approval (₹)');
  });

  it('has a translated title for every alert the backend raises', () => {
    const java = readFileSync(join(__dirname, '../../../backend/millos-app/src/main/java/in/millos/app/reports/ReportsService.java'), 'utf8');
    const codes = [...new Set([...java.matchAll(/new Alert\("([A-Z0-9_]+)"/g)].map((m) => m[1]))];
    expect(codes.length).toBeGreaterThanOrEqual(12);
    const page = readFileSync(join(__dirname, '../pages/Reports.tsx'), 'utf8');
    const titles = Object.fromEntries([...page.matchAll(/([A-Z0-9_]+): '([^']+)'/g)].map((m) => [m[1], m[2]]));
    expect(codes.filter((c) => !titles[c])).toEqual([]);
    expect(codes.map((c) => titles[c]).filter((t) => !(MESSAGES as readonly string[]).includes(t))).toEqual([]);
  });

  it('fills placeholders and falls back to English for unknown text', () => {
    expect(fill('Token #{n} opened', { n: 1578 })).toBe('Token #1578 opened');
    expect(translate('en', 'Token #{n} opened', { n: 7 })).toBe('Token #7 opened');
    expect(translateLoose('te', 'Some new label')).toBe('Some new label');
    expect(translate('te', 'Dashboard')).not.toBe('Dashboard');
  });

  it('translates the API rule messages, carrying the numbers and stages over', () => {
    expect(translateServer('en', 'Moisture 23% is above the 21% limit; reject or re-test')).toBe('Moisture 23% is above the 21% limit; reject or re-test');
    const hi = translateServer('hi', 'Moisture 23% is above the 21% limit; reject or re-test');
    expect(hi).toContain('23'); expect(hi).toContain('21'); expect(hi).not.toContain('reject or re-test');
    expect(translateServer('en', 'Token 1101 is at QUALITY, not GROSS_WEIGHT')).toBe('Token 1101 is at Quality, not Gross weight');
    expect(translateServer('en', 'Tare 31 MT must be lower than gross 30.2 MT')).toBe('Tare 31 MT must be lower than gross 30.2 MT');
    expect(translateServer('te', 'Something the client has never seen')).toBe('Something the client has never seen');
  });
});
