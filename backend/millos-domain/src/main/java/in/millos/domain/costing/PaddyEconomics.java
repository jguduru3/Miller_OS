package in.millos.domain.costing;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** True contribution of a paddy lot: recoverable rice and by-product value minus effective cost and processing. */
public final class PaddyEconomics {
  public PaddyContribution contribution(PaddyLotCost cost, RecoveryProfile r, BigDecimal processingCostPerMt) {
    BigDecimal perMt = r.headRiceFraction().multiply(r.headRicePrice())
        .add(r.brokenFraction().multiply(r.brokenPrice()))
        .add(r.branFraction().multiply(r.branPrice()))
        .add(r.huskFraction().multiply(r.huskPrice()));
    BigDecimal mt = cost.tonnes();
    BigDecimal recoverable = perMt.multiply(mt).setScale(2, RoundingMode.HALF_UP);
    BigDecimal processing = processingCostPerMt.multiply(mt);
    BigDecimal contribution = recoverable.subtract(cost.effectiveCost()).subtract(processing).setScale(2, RoundingMode.HALF_UP);
    return new PaddyContribution(recoverable, contribution, contribution.divide(mt, 2, RoundingMode.HALF_UP));
  }
}
