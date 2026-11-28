package in.millos.domain.stock;

import java.math.BigDecimal;

/** Movements for one item at one location over a period, in MT. Adjustments are signed and must be approved upstream. */
public record StockMovements(BigDecimal opening, BigDecimal receipts, BigDecimal issues, BigDecimal consumption,
                             BigDecimal productionOutput, BigDecimal dispatch, BigDecimal approvedAdjustments) {
  /** Book = opening + receipts - issues - consumption + production output - dispatch +/- approved adjustments. */
  public BigDecimal bookStockMt() {
    return opening.add(receipts).subtract(issues).subtract(consumption).add(productionOutput).subtract(dispatch).add(approvedAdjustments);
  }
}
