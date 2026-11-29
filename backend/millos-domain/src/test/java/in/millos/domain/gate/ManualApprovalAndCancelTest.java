package in.millos.domain.gate;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class ManualApprovalAndCancelTest {
  private static final Instant T0 = Instant.parse("2026-11-29T06:00:00Z");
  private final Actor watchman = new Actor("ram", Set.of(Desk.GATE));
  private final Actor lab = new Actor("lab", Set.of(Desk.QUALITY));
  private final Actor wb = new Actor("sukhdev", Set.of(Desk.WEIGHBRIDGE));
  private final Actor yard = new Actor("baldev", Set.of(Desk.YARD));
  private final Actor office = new Actor("neha", Set.of(Desk.OFFICE));
  private final Actor owner = Actor.owner("shalender");
  private final Actor manager = Actor.owner("manager");

  private GateToken atGross() {
    GateToken t = GateToken.open(1025, "PB 10 AB 4521", "Gurpreet", watchman, T0);
    t.sendToQuality(watchman, T0);
    t.acceptQuality(lab, new BigDecimal("17.5"), new BigDecimal("0.6"), new BigDecimal("21"), T0);
    return t;
  }

  private GateToken atBillingWithManualGross(Actor enteredBy) {
    GateToken t = atGross();
    t.captureGross(enteredBy, Weighment.manual(new BigDecimal("28.400"), "Indicator display fault", "WB-1"), T0);
    t.unload(yard, "Godown A", "A-1", 400, T0);
    t.captureTare(wb, Weighment.live(new BigDecimal("9.600"), true, "WB-1"), T0);
    return t;
  }

  @Test
  void aManualWeightBlocksBillingUntilApproved() {
    GateToken t = atBillingWithManualGross(wb);
    assertTrue(t.manualPendingApproval());
    assertEquals("sukhdev", t.manualEnteredBy());
    GateRuleViolation e = assertThrows(GateRuleViolation.class, () -> t.markBilled(office, "PB-U1-1025", T0));
    assertTrue(e.getMessage().contains("waiting for approval"));
    t.approveManualWeight(owner, "checked printout", T0);
    assertFalse(t.manualPendingApproval());
    t.markBilled(office, "PB-U1-1025", T0);
    assertEquals(GateStage.GATE_PASS, t.stage());
  }

  @Test
  void onlyAnApproverWhoDidNotEnterItCanApprove() {
    GateToken t = atBillingWithManualGross(wb);
    assertThrows(GateRuleViolation.class, () -> t.approveManualWeight(office, null, T0));
    assertThrows(GateRuleViolation.class, () -> t.approveManualWeight(wb, null, T0));
    GateToken byOwner = atBillingWithManualGross(owner);
    GateRuleViolation e = assertThrows(GateRuleViolation.class, () -> byOwner.approveManualWeight(owner, null, T0));
    assertTrue(e.getMessage().contains("someone other"));
    byOwner.approveManualWeight(manager, null, T0);
    assertFalse(byOwner.manualPendingApproval());
  }

  @Test
  void approvalWithNothingPendingIsRefused() {
    GateToken t = atGross();
    assertThrows(GateRuleViolation.class, () -> t.approveManualWeight(owner, null, T0));
  }

  @Test
  void pendingApprovalSurvivesRestore() {
    GateToken t = GateToken.restore(1025, "PB", "G", GateStage.BILLING, new BigDecimal("28.4"), new BigDecimal("9.6"), true, true, "sukhdev", 4);
    assertThrows(GateRuleViolation.class, () -> t.markBilled(office, "PB-U1-1025", T0));
  }

  @Test
  void anApproverCanCancelBeforeStockIsPosted() {
    GateToken t = atGross();
    t.captureGross(wb, Weighment.live(new BigDecimal("28.4"), true, "WB-1"), T0);
    assertThrows(GateRuleViolation.class, () -> t.cancel(wb, "vehicle left", T0));
    assertThrows(GateRuleViolation.class, () -> t.cancel(owner, " ", T0));
    t.cancel(owner, "Vehicle left without unloading", T0);
    assertEquals(GateStage.CANCELLED, t.stage());
    assertTrue(t.stage().terminal());
    assertThrows(GateRuleViolation.class, () -> t.exit(owner, T0));
  }

  @Test
  void aTokenInStockCannotBeCancelled() {
    GateToken t = atBillingWithManualGross(wb);
    GateRuleViolation e = assertThrows(GateRuleViolation.class, () -> t.cancel(owner, "mistake", T0));
    assertTrue(e.getMessage().contains("stock adjustment"));
  }
}
