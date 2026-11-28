package in.millos.domain.metrics;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Period-over-period comparison used on dashboards: percent change to one decimal, none when there is no base. */
public final class Change {
  private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
  private Change() {}

  public static BigDecimal pct(BigDecimal current, BigDecimal previous) {
    if (current == null || previous == null || previous.signum() == 0) return null;
    return current.subtract(previous).multiply(HUNDRED).divide(previous, 1, RoundingMode.HALF_UP);
  }

  public static BigDecimal previousFrom(BigDecimal current, BigDecimal pctChange) {
    return current.multiply(HUNDRED).divide(HUNDRED.add(pctChange), 1, RoundingMode.HALF_UP);
  }
}
