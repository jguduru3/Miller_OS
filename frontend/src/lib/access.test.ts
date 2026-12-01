import { can, canImport, navFor } from './access';

describe('access (mirrors the backend AccessPolicy)', () => {
  it('weighbridge operator sees only the gate desk', () => {
    expect(navFor(['WEIGHBRIDGE_OPERATOR'])).toEqual(['gate']);
  });
  it('owner sees every built module', () => {
    expect(navFor(['OWNER'])).toEqual(['dashboard', 'reports', 'gate', 'production', 'qc', 'purchase', 'sales', 'notes', 'accounts', 'gst', 'stock', 'maintenance', 'energy', 'labour', 'cmr', 'parties', 'users', 'settings', 'weighbridges', 'audit', 'import', 'branding', 'items', 'plan', 'bank', 'messaging', 'analytics', 'ledger']);
  });
  it('only the owner manages users and settings; purchase and accounts staff keep the party master', () => {
    expect(navFor(['MILL_MANAGER'])).not.toContain('users');
    expect(navFor(['ACCOUNTANT'])).toContain('parties');
    expect(navFor(['ACCOUNTANT'])).not.toContain('settings');
    expect(navFor(['PURCHASE_MANAGER'])).toContain('parties');
    expect(navFor(['GATE_WATCHMAN'])).not.toContain('parties');
    expect(navFor(['MAINTENANCE'])).toEqual(['maintenance', 'energy']);
    expect(navFor(['PRODUCTION_MANAGER'])).toContain('maintenance');
    expect(navFor(['SALES'])).not.toContain('maintenance');
    expect(navFor(['QC_MANAGER'])).not.toContain('maintenance'); // views production but does not run it
  });
  it('salesperson sees sales and stock, not the gate or production', () => {
    const nav = navFor(['SALES']);
    expect(nav).toContain('sales'); expect(nav).toContain('stock');
    expect(nav).not.toContain('gate'); expect(nav).not.toContain('production');
    expect(can(['SALES'], 'SALES', 'CANCEL')).toBe(false);
  });
  it('chartered accountant sees the dashboard and accounts, read only, and cannot act at the gate', () => {
    expect(navFor(['CA'])).toEqual(['dashboard', 'reports', 'accounts', 'gst', 'parties', 'audit', 'bank', 'analytics', 'ledger']);
    expect(navFor(['ACCOUNTANT'])).toContain('labour');
    expect(navFor(['CA'])).not.toContain('labour');
    // Import: whoever approves that kind of record; the page offers only what they may import.
    expect(navFor(['ACCOUNTANT'])).not.toContain('import');
    // The platform team sees only its console; mills never see it.
    expect(navFor(['PLATFORM_ADMIN'])).toEqual(['mills']);
    expect(navFor(['OWNER'])).not.toContain('mills');
    expect(navFor(['STORE_MANAGER'])).toContain('import');
    expect(canImport(['STORE_MANAGER'], 'opening-stock')).toBe(true);
    expect(canImport(['STORE_MANAGER'], 'parties')).toBe(false);
    expect(canImport(['SALES'], 'customers')).toBe(false);
    expect(can(['CA'], 'GATE', 'CREATE')).toBe(false);
    expect(can(['CA'], 'ACCOUNTS', 'CREATE')).toBe(false);
    expect(can(['ACCOUNTANT'], 'ACCOUNTS', 'CREATE')).toBe(true);
    expect(can(['ACCOUNTANT'], 'ACCOUNTS', 'APPROVE')).toBe(false);
  });
  it('QC lab sees the gate queue and may record quality but not open tokens', () => {
    expect(can(['QC_MANAGER'], 'GATE', 'VIEW')).toBe(true);
    expect(can(['QC_MANAGER'], 'QC', 'CREATE')).toBe(true);
    expect(can(['QC_MANAGER'], 'GATE', 'CREATE')).toBe(false);
  });
  it('roles combine', () => {
    expect(navFor(['STORE_MANAGER', 'PURCHASE_MANAGER'])).toEqual(['dashboard', 'reports', 'gate', 'purchase', 'stock', 'labour', 'parties', 'import', 'items', 'analytics']);
  });
  it('production manager runs lots and approves corrections; only the owner manages weighbridge keys', () => {
    expect(navFor(['PRODUCTION_MANAGER'])).toEqual(['production', 'qc', 'stock', 'maintenance', 'items', 'plan']);
    expect(can(['PRODUCTION_MANAGER'], 'QC', 'CREATE')).toBe(false);
    expect(navFor(['QC_MANAGER'])).toEqual(['gate', 'production', 'qc', 'plan']);
    expect(can(['QC_MANAGER'], 'QC', 'APPROVE')).toBe(true);
    expect(can(['PRODUCTION_MANAGER'], 'PRODUCTION', 'APPROVE')).toBe(true);
    expect(can(['QC_MANAGER'], 'PRODUCTION', 'APPROVE')).toBe(false);
    expect(navFor(['MILL_MANAGER'])).not.toContain('weighbridges');
    expect(can(['OWNER'], 'SETTINGS', 'APPROVE')).toBe(true);
  });
});
