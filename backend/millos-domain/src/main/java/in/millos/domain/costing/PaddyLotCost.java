package in.millos.domain.costing;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Every cost of getting one purchase lot into the godown. driagePct is expected storage weight loss, valued at purchase price. */
public record PaddyLotCost(BigDecimal payableQuintals, BigDecimal paddyValue, BigDecimal brokerCommission, BigDecimal millHamali,
                           BigDecimal transport, BigDecimal driagePct) {
  public BigDecimal driageCost() { return paddyValue.multiply(driagePct).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP); }

  public BigDecimal effectiveCost() {
    return paddyValue.add(brokerCommission).add(millHamali).add(transport).add(driageCost()).setScale(2, RoundingMode.HALF_UP);
  }

  public BigDecimal effectiveCostPerQuintal() { return effectiveCost().divide(payableQuintals, 2, RoundingMode.HALF_UP); }

  public BigDecimal tonnes() { return payableQuintals.divide(BigDecimal.TEN, 4, RoundingMode.HALF_UP); }
}
