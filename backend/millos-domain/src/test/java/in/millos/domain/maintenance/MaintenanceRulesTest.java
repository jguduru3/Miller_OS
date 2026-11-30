package in.millos.domain.maintenance;

import in.millos.domain.maintenance.MaintenanceRules.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MaintenanceRulesTest {
  private static BigDecimal d(String s) { return new BigDecimal(s); }
  private static final LocalDate TODAY = LocalDate.of(2026, 12, 1);

  @Test
  void aTaskFallsDueOneWay() {
    new Task("Change husker rubber rolls", null, 400, false);
    new Task("Boiler inspection (IBR)", null, null, true);
    assertThrows(MaintenanceRuleViolation.class, () -> new Task("Grease bearings", 30, 400, false));
    assertThrows(MaintenanceRuleViolation.class, () -> new Task("Grease bearings", null, null, false));
    assertThrows(MaintenanceRuleViolation.class, () -> new Task("Boiler inspection", 365, null, true));
    assertThrows(MaintenanceRuleViolation.class, () -> new Task(" ", 30, null, false));
  }

  @Test
  void dueByDays() {
    Task t = new Task("Clean destoner screens", 30, null, false);
    assertEquals(new Position(LocalDate.of(2026, 12, 20), null, Due.OK), MaintenanceRules.position(t, LocalDate.of(2026, 11, 20), null, null, null, TODAY));
    assertEquals(Due.DUE_SOON, MaintenanceRules.position(t, LocalDate.of(2026, 11, 5), null, null, null, TODAY).status());
    assertEquals(Due.OVERDUE, MaintenanceRules.position(t, LocalDate.of(2026, 11, 1), null, null, null, TODAY).status());
    assertEquals(Due.OVERDUE, MaintenanceRules.position(t, null, null, null, null, TODAY).status(), "never done: due now");
  }

  @Test
  void dueByRunningHours() {
    Task t = new Task("Change husker rubber rolls", null, 400, false);
    assertEquals(new Position(null, d("1600"), Due.OK), MaintenanceRules.position(t, null, d("1200"), null, d("1500"), TODAY));
    assertEquals(Due.DUE_SOON, MaintenanceRules.position(t, null, d("1200"), null, d("1560"), TODAY).status(), "within the last 10% (40 h)");
    assertEquals(Due.OVERDUE, MaintenanceRules.position(t, null, d("1200"), null, d("1600"), TODAY).status());
  }

  @Test
  void statutoryByCertificate() {
    Task ibr = new Task("Boiler inspection (IBR)", null, null, true);
    assertEquals(Due.OVERDUE, MaintenanceRules.position(ibr, null, null, null, null, TODAY).status(), "no certificate recorded: overdue");
    assertEquals(Due.DUE_SOON, MaintenanceRules.position(ibr, null, null, LocalDate.of(2026, 12, 6), null, TODAY).status());
    assertEquals(Due.OVERDUE, MaintenanceRules.position(ibr, null, null, LocalDate.of(2026, 12, 1), null, TODAY).status(), "expires today: no longer valid to run");
    MaintenanceRules.requireCertificate(true, "IBR/TS/2026/1187", LocalDate.of(2027, 11, 30), TODAY);
    assertThrows(MaintenanceRuleViolation.class, () -> MaintenanceRules.requireCertificate(true, " ", LocalDate.of(2027, 11, 30), TODAY));
    assertThrows(MaintenanceRuleViolation.class, () -> MaintenanceRules.requireCertificate(true, "LM-77", TODAY, TODAY));
    MaintenanceRules.requireCertificate(false, null, null, TODAY);
  }

  @Test
  void meterOnlyForward() {
    MaintenanceRules.requireMeterForward(d("1500"), d("1500"));
    MaintenanceRules.requireMeterForward(null, d("0"));
    assertThrows(MaintenanceRuleViolation.class, () -> MaintenanceRules.requireMeterForward(d("1500"), d("1499.9")));
  }

  @Test
  void breakdownClosedOnceWithTheFix() {
    Instant s = Instant.parse("2026-12-01T04:00:00Z");
    assertEquals(135, MaintenanceRules.close(false, s, s.plusSeconds(135 * 60), "Replaced husker rubber rolls"));
    assertThrows(MaintenanceRuleViolation.class, () -> MaintenanceRules.close(true, s, s.plusSeconds(60), "Replaced rolls again"));
    assertThrows(MaintenanceRuleViolation.class, () -> MaintenanceRules.close(false, s, s.minusSeconds(60), "Replaced husker rubber rolls"));
    assertThrows(MaintenanceRuleViolation.class, () -> MaintenanceRules.close(false, s, s.plusSeconds(60), "fixed"));
  }

  @Test
  void reliability() {
    // 30 days (720 h), 3 failures, 6 h down: MTBF (720-6)/3 = 238 h, MTTR 2 h, availability 99.17%.
    Reliability r = MaintenanceRules.reliability(d("720"), 3, 360);
    assertEquals(d("238.00"), r.mtbfHours());
    assertEquals(d("2.00"), r.mttrHours());
    assertEquals(d("99.17"), r.availabilityPct());
    Reliability none = MaintenanceRules.reliability(d("720"), 0, 0);
    assertNull(none.mtbfHours());
    assertEquals(d("100.00"), none.availabilityPct());
  }
}
