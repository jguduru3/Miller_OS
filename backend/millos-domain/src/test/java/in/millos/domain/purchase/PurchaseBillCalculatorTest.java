package in.millos.domain.purchase;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;

class PurchaseBillCalculatorTest {

  private static BigDecimal d(String s) { return new BigDecimal(s); }

  private final PurchaseSettings settings = new PurchaseSettings(d("17"), d("21"), d("1"), d("0.65"), d("6"), HamaliBorneBy.MILL, d("2.5"));

  @Test
  void directBillDeductsBagWeightAndExcessMoistureOnly() {
    var in = new WeighedReceipt(PurchaseType.DIRECT, d("30.20"), d("10.05"), 610, d("17.4"), d("0.7"), d("4420"), BigDecimal.ZERO);
    PurchaseBill b = new PurchaseBillCalculator(settings).calculate(in);
    assertEquals(d("196.74"), b.payableQuintals());
    assertEquals(d("869590.80"), b.paddyValue());
    assertEquals(d("3660.00"), b.hamali());
    assertEquals(d("0.00"), b.brokerCommission());
    assertEquals(d("869590.80"), b.netPayableToSeller(), "mill bears hamali so seller is not charged");
    assertEquals(d("4438.60"), b.landedCostPerQuintal());
  }

  @Test
  void brokerBillAddsCommissionAndAdjustsAdvanceAndSellerHamali() {
    var s = new PurchaseSettings(d("17"), d("21"), d("1"), d("0.65"), d("6"), HamaliBorneBy.SELLER, d("2.5"));
    var in = new WeighedReceipt(PurchaseType.BROKER, d("34.80"), d("11.25"), 680, d("18.6"), d("0.9"), d("3960"), d("200000"));
    PurchaseBill b = new PurchaseBillCalculator(s).calculate(in);
    assertEquals(d("227.38"), b.payableQuintals());
    assertEquals(d("900424.80"), b.paddyValue());
    assertEquals(d("22510.62"), b.brokerCommission());
    assertEquals(d("200000.00"), b.advanceAdjusted());
    assertEquals(d("696344.80"), b.netPayableToSeller());
    assertEquals(d("4059.00"), b.landedCostPerQuintal());
  }

  @Test
  void advanceAdjustmentNeverExceedsPaddyValue() {
    var in = new WeighedReceipt(PurchaseType.DIRECT, d("10.00"), d("5.00"), 100, d("17"), d("1"), d("100"), d("999999"));
    PurchaseBill b = new PurchaseBillCalculator(settings).calculate(in);
    assertEquals(b.paddyValue(), b.advanceAdjusted());
    assertEquals(d("0.00"), b.netPayableToSeller());
  }

  @Test
  void customMillingAndJobWorkCarryNoPurchaseValue() {
    for (PurchaseType t : new PurchaseType[]{PurchaseType.CMR, PurchaseType.JOB_WORK}) {
      var in = new WeighedReceipt(t, d("31.90"), d("10.88"), 640, d("17"), d("1"), d("4050"), d("50000"));
      PurchaseBill b = new PurchaseBillCalculator(settings).calculate(in);
      assertEquals(d("0.00"), b.paddyValue(), t + " paddy is custody stock");
      assertEquals(d("0.00"), b.advanceAdjusted());
      assertTrue(b.custodyStock());
    }
  }

  @Test
  void moistureAboveRejectLimitCannotBeBilled() {
    var in = new WeighedReceipt(PurchaseType.DIRECT, d("26"), d("9"), 500, d("22.4"), d("1.2"), d("3960"), BigDecimal.ZERO);
    var ex = assertThrows(PurchaseRuleViolation.class, () -> new PurchaseBillCalculator(settings).calculate(in));
    assertTrue(ex.getMessage().contains("21"), "message names the reject limit");
  }

  @Test
  void tareHeavierThanGrossIsRejected() {
    var in = new WeighedReceipt(PurchaseType.DIRECT, d("9"), d("10"), 10, d("17"), d("1"), d("4000"), BigDecimal.ZERO);
    assertThrows(PurchaseRuleViolation.class, () -> new PurchaseBillCalculator(settings).calculate(in));
  }
}
