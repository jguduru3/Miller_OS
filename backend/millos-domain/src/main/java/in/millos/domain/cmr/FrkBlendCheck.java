package in.millos.domain.cmr;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Fortified rice kernels must be blended at a set ratio (configured per scheme), within a tolerance. */
public final class FrkBlendCheck {
  private final BigDecimal riceKgPerKernelKg;
  private final BigDecimal tolerancePct;

  public FrkBlendCheck(BigDecimal riceKgPerKernelKg, BigDecimal tolerancePct) { this.riceKgPerKernelKg = riceKgPerKernelKg; this.tolerancePct = tolerancePct; }

  public BigDecimal requiredKernelsKg(BigDecimal riceKg) { return riceKg.divide(riceKgPerKernelKg, 3, RoundingMode.HALF_UP); }

  public boolean isWithinSpec(BigDecimal riceKg, BigDecimal kernelsKg) {
    BigDecimal required = requiredKernelsKg(riceKg);
    BigDecimal allowed = required.multiply(tolerancePct).divide(BigDecimal.valueOf(100), 3, RoundingMode.HALF_UP);
    return kernelsKg.subtract(required).abs().compareTo(allowed) <= 0;
  }
}
