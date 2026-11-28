package in.millos.domain.gate;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class GateTokenTest {
  private static BigDecimal d(String s) { return new BigDecimal(s); }
  private static final Instant T0 = Instant.parse("2026-11-28T06:00:00Z");
  private final Actor watchman = new Actor("ram", Set.of(Desk.GATE));
  private final Actor lab = new Actor("lab", Set.of(Desk.QUALITY));
  private final Actor wb = new Actor("sukhdev", Set.of(Desk.WEIGHBRIDGE));
  private final Actor yard = new Actor("baldev", Set.of(Desk.YARD));
  private final Actor office = new Actor("neha", Set.of(Desk.OFFICE));
  private final Actor owner = Actor.owner("shalender");

  private GateToken newToken() { return GateToken.open(1025, "PB 10 AB 4521", "Gurpreet Singh", watchman, T0); }

  @Test
  void newTokenStartsAtGateEntryAndRecordsAnEvent() {
    GateToken t = newToken();
    assertEquals(GateStage.GATE_ENTRY, t.stage());
    assertEquals(1, t.events().size());
  }

  @Test
  void onlyTheDeskOwningTheStageCanAct() {
    GateToken t = newToken();
    assertThrows(GateRuleViolation.class, () -> t.sendToQuality(lab, T0));
    t.sendToQuality(watchman, T0);
    assertEquals(GateStage.QUALITY, t.stage());
  }

  @Test
  void ownerCanActAtAnyDesk() {
    GateToken t = newToken();
    t.sendToQuality(owner, T0);
    t.acceptQuality(owner, d("17.8"), d("0.6"), d("21"), T0);
    assertEquals(GateStage.GROSS_WEIGHT, t.stage());
  }

  @Test
  void qualityAboveRejectLimitCannotBeAccepted() {
    GateToken t = newToken(); t.sendToQuality(watchman, T0);
    assertThrows(GateRuleViolation.class, () -> t.acceptQuality(lab, d("22.4"), d("1.2"), d("21"), T0));
  }

  @Test
  void rejectionNeedsAReasonAndClosesTheToken() {
    GateToken t = newToken(); t.sendToQuality(watchman, T0);
    assertThrows(GateRuleViolation.class, () -> t.reject(lab, " ", T0));
    t.reject(lab, "Moisture 22.4% above limit", T0);
    assertEquals(GateStage.REJECTED, t.stage());
    assertThrows(GateRuleViolation.class, () -> t.sendToQuality(owner, T0));
  }

  @Test
  void aLoadCanBeTurnedAwayAtTheGateButNotOnceItIsWeighedIn() {
    GateToken atGate = newToken();
    atGate.reject(watchman, "Wrong party documents", T0);
    assertEquals(GateStage.REJECTED, atGate.stage());

    GateToken weighed = atGross();
    weighed.captureGross(wb, Weighment.live(d("28.42"), true, "WB-1"), T0);
    // Gross is on record and the paddy is being unloaded into stock: a rejection now would orphan the receipt.
    GateRuleViolation e = assertThrows(GateRuleViolation.class, () -> weighed.reject(owner, "Changed mind", T0));
    assertEquals("Only a load at the gate or quality desk can be rejected", e.getMessage());
    assertEquals(GateStage.UNLOADING, weighed.stage());
  }

  @Test
  void unstableWeightIsRefusedUnlessEnteredManuallyWithReason() {
    GateToken t = atGross();
    assertThrows(GateRuleViolation.class, () -> t.captureGross(wb, Weighment.live(d("28.42"), false, "WB-1"), T0));
    assertThrows(GateRuleViolation.class, () -> t.captureGross(wb, Weighment.manual(d("28.42"), "", "WB-1"), T0));
    t.captureGross(wb, Weighment.manual(d("28.42"), "Indicator display fault", "WB-1"), T0);
    assertTrue(t.hasManualWeight());
    assertEquals(GateStage.UNLOADING, t.stage());
  }

  @Test
  void tareMustBeLowerThanGross() {
    GateToken t = atGross();
    t.captureGross(wb, Weighment.live(d("28.42"), true, "WB-1"), T0);
    t.unload(yard, "Silo 1", "-", 560, T0);
    assertThrows(GateRuleViolation.class, () -> t.captureTare(wb, Weighment.live(d("28.50"), true, "WB-1"), T0));
    t.captureTare(wb, Weighment.live(d("9.61"), true, "WB-1"), T0);
    assertEquals(GateStage.BILLING, t.stage());
    assertEquals(d("18.81"), t.netWeightMt());
  }

  @Test
  void fullJourneyEndsExitedWithOneEventPerStep() {
    GateToken t = atGross();
    t.captureGross(wb, Weighment.live(d("28.42"), true, "WB-1"), T0);
    t.unload(yard, "Silo 1", "-", 560, T0);
    t.captureTare(wb, Weighment.live(d("9.61"), true, "WB-1"), T0);
    t.markBilled(office, "PB-2318", T0);
    t.exit(watchman, T0);
    assertEquals(GateStage.EXITED, t.stage());
    assertEquals(8, t.events().size());
  }

  @Test
  void unloadingNeedsAGodown() {
    GateToken t = atGross(); t.captureGross(wb, Weighment.live(d("28.42"), true, "WB-1"), T0);
    assertThrows(GateRuleViolation.class, () -> t.unload(yard, "", "-", 560, T0));
  }

  private GateToken atGross() {
    GateToken t = newToken(); t.sendToQuality(watchman, T0); t.acceptQuality(lab, d("17.8"), d("0.6"), d("21"), T0); return t;
  }

  @Test
  void restoredTokenContinuesFromItsStoredStageWithTheSameRules() {
    GateToken t = GateToken.restore(1021, "HR 26 CK 1190", "Harjit Traders", GateStage.TARE_WEIGHT, d("34.80"), null, true, 4);
    assertEquals(GateStage.TARE_WEIGHT, t.stage());
    assertTrue(t.hasManualWeight());
    assertEquals(4L, t.version());
    assertThrows(GateRuleViolation.class, () -> t.captureTare(wb, Weighment.live(d("35.00"), true, "WB-1"), T0));
    t.captureTare(wb, Weighment.live(d("11.25"), true, "WB-1"), T0);
    assertEquals(d("23.55"), t.netWeightMt());
    assertEquals(1, t.events().size(), "only new events are pending");
  }
}
