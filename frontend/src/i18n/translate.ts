// Translation lookup, placeholder filling and translation of the API's own English messages.
import { MESSAGES, type MessageKey } from './messages';

export type Lang = 'en' | 'hi' | 'te' | 'ta' | 'kn' | 'ml' | 'bn' | 'pa' | 'mr' | 'gu' | 'or';
export type Vars = Record<string, string | number>;
export type Table = Partial<Record<MessageKey, string>>;

const NAMES: Record<Lang, string> = { en: 'English', hi: 'हिन्दी', te: 'తెలుగు', ta: 'தமிழ்', kn: 'ಕನ್ನಡ', ml: 'മലയാളം', bn: 'বাংলা', pa: 'ਪੰਜਾਬੀ', mr: 'मराठी', gu: 'ગુજરાતી', or: 'ଓଡ଼ିଆ' };
// Each language is its own chunk, fetched when chosen; until it arrives the page shows English.
const LOADERS = import.meta.glob<{ default: Table }>('./locales/*.ts');
export const TABLES: Partial<Record<Lang, Table>> = { en: {} };

export async function loadLanguage(lang: Lang): Promise<void> {
  if (TABLES[lang]) return;
  const load = LOADERS[`./locales/${lang}.ts`];
  if (load) TABLES[lang] = (await load()).default;
}
const KNOWN = new Set<string>(MESSAGES);

export const LANGUAGES = Object.fromEntries((Object.keys(NAMES) as Lang[]).map((code) => [code, {
  name: NAMES[code],
  /** Keys without a translation; load the language first. */
  missing: () => (code === 'en' ? [] : MESSAGES.filter((k) => !TABLES[code]?.[k])),
}])) as Record<Lang, { name: string; missing(): MessageKey[] }>;

export function fill(s: string, vars?: Vars): string {
  return vars ? s.replace(/\{(\w+)\}/g, (m, k: string) => (k in vars ? String(vars[k]) : m)) : s;
}

/** Catalogue key → this language (English when not translated). */
export function translate(lang: string, key: MessageKey, vars?: Vars): string {
  return fill(TABLES[lang as Lang]?.[key] ?? key, vars);
}

/** For text that may or may not be in the catalogue (enum codes, KPI labels sent by the API): translate when known, else show as-is. */
export function translateLoose(lang: string, text: string, vars?: Vars): string {
  return KNOWN.has(text) ? translate(lang, text as MessageKey, vars) : fill(text, vars);
}

/**
 * The API answers in English with the business rule's own wording. Each pattern maps one server sentence to its
 * catalogue template; captured values (numbers, token numbers, stages) are carried over, stage codes translated too.
 * Unknown messages are shown unchanged rather than hidden.
 */
