package in.millos.domain.production;

import static org.junit.jupiter.api.Assertions.*;

import in.millos.domain.production.Planning.Status;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import org.junit.jupiter.api.Test;

class PlanningTest {
  static BigDecimal d(String s) { return new BigDecimal(s); }
  static final LocalDate DAY = LocalDate.of(2026, 12, 1);

  @Test
  void shiftsFollowTheIndianMillDay() {
    assertEquals("2026-12-01T22:00+05:30[Asia/Kolkata]", Planning.shiftStart(DAY, "C").toString());
    assertEquals("2026-12-02T06:00+05:30[Asia/Kolkata]", Planning.shiftEnd(DAY, "C").toString());   // night shift ends next morning
    assertThrows(Planning.PlanRuleViolation.class, () -> Planning.shiftStart(DAY, "D"));
  }

  @Test
  void planLimits() {
    Planning.requirePlan("A", "1121", d("60"), d("62"));
    assertThrows(Planning.PlanRuleViolation.class, () -> Planning.requirePlan("A", "1121", d("0"), d("62")));
    assertThrows(Planning.PlanRuleViolation.class, () -> Planning.requirePlan("A", "1121", d("60"), d("90")));
    assertThrows(Planning.PlanRuleViolation.class, () -> Planning.requirePlan("A", " ", d("60"), d("62")));
  }

  @Test
  void assessment() {
    ZonedDateTime afterA = DAY.atTime(15, 0).atZone(Planning.INDIA), duringA = DAY.atTime(9, 0).atZone(Planning.INDIA);
    assertEquals(Status.UPCOMING, Planning.assess(DAY, "B", duringA, d("60"), d("62"), null, null).status());
    assertEquals(Status.RUNNING, Planning.assess(DAY, "A", duringA, d("60"), d("62"), d("20"), d("12.6")).status());
    Planning.Result met = Planning.assess(DAY, "A", afterA, d("60"), d("62"), d("57.6"), d("36.3"));
    assertEquals(Status.MET, met.status());                       // 96% of plan
    assertEquals(d("96.0"), met.adherencePct());
    assertEquals(d("63.0"), met.yieldPct());
    assertFalse(met.yieldLow());
    Planning.Result shortLow = Planning.assess(DAY, "A", afterA, d("60"), d("62"), d("50"), d("29"));
    assertEquals(Status.SHORT, shortLow.status());                // 83%
    assertTrue(shortLow.yieldLow());                              // 58% against 62% target
    assertEquals(Status.NOT_RUN, Planning.assess(DAY, "A", afterA, d("60"), d("62"), d("0"), null).status());
  }
}
