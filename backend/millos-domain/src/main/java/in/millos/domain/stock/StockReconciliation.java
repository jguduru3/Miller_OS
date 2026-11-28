package in.millos.domain.stock;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Compares physical count with book stock, values the gap and decides whether the owner must approve it. */
public final class StockReconciliation {
  private final BigDecimal approvalThresholdPct;

  public StockReconciliation(BigDecimal approvalThresholdPct) { this.approvalThresholdPct = approvalThresholdPct; }

  public StockVariance reconcile(StockMovements m, BigDecimal physicalMt, BigDecimal ratePerQuintal) {
    BigDecimal book = m.bookStockMt();
    BigDecimal variance = physicalMt.subtract(book);
    BigDecimal pct = book.signum() == 0 ? BigDecimal.ZERO.setScale(2) : variance.multiply(BigDecimal.valueOf(100)).divide(book, 2, RoundingMode.HALF_UP);
    BigDecimal value = variance.multiply(BigDecimal.TEN).multiply(ratePerQuintal).setScale(2, RoundingMode.HALF_UP);
    return new StockVariance(book, physicalMt, variance, pct, value, pct.abs().compareTo(approvalThresholdPct) > 0);
  }
}
