package in.millos.domain.labour;

import in.millos.domain.labour.LabourRules.*;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LabourRulesTest {
  private static BigDecimal d(String s) { return new BigDecimal(s); }
  private static final Statutory NONE = new Statutory(false, d("12"), d("12"), d("15000"), false, d("0.75"), d("3.25"), d("21000"), d("0"));
  private static final Statutory BOTH = new Statutory(true, d("12"), d("12"), d("15000"), true, d("0.75"), d("3.25"), d("21000"), d("450"));

  @Test
  void workers() {
    new Worker("Ramulu", "CASUAL", d("500"), "100200300400", null, "9876543210");
    new Worker("Mallesh", "HAMALI", null, null, null, null);
    assertThrows(LabourRuleViolation.class, () -> new Worker("Ramulu", "CASUAL", null, null, null, null));
    assertThrows(LabourRuleViolation.class, () -> new Worker("Ramulu", "CASUAL", d("500"), "12345", null, null));
    assertThrows(LabourRuleViolation.class, () -> new Worker("Ramulu", "TEMP", d("500"), null, null, null));
    assertThrows(LabourRuleViolation.class, () -> new Worker("Ramulu", "CASUAL", d("500"), null, null, "1234567890"));
  }

  @Test
  void attendanceWeights() {
    assertEquals(BigDecimal.ONE, LabourRules.dayWeight("P"));
    assertEquals(d("0.5"), LabourRules.dayWeight("H"));
    assertEquals(BigDecimal.ZERO, LabourRules.dayWeight("A"));
    assertThrows(LabourRuleViolation.class, () -> LabourRules.dayWeight("X"));
  }

  @Test
  void pieceWorkSharedAmongThosePresent() {
    // 400 bags at ₹6 = ₹2,400; leader and two present, one half day: weights 1 + 1 + 1 + 0.5 = 3.5.
    BigDecimal amount = LabourRules.pieceAmount(400, d("6"));
    assertEquals(d("2400.00"), amount);
    Map<String, BigDecimal> w = new LinkedHashMap<>();
    w.put("leader", d("1")); w.put("a", d("1")); w.put("b", d("1")); w.put("c", d("0.5")); w.put("absent", d("0"));
    Map<String, BigDecimal> s = LabourRules.shares(amount, w);
    assertEquals(d("685.73"), s.get("leader"), "₹685.71 plus the 2 paise left over (3 x 685.71 + 342.85 = 2,399.98)");
    assertEquals(d("685.71"), s.get("a"));
    assertEquals(d("342.85"), s.get("c"));
    assertEquals(d("0.00"), s.get("absent"));
    assertEquals(amount, s.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add), "every rupee shared");
    assertThrows(LabourRuleViolation.class, () -> LabourRules.shares(amount, Map.of("x", BigDecimal.ZERO)));
  }

  @Test
  void hamaliClaimsAgainstTheRecord() {
    assertFalse(LabourRules.claimExceedsRecord(420, 400), "5% allowed");
    assertTrue(LabourRules.claimExceedsRecord(421, 400));
    assertTrue(LabourRules.claimExceedsRecord(10, 0), "nothing recorded");
  }

  @Test
  void wagesWithoutStatutoryDeductions() {
    Line l = LabourRules.line(d("6"), d("500"), d("1200"), 7, NONE, d("1000"));
    assertEquals(d("3000.00"), l.timeWages());
    assertEquals(d("4200.00"), l.gross());
    assertEquals(d("1000.00"), l.advanceRecovered());
    assertEquals(d("3200.00"), l.net());
  }

  @Test
  void pfEsiAndMinimumWage() {
    // 7 days, 6 worked at ₹500: gross ₹3,000. PF ceiling for 7 days = 15,000 x 7/30 = ₹3,500 (above gross): PF 12% = ₹360 each side.
    // Monthly equivalent ₹12,857 is within ₹21,000: ESI 0.75% = ₹22.50 -> ₹23 (rounded up), employer 3.25% = ₹97.50 -> ₹98.
    Line l = LabourRules.line(d("6"), d("500"), d("0"), 7, BOTH, null);
    assertEquals(d("360"), l.pfEmployee());
    assertEquals(d("360"), l.pfEmployer());
    assertEquals(d("23"), l.esiEmployee());
    assertEquals(d("98"), l.esiEmployer());
    assertEquals(d("2617.00"), l.net());
    assertFalse(l.belowMinimumWage());
    Line low = LabourRules.line(d("6"), d("400"), d("0"), 7, BOTH, null);
    assertTrue(low.belowMinimumWage(), "₹400 a day under the ₹450 minimum");
    Line high = LabourRules.line(d("7"), d("1500"), d("0"), 7, BOTH, null);
    assertEquals(d("420"), high.pfEmployee(), "PF on ₹3,500 (ceiling for the period), not ₹10,500");
    assertEquals(BigDecimal.ZERO, high.esiEmployee(), "₹45,000 a month is above the ESI limit");
    assertTrue(high.notes().containsAll(List.of("PF on wages up to the ceiling only", "Above the ESI wage limit")));
  }

  @Test
  void advanceNeverTakesPayBelowZero() {
    Line l = LabourRules.line(d("2"), d("500"), d("0"), 7, NONE, d("5000"));
    assertEquals(d("1000.00"), l.advanceRecovered());
    assertEquals(d("0.00"), l.net());
    assertTrue(l.notes().contains("Advance partly recovered; the rest carries over"));
  }

  @Test
  void approvalAndCash() {
    LabourRules.requireApprover("accountant", "owner");
    assertThrows(LabourRuleViolation.class, () -> LabourRules.requireApprover("owner", "owner"));
    LabourRules.requireCashWithinLimit("CASH", d("10000"));
    assertThrows(LabourRuleViolation.class, () -> LabourRules.requireCashWithinLimit("CASH", d("10000.01")));
    LabourRules.requireCashWithinLimit("BANK", d("50000"));
  }
}
