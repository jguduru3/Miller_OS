import { describe, expect, it } from 'vitest';
import { inr, segments, signedPct } from './format';

describe('formatting', () => {
  it('formats rupees in lakh and crore with Indian grouping', () => {
    expect(inr(126000000)).toBe('₹12.6 Cr');
    expect(inr(307237.6)).toBe('₹3.1 L');
    expect(inr(66000)).toBe('₹66,000');
  });
  it('shows change with a sign and a true minus', () => {
    expect(signedPct(4.2)).toBe('+4.2%');
    expect(signedPct(-0.6)).toBe('−0.6%');
    expect(signedPct(null)).toBe('');
  });
});

describe('segmented meter', () => {
  it('fills blocks in proportion and marks the target block', () => {
    expect(segments(52, 60, 52, 10)).toEqual({ filled: 9, targetIndex: 8 });
    expect(segments(4.27, 7, 5, 10)).toEqual({ filled: 6, targetIndex: 6 });
  });
  it('never overflows or goes negative', () => {
    expect(segments(500, 100, null, 10)).toEqual({ filled: 10, targetIndex: -1 });
    expect(segments(-3, 100, null, 10)).toEqual({ filled: 0, targetIndex: -1 });
  });
});

describe('rupees (exact, for bills)', () => {
  it('shows paise and Indian grouping', async () => {
    const { rupees } = await import('./format');
    expect(rupees(451100.8)).toBe('₹4,51,100.80');
    expect(rupees(0)).toBe('₹0.00');
  });
});
