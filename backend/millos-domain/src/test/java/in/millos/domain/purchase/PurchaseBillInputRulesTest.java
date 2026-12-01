package in.millos.domain.purchase;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;

class PurchaseBillInputRulesTest {
  private static BigDecimal d(String s) { return new BigDecimal(s); }
  private final PurchaseBillCalculator calc = new PurchaseBillCalculator(new PurchaseSettings(d("17"), d("21"), d("1"), d("0.65"), d("6"), HamaliBorneBy.MILL, d("2.5")));

  private WeighedReceipt in(String fm, String rate, int bags, String gross, String tare) {
    return new WeighedReceipt(PurchaseType.DIRECT, d(gross), d(tare), bags, d("17.4"), d(fm), rate == null ? null : d(rate), BigDecimal.ZERO);
  }

  @Test
  void foreignMatterOutsideARealisticRangeIsRefused() {
    assertThrows(PurchaseRuleViolation.class, () -> calc.calculate(in("150", "4420", 610, "30.20", "10.05")));
    assertThrows(PurchaseRuleViolation.class, () -> calc.calculate(in("-1", "4420", 610, "30.20", "10.05")));
  }

  @Test
  void aPurchaseNeedsAPositiveRate() {
    assertThrows(PurchaseRuleViolation.class, () -> calc.calculate(in("0.7", null, 610, "30.20", "10.05")));
    assertThrows(PurchaseRuleViolation.class, () -> calc.calculate(in("0.7", "0", 610, "30.20", "10.05")));
  }

  @Test
  void custodyReceiptsNeedNoRate() {
    var cmr = new WeighedReceipt(PurchaseType.CMR, d("30.20"), d("10.05"), 610, d("17.4"), d("0.7"), null, null);
    assertTrue(calc.calculate(cmr).custodyStock());
  }

  @Test
  void bagWeightAboveTheNetIsRefused() {
    assertThrows(PurchaseRuleViolation.class, () -> calc.calculate(in("0.7", "4420", 5000, "12.00", "10.00")));
  }

  @Test
  void missingQualityResultsAreRefused() {
    var noQc = new WeighedReceipt(PurchaseType.DIRECT, d("30.20"), d("10.05"), 610, null, null, d("4420"), BigDecimal.ZERO);
    assertThrows(PurchaseRuleViolation.class, () -> calc.calculate(noQc));
  }
}
