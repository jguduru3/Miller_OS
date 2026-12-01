package in.millos.domain.production;

import in.millos.domain.yield.Fraction;
import in.millos.domain.yield.MassBalance;
import in.millos.domain.yield.MassBalanceResult;
import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProductionLotTest {
  private static BigDecimal d(String s) { return new BigDecimal(s); }
  private final Operator op = new Operator("pragun", false);
  private final Operator manager = new Operator("manager", true);
  private final MassBalance rule = new MassBalance(d("1.0"));

  private ProductionLot milling() { return ProductionLot.open("MILL-U1-0001", LotKind.MILLING, op); }

  /** A typical basmati milling: 100 t paddy -> 52% head, 13% broken, 1.5% rejection, 9.5% bran, 21% husk, 3% moisture. */
  private ProductionLot balancedLot() {
    ProductionLot l = milling();
    l.issueInput(d("100000"), false, op);
    l.recordOutput(Fraction.HEAD_RICE, d("52000"), op);
    l.recordOutput(Fraction.BROKEN, d("13000"), op);
    l.recordOutput(Fraction.REJECTION, d("1500"), op);
    l.recordOutput(Fraction.BRAN, d("9500"), op);
    l.recordOutput(Fraction.HUSK, d("21000"), op);
    l.recordOutput(Fraction.MOISTURE_LOSS, d("2800"), op);
    return l;
  }

  @Test
  void aBalancedLotClosesForAnyOperatorWithYieldFigures() {
    ProductionLot l = balancedLot();
    MassBalanceResult r = l.close(rule, op, null);
    assertEquals(LotStatus.CLOSED, l.status());
    assertEquals(d("52.00"), r.headRiceYieldPct());
    assertEquals(d("66.50"), r.totalRiceOutturnPct());
    assertEquals(d("0.20"), r.unaccountedPct());
    assertFalse(r.exception());
  }

  @Test
  void outputsCanNeverExceedTheInput() {
    ProductionLot l = milling();
    assertThrows(ProductionRuleViolation.class, () -> l.recordOutput(Fraction.HEAD_RICE, d("1"), op), "no output before input");
    l.issueInput(d("1000"), false, op);
    l.recordOutput(Fraction.HEAD_RICE, d("600"), op);
    ProductionRuleViolation e = assertThrows(ProductionRuleViolation.class, () -> l.recordOutput(Fraction.HUSK, d("401"), op));
    assertTrue(e.getMessage().contains("more than the 1000 kg issued in"));
    l.recordOutput(Fraction.HUSK, d("400"), op);
    assertEquals(d("1000"), l.totalOutputKg());
  }

  @Test
  void quantitiesMustBePositive() {
    ProductionLot l = milling();
    assertThrows(ProductionRuleViolation.class, () -> l.issueInput(d("0"), false, op));
    assertThrows(ProductionRuleViolation.class, () -> l.issueInput(d("-5"), false, op));
    l.issueInput(d("10"), false, op);
    assertThrows(ProductionRuleViolation.class, () -> l.recordOutput(Fraction.BRAN, null, op));
  }

  @Test
  void custodyAndOwnMaterialNeverShareALot() {
    ProductionLot l = milling();
    l.issueInput(d("5000"), true, op);
    assertTrue(l.custody());
    ProductionRuleViolation e = assertThrows(ProductionRuleViolation.class, () -> l.issueInput(d("100"), false, op));
    assertTrue(e.getMessage().contains("separate lot"));
    l.issueInput(d("100"), true, op);
    assertEquals(d("5100"), l.inputKg());
  }

  @Test
  void anUnexplainedLossNeedsAnApproverAndAReason() {
    ProductionLot l = milling();
    l.issueInput(d("100000"), false, op);
    l.recordOutput(Fraction.HEAD_RICE, d("50000"), op);
    l.recordOutput(Fraction.HUSK, d("20000"), op);
    ProductionRuleViolation byOp = assertThrows(ProductionRuleViolation.class, () -> l.close(rule, op, "spilled"));
    assertTrue(byOp.getMessage().contains("30.00% unaccounted"));
    assertThrows(ProductionRuleViolation.class, () -> l.close(rule, manager, " "));
    MassBalanceResult r = l.close(rule, manager, "Bran and broken not weighed this shift; recount on Monday");
    assertTrue(r.exception());
    assertEquals(LotStatus.CLOSED, l.status());
  }

  @Test
  void aLotNeedsInputAndRiceToClose() {
    ProductionLot empty = milling();
    assertThrows(ProductionRuleViolation.class, () -> empty.close(rule, manager, "x"));
    ProductionLot huskOnly = milling();
    huskOnly.issueInput(d("100"), false, op);
    huskOnly.recordOutput(Fraction.HUSK, d("100"), op);
    assertThrows(ProductionRuleViolation.class, () -> huskOnly.close(rule, manager, "x"));
  }

  @Test
  void aClosedLotIsFrozenUntilAnApproverReopensIt() {
    ProductionLot l = balancedLot();
    l.close(rule, op, null);
    assertThrows(ProductionRuleViolation.class, () -> l.recordOutput(Fraction.BRAN, d("1"), op));
    assertThrows(ProductionRuleViolation.class, () -> l.issueInput(d("1"), false, op));
    assertThrows(ProductionRuleViolation.class, () -> l.reopen(op, "mistake"));
    assertThrows(ProductionRuleViolation.class, () -> l.reopen(manager, ""));
    l.reopen(manager, "Bran weighment corrected");
    assertEquals(LotStatus.OPEN, l.status());
  }

  @Test
  void reversalsNeedAnApproverAndCannotGoBelowZero() {
    ProductionLot l = balancedLot();
    assertThrows(ProductionRuleViolation.class, () -> l.reverse(Fraction.BRAN, d("100"), op, "typo"));
    assertThrows(ProductionRuleViolation.class, () -> l.reverse(Fraction.BRAN, d("100"), manager, ""));
    assertThrows(ProductionRuleViolation.class, () -> l.reverse(Fraction.BRAN, d("9501"), manager, "typo"));
    l.reverse(Fraction.BRAN, d("500"), manager, "Double entry");
    assertEquals(d("9000"), l.outputsKg().get(Fraction.BRAN));
    // Input cannot be reversed below what the outputs already account for.
    assertThrows(ProductionRuleViolation.class, () -> l.reverse(null, d("5000"), manager, "wrong silo"));
    l.reverse(null, d("500"), manager, "Overstated input");
    assertEquals(d("99500"), l.inputKg());
  }

  @Test
  void restoreAppliesTheSameRules() {
    ProductionLot l = ProductionLot.restore("MILL-U1-0002", LotKind.MILLING, LotStatus.OPEN, true, d("1000"), Map.of(Fraction.HEAD_RICE, d("900")), 3);
    assertThrows(ProductionRuleViolation.class, () -> l.recordOutput(Fraction.HUSK, d("200"), op));
    assertThrows(ProductionRuleViolation.class, () -> l.issueInput(d("1"), false, op));
    assertEquals(3, l.version());
  }

  @Test
  void outputItemsKeepVarietyAndCustody() {
    assertEquals("RICE-HEAD-1121-STEAM", OutputItems.itemFor(Fraction.HEAD_RICE, "1121 steam", false).orElseThrow());
    assertEquals("CUSTODY-RICE-BROKEN", OutputItems.itemFor(Fraction.BROKEN, "x", true).orElseThrow());
    assertTrue(OutputItems.itemFor(Fraction.MOISTURE_LOSS, "x", false).isEmpty());
    assertEquals("RICE-HEAD-UNSPECIFIED", OutputItems.itemFor(Fraction.HEAD_RICE, null, false).orElseThrow());
    assertTrue(OutputItems.isCustodyItem("CUSTODY-PADDY-BPT5204"));
    assertFalse(OutputItems.isCustodyItem("PADDY-BPT5204"));
  }
}
