package in.millos.domain.yield;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

/** Paddy in must equal every output plus declared moisture loss; anything else beyond tolerance is an exception. */
public final class MassBalance {
  private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
  private final BigDecimal tolerancePct;

  public MassBalance(BigDecimal tolerancePct) { this.tolerancePct = tolerancePct; }

  public MassBalanceResult evaluate(BigDecimal inputKg, Map<Fraction, BigDecimal> outputsKg) {
    if (inputKg == null || inputKg.signum() <= 0) throw new IllegalArgumentException("Paddy input must be positive");
    BigDecimal out = BigDecimal.ZERO, rice = BigDecimal.ZERO;
    for (var e : outputsKg.entrySet()) {
      out = out.add(e.getValue());
      if (e.getKey().isRice()) rice = rice.add(e.getValue());
    }
    BigDecimal unaccounted = inputKg.subtract(out);
    BigDecimal unaccountedPct = pct(unaccounted, inputKg);
    BigDecimal head = outputsKg.getOrDefault(Fraction.HEAD_RICE, BigDecimal.ZERO);
    return new MassBalanceResult(pct(head, inputKg), pct(rice, inputKg), unaccounted, unaccountedPct, unaccountedPct.abs().compareTo(tolerancePct) > 0);
  }

  private static BigDecimal pct(BigDecimal part, BigDecimal whole) { return part.multiply(HUNDRED).divide(whole, 2, RoundingMode.HALF_UP); }
}