const SERVER: [RegExp, MessageKey, string[]][] = [
  [/^Moisture ([\d.]+)% is above the ([\d.]+)% (?:reject )?limit(?:; reject or re-test)?$/, 'Moisture {m}% is above the {limit}% limit; reject or re-test', ['m', 'limit']],
  [/^Tare ([\d.]+) MT must be lower than gross ([\d.]+) MT$/, 'Tare {tare} MT must be lower than gross {gross} MT', ['tare', 'gross']],
  [/^Tare weight must be lower than gross weight$/, 'Tare weight must be lower than gross weight', []],
  [/^Token #?(\d+) is at (\w+), not (\w+)$/, 'Token {n} is at {stage}, not {expected}', ['n', 'stage', 'expected']],
  [/^Token #?(\d+) is closed \((\w+)\)$/, 'Token {n} is closed ({stage})', ['n', 'stage']],
  [/^Token #?(\d+) is not waiting for a weighment$/, 'Token {n} is not waiting for a weighment', ['n']],
  [/^Token #?(\d+) is not ready for billing \(stage (\w+)\)$/, 'Token {n} is not ready for billing (stage {stage})', ['n', 'stage']],
  [/^Vehicle (.+) already has an open token #(\d+)$/, 'Vehicle {vehicle} already has an open token #{n}', ['vehicle', 'n']],
  [/^Only a load at the gate or quality desk can be rejected$/, 'Only a load at the gate or quality desk can be rejected', []],
  [/^(.+) does not work at the (\w+) desk$/, '{user} does not work at the {desk} desk', ['user', 'desk']],
  [/^A manual weight needs a reason$/, 'A manual weight needs a reason', []],
  [/^A rejection needs a reason$/, 'A rejection needs a reason', []],
  [/^Bags unloaded must be positive$/, 'Bags unloaded must be positive', []],
  [/^Choose the godown or silo the paddy was unloaded into$/, 'Choose the godown or silo the paddy was unloaded into', []],
  [/^Only the gate desk can open a token$/, 'Only the gate desk can open a token', []],
  [/^Vehicle number is required$/, 'Vehicle number is required', []],
  [/^Wait for a stable reading before capturing$/, 'Wait for a stable reading before capturing', []],
  [/^Weight must be positive$/, 'Weight must be positive', []],
  [/^Unknown plant\b.*$/, 'This plant does not belong to your mill', []],
  [/^No book stock at that location$/, 'No book stock at that location', []],
  [/^The database refused this change$/, 'The database refused this change', []],
  [/^This mill's account is suspended or closed\. Contact MillOS support\.$/, "This mill's account is suspended or closed. Contact MillOS support.", []],
  [/^No connection to the server$/, 'No connection to the server', []],
  [/^Please sign in again$/, 'Please sign in again', []],
  [/^You do not have permission for this action$/, 'You do not have permission for this action', []],
  [/^Some fields are missing or invalid$/, 'Some fields are missing or invalid', []],
  [/^Request failed \((\d+)\)$/, 'Request failed ({status})', ['status']],
  // Dashboard attention items
  [/^CMR deadline risk · (.+)$/, 'CMR deadline risk · {what}', ['what']],
  [/^Projected shortfall ([\d.]+) MT, (-?\d+) days left$/, 'Projected shortfall {mt} MT, {days} days left', ['mt', 'days']],
  [/^Mass balance exception · (.+)$/, 'Mass balance exception · {lot}', ['lot']],
  [/^([\d.]+)% of paddy unaccounted$/, '{pct}% of paddy unaccounted', ['pct']],
  [/^Vehicle rejected · Token (\d+)$/, 'Vehicle rejected · Token {n}', ['n']],
  [/^Manual weight · Token (\d+)$/, 'Manual weight · Token {n}', ['n']],
  [/^QC failed · (.+)$/, 'QC failed · {what}', ['what']],
  [/^Broken ([\d.]+)% above spec$/, 'Broken {pct}% above spec', ['pct']],
];

export const STAGE_LABEL: Record<string, MessageKey> = {
  GATE_ENTRY: 'Gate entry', QUALITY: 'Quality', GROSS_WEIGHT: 'Gross weight', UNLOADING: 'Unloading', TARE_WEIGHT: 'Tare weight',
  BILLING: 'Billing', GATE_PASS: 'Gate pass', EXITED: 'Exited', REJECTED: 'Rejected', CANCELLED: 'Cancelled',
};
const DESK_LABEL: Record<string, MessageKey> = { GATE: 'Gate desk', QUALITY: 'Quality desk', WEIGHBRIDGE: 'Weighbridge', YARD: 'Yard', OFFICE: 'Office' };

export function translateServer(lang: string, message: string): string {
  for (const [re, key, names] of SERVER) {
    const m = message.match(re);
    if (!m) continue;
    const vars: Vars = {};
    names.forEach((n, i) => {
      const v = m[i + 1];
      vars[n] = STAGE_LABEL[v] ? translate(lang, STAGE_LABEL[v]) : DESK_LABEL[v] ? translate(lang, DESK_LABEL[v]) : v;
    });
    return translate(lang, key, vars);
  }
  return message;
}
