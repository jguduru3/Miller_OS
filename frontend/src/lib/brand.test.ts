import { describe, expect, it } from 'vitest';
import { contrastWithWhite, mix } from './brand';

describe('branding colours', () => {
  it('measures contrast with white like the server', () => {
    expect(contrastWithWhite('#000000')).toBeCloseTo(21, 1);
    expect(contrastWithWhite('#1c69d4')).toBeGreaterThan(4.5);
    expect(contrastWithWhite('#f0a43a')).toBeLessThan(4.5);
  });
  it('mixes shades for hover and tint', () => {
    expect(mix('#000000', '#ffffff', 0.5)).toBe('#808080');
    expect(mix('#1c69d4', '#1c69d4', 0.3)).toBe('#1c69d4');
  });
});
