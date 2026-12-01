package in.millos.domain.reports;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Gross margin of a milling lot: what its outputs are worth at recent selling prices against what its paddy cost, before
 * processing costs. A fraction without a recent price, or paddy without a known cost, makes the result incomplete and
 * says which; nothing is guessed. Quantities in quintals, rates per quintal.
 */
public final class LotMargin {
  private LotMargin() {}

  public record Output(String fraction, String item, BigDecimal qtl, BigDecimal ratePerQtl) {}
  public record Result(BigDecimal inputQtl, BigDecimal paddyCost, BigDecimal outputValue, BigDecimal margin, BigDecimal marginPct,
                       BigDecimal marginPerQtlPaddy, List<String> missingPrices, boolean paddyCostKnown, boolean complete) {}

  public static Result of(BigDecimal inputQtl, BigDecimal paddyCostPerQtl, List<Output> outputs) {
    BigDecimal value = BigDecimal.ZERO;
    List<String> missing = new ArrayList<>();
    for (Output o : outputs) {
      if (o.qtl() == null || o.qtl().signum() <= 0) continue;
      if (o.ratePerQtl() == null) { missing.add(o.item()); continue; }
      value = value.add(o.qtl().multiply(o.ratePerQtl()));
    }
    value = value.setScale(2, RoundingMode.HALF_UP);
    boolean costKnown = paddyCostPerQtl != null && inputQtl != null && inputQtl.signum() > 0;
    BigDecimal cost = costKnown ? inputQtl.multiply(paddyCostPerQtl).setScale(2, RoundingMode.HALF_UP) : null;
    boolean complete = costKnown && missing.isEmpty();
    BigDecimal margin = complete ? value.subtract(cost) : null;
    BigDecimal pct = complete && cost.signum() > 0 ? margin.multiply(BigDecimal.valueOf(100)).divide(cost, 2, RoundingMode.HALF_UP) : null;
    BigDecimal perQtl = complete ? margin.divide(inputQtl, 2, RoundingMode.HALF_UP) : null;
    return new Result(inputQtl, cost, value, margin, pct, perQtl, List.copyOf(missing), costKnown, complete);
  }
}
