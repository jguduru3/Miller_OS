package in.millos.domain.cmr;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CmrRulesTest {
  private static BigDecimal d(String s) { return new BigDecimal(s); }
  private static final BigDecimal FIVE = d("5");

  @Test
  void agreementsAreComplete() {
    new CmrRules.Agreement("Kharif 2025-26", "TSCSC", "RAW", d("5000"), d("67"), d("100"), LocalDate.of(2026, 3, 31));
    assertThrows(CmrRuleViolation.class, () -> new CmrRules.Agreement("Kharif", "FCI", "PARBOILED", d("5000"), d("67"), null, LocalDate.of(2026, 3, 31)));
    assertThrows(CmrRuleViolation.class, () -> new CmrRules.Agreement("Kharif", "FCI", "RAW", d("5000"), d("90"), null, LocalDate.of(2026, 3, 31)));
    assertThrows(CmrRuleViolation.class, () -> new CmrRules.Agreement("Kharif", "FCI", "RAW", d("5000"), d("67"), d("1"), LocalDate.of(2026, 3, 31)));
    assertThrows(CmrRuleViolation.class, () -> new CmrRules.Agreement("Kharif", "FCI", "RAW", d("0"), d("67"), null, LocalDate.of(2026, 3, 31)));
  }

  @Test
  void paddyOnlyOnAnOpenAgreementWithAllotmentLeft() {
    CmrRules.requireCanReceive("OPEN", d("5000"), d("4999.9"));
    assertThrows(CmrRuleViolation.class, () -> CmrRules.requireCanReceive("OPEN", d("5000"), d("5000")));
    assertThrows(CmrRuleViolation.class, () -> CmrRules.requireCanReceive("CLOSED", d("5000"), d("10")));
  }

  @Test
  void riceOwedAndNeverOverDelivered() {
    assertEquals(d("2010.000"), CmrRules.riceDue(d("3000"), d("67")));
    CmrRules.requireWithinDue(d("10"), d("2010"), d("2000"));
    assertThrows(CmrRuleViolation.class, () -> CmrRules.requireWithinDue(d("10.001"), d("2010"), d("2000")));
    assertThrows(CmrRuleViolation.class, () -> CmrRules.requireWithinDue(d("0"), d("2010"), d("0")));
  }

  @Test
  void frkBlendAtTheSchemeRatio() {
    CmrRules.requireFrkBlend(d("27"), d("270"), d("100"), FIVE);
    CmrRules.requireFrkBlend(d("27"), d("283"), d("100"), FIVE);
    assertThrows(CmrRuleViolation.class, () -> CmrRules.requireFrkBlend(d("27"), d("284"), d("100"), FIVE));
    assertThrows(CmrRuleViolation.class, () -> CmrRules.requireFrkBlend(d("27"), null, d("100"), FIVE));
    CmrRules.requireFrkBlend(d("27"), null, null, FIVE);
    assertThrows(CmrRuleViolation.class, () -> CmrRules.requireFrkBlend(d("27"), d("270"), null, FIVE));
  }

  @Test
  void depotResultOnceAndRedeliveryOnce() {
    CmrRules.requireResult("PENDING", "ACCEPTED", null);
    assertThrows(CmrRuleViolation.class, () -> CmrRules.requireResult("PENDING", "REJECTED", " "));
    assertThrows(CmrRuleViolation.class, () -> CmrRules.requireResult("ACCEPTED", "REJECTED", "Broken above 25%"));
    assertThrows(CmrRuleViolation.class, () -> CmrRules.requireResult("PENDING", "MAYBE", null));
    CmrRules.requireRedeliveryOf("REJECTED", false);
    assertThrows(CmrRuleViolation.class, () -> CmrRules.requireRedeliveryOf("ACCEPTED", false));
    assertThrows(CmrRuleViolation.class, () -> CmrRules.requireRedeliveryOf("REJECTED", true));
  }
}
