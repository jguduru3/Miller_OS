// Mirrors in.millos.domain.access.AccessPolicy so the UI only offers what the API will allow.
// The API remains the authority; this only decides what to show.
export type Module = 'GATE' | 'PURCHASE' | 'INVENTORY' | 'PRODUCTION' | 'QC' | 'SALES' | 'ACCOUNTS' | 'CMR' | 'MAINTENANCE' | 'ENERGY' | 'LABOUR' | 'REPORTS' | 'AUDIT' | 'SETTINGS' | 'PLATFORM';
export type Action = 'VIEW' | 'CREATE' | 'EDIT' | 'APPROVE' | 'CANCEL' | 'EXPORT';
export type Page = 'dashboard' | 'reports' | 'gate' | 'production' | 'qc' | 'purchase' | 'sales' | 'notes' | 'accounts' | 'gst' | 'stock' | 'maintenance' | 'energy' | 'labour' | 'cmr' | 'parties' | 'users' | 'settings' | 'weighbridges' | 'audit' | 'import' | 'branding' | 'mills' | 'items' | 'plan' | 'bank' | 'messaging' | 'analytics' | 'ledger';

const ALL: Action[] = ['VIEW', 'CREATE', 'EDIT', 'APPROVE', 'CANCEL', 'EXPORT'];
const READ: Action[] = ['VIEW', 'EXPORT'];
const WORK: Action[] = ['VIEW', 'CREATE', 'EDIT', 'EXPORT'];
const MODULES: Module[] = ['GATE', 'PURCHASE', 'INVENTORY', 'PRODUCTION', 'QC', 'SALES', 'ACCOUNTS', 'CMR', 'MAINTENANCE', 'ENERGY', 'LABOUR', 'REPORTS', 'AUDIT', 'SETTINGS'];

const ROLES: Record<string, Partial<Record<Module, Action[]>>> = {
  OWNER: Object.fromEntries(MODULES.map((m) => [m, ALL])),
  MILL_MANAGER: { ...Object.fromEntries((['GATE', 'PURCHASE', 'INVENTORY', 'PRODUCTION', 'QC', 'SALES', 'CMR', 'MAINTENANCE', 'ENERGY', 'LABOUR', 'REPORTS'] as Module[]).map((m) => [m, ALL])), ACCOUNTS: READ },
  PURCHASE_MANAGER: { PURCHASE: ALL, GATE: READ, REPORTS: READ },
  PRODUCTION_MANAGER: { PRODUCTION: ALL, INVENTORY: WORK, QC: READ },
  QC_MANAGER: { QC: ALL, PRODUCTION: READ, GATE: ['VIEW'] },
  STORE_MANAGER: { INVENTORY: ALL, GATE: READ, LABOUR: WORK },
  WEIGHBRIDGE_OPERATOR: { GATE: ['VIEW', 'CREATE'] },
  GATE_WATCHMAN: { GATE: ['VIEW', 'CREATE'] },
  ACCOUNTANT: { ACCOUNTS: WORK, PURCHASE: READ, SALES: READ, REPORTS: READ, LABOUR: WORK },
  CA: { ACCOUNTS: READ, REPORTS: READ, AUDIT: READ },
  MAINTENANCE: { MAINTENANCE: WORK, ENERGY: WORK },
  SALES: { SALES: WORK, INVENTORY: READ },
  PLATFORM_ADMIN: { PLATFORM: ALL },
};

export function can(roles: string[] | undefined, m: Module, a: Action): boolean {
  return (roles ?? []).some((r) => ROLES[r]?.[m]?.includes(a) ?? false);
}

/** A page shows when the user may view any one of its modules. */
const PAGE_NEEDS: [Page, Module[]][] = [['dashboard', ['REPORTS']], ['reports', ['REPORTS']], ['gate', ['GATE']], ['production', ['PRODUCTION']], ['qc', ['QC']], ['purchase', ['PURCHASE']], ['sales', ['SALES']], ['notes', ['SALES']],
  ['accounts', ['ACCOUNTS']], ['gst', ['ACCOUNTS']], ['stock', ['INVENTORY']], ['maintenance', ['MAINTENANCE']], ['energy', ['ENERGY']], ['labour', ['LABOUR']], ['cmr', ['CMR']], ['parties', ['PURCHASE', 'ACCOUNTS', 'SETTINGS']], ['users', ['SETTINGS']], ['settings', ['SETTINGS']], ['weighbridges', ['SETTINGS']], ['audit', ['AUDIT']], ['import', []], ['branding', ['SETTINGS']], ['mills', ['PLATFORM']], ['items', ['INVENTORY']], ['plan', ['PRODUCTION']], ['bank', ['ACCOUNTS']], ['messaging', ['SETTINGS']], ['analytics', ['REPORTS']], ['ledger', ['ACCOUNTS']]];

/** Pages also open to those who do the work elsewhere: production staff report breakdowns (they see machines stop first). */
/** Spreadsheet imports and who may run each: whoever approves that kind of record. */
export const IMPORTS: { kind: 'parties' | 'customers' | 'workers' | 'opening-stock'; modules: Module[] }[] = [
  { kind: 'parties', modules: ['SETTINGS', 'PURCHASE'] }, { kind: 'customers', modules: ['SALES'] },
  { kind: 'workers', modules: ['LABOUR'] }, { kind: 'opening-stock', modules: ['INVENTORY'] }];
export const canImport = (roles: string[], kind: string) => IMPORTS.some((i) => i.kind === kind && i.modules.some((m) => can(roles, m, 'APPROVE')));

const ALSO_FOR: Partial<Record<Page, (roles: string[]) => boolean>> = { maintenance: (roles) => can(roles, 'PRODUCTION', 'CREATE'),
  import: (roles) => IMPORTS.some((i) => canImport(roles, i.kind)) };

export function navFor(roles: string[]): Page[] {
  return PAGE_NEEDS.filter(([p, ms]) => ms.some((m) => can(roles, m, 'VIEW')) || (ALSO_FOR[p]?.(roles) ?? false)).map(([p]) => p);
}
