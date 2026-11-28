import { can, navFor } from './access';

describe('access (mirrors the backend AccessPolicy)', () => {
  it('weighbridge operator sees only the gate desk', () => {
    expect(navFor(['WEIGHBRIDGE_OPERATOR'])).toEqual(['gate']);
  });
  it('owner sees every built module', () => {
    expect(navFor(['OWNER'])).toEqual(['dashboard', 'gate', 'purchase', 'stock', 'cmr']);
  });
  it('chartered accountant sees the dashboard only and cannot act at the gate', () => {
    expect(navFor(['CA'])).toEqual(['dashboard']);
    expect(can(['CA'], 'GATE', 'CREATE')).toBe(false);
  });
  it('QC lab sees the gate queue and may record quality but not open tokens', () => {
    expect(can(['QC_MANAGER'], 'GATE', 'VIEW')).toBe(true);
    expect(can(['QC_MANAGER'], 'QC', 'CREATE')).toBe(true);
    expect(can(['QC_MANAGER'], 'GATE', 'CREATE')).toBe(false);
  });
  it('roles combine', () => {
    expect(navFor(['STORE_MANAGER', 'PURCHASE_MANAGER'])).toEqual(['dashboard', 'gate', 'purchase', 'stock']);
  });
});
