package in.millos.domain.stock;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;

class StockReconciliationTest {
  private static BigDecimal d(String s) { return new BigDecimal(s); }
  private final StockMovements m = new StockMovements(d("1000"), d("300"), d("0"), d("250"), d("0"), d("0"), d("-2"));

  @Test
  void bookStockFollowsTheLedgerEquation() {
    assertEquals(0, d("1048").compareTo(m.bookStockMt()));
  }

  @Test
  void smallVarianceIsValuedButNeedsNoApproval() {
    StockVariance v = new StockReconciliation(d("0.5")).reconcile(m, d("1043.5"), d("2400"));
    assertEquals(0, d("-4.5").compareTo(v.varianceMt()));
    assertEquals(d("-108000.00"), v.varianceValue());
    assertFalse(v.needsOwnerApproval());
  }

  @Test
  void varianceAboveThresholdNeedsOwnerApproval() {
    StockVariance v = new StockReconciliation(d("0.5")).reconcile(m, d("1040"), d("2400"));
    assertEquals(d("-0.76"), v.variancePct());
    assertTrue(v.needsOwnerApproval());
  }
}
