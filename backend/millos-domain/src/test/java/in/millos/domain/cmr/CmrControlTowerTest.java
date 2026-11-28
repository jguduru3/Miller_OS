package in.millos.domain.cmr;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.LocalDate;
import static org.junit.jupiter.api.Assertions.*;

class CmrControlTowerTest {
  private static BigDecimal d(String s) { return new BigDecimal(s); }
  private static final LocalDate TODAY = LocalDate.of(2026, 11, 28);

  @Test
  void projectsShortfallWhenCapacityCannotMeetTheDeadline() {
    CmrPosition p = new CmrControlTower().assess(new CmrObligation(d("4820"), d("68"), d("2840"), TODAY.plusDays(6), d("62")), TODAY);
    assertEquals(d("3277.600"), p.riceDueMt());
    assertEquals(d("437.600"), p.balanceMt());
    assertEquals(d("65.600"), p.projectedShortfallMt());
    assertEquals(d("72.933"), p.requiredPaceMtPerDay());
    assertEquals(CmrRisk.HIGH, p.risk());
  }

  @Test
  void tightButAchievablePaceIsMediumRisk() {
    CmrPosition p = new CmrControlTower().assess(new CmrObligation(d("4820"), d("68"), d("2840"), TODAY.plusDays(8), d("62")), TODAY);
    assertEquals(0, p.projectedShortfallMt().signum());
    assertEquals(CmrRisk.MEDIUM, p.risk());
  }

  @Test
  void comfortablePaceIsLowRisk() {
    CmrPosition p = new CmrControlTower().assess(new CmrObligation(d("4820"), d("68"), d("2840"), TODAY.plusDays(30), d("62")), TODAY);
    assertEquals(CmrRisk.LOW, p.risk());
  }

  @Test
  void passedDeadlineWithBalanceIsHighRisk() {
    CmrPosition p = new CmrControlTower().assess(new CmrObligation(d("4820"), d("68"), d("2840"), TODAY.minusDays(1), d("62")), TODAY);
    assertEquals(CmrRisk.HIGH, p.risk());
    assertEquals(d("437.600"), p.projectedShortfallMt());
  }

  @Test
  void frkBlendWithinFivePercentOfOnePerHundredPasses() {
    FrkBlendCheck c = new FrkBlendCheck(d("100"), d("5"));
    assertTrue(c.isWithinSpec(d("30000"), d("300")));
    assertTrue(c.isWithinSpec(d("30000"), d("290")));
    assertFalse(c.isWithinSpec(d("30000"), d("250")));
    assertEquals(0, d("300").compareTo(c.requiredKernelsKg(d("30000"))));
  }
}
