package in.millos.domain.gate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * One vehicle's journey through the mill gate. Enforces stage order, desk ownership,
 * quality limits and weighment integrity. Every successful step records a {@link GateEvent}.
 */
public final class GateToken {
  private final int number;
  private final String vehicle;
  private final String party;
  private GateStage stage = GateStage.GATE_ENTRY;
  private final List<GateEvent> events = new ArrayList<>();
  private BigDecimal grossMt;
  private BigDecimal tareMt;
  private boolean manualWeight;
  private String godown;
  private String billNo;
  private long version;

  private GateToken(int number, String vehicle, String party) { this.number = number; this.vehicle = vehicle; this.party = party; }

  public static GateToken open(int number, String vehicle, String party, Actor by, Instant at) {
    if (!by.worksAt(Desk.GATE)) throw new GateRuleViolation("Only the gate desk can open a token");
    if (vehicle == null || vehicle.isBlank()) throw new GateRuleViolation("Vehicle number is required");
    GateToken t = new GateToken(number, vehicle, party);
    t.record("token.opened", by, vehicle + " · " + party, at);
    return t;
  }

  /** Rebuilds a token from persisted state so the same rules apply to the next step. Events list starts empty (only new events are pending). */
  public static GateToken restore(int number, String vehicle, String party, GateStage stage, BigDecimal grossMt, BigDecimal tareMt, boolean manualWeight, long version) {
    GateToken t = new GateToken(number, vehicle, party);
    t.stage = stage; t.grossMt = grossMt; t.tareMt = tareMt; t.manualWeight = manualWeight; t.version = version;
    return t;
  }

  /** Optimistic-lock version as loaded; the repository increments it on save. */
  public long version() { return version; }

  public int number() { return number; }
  public String vehicle() { return vehicle; }
  public String party() { return party; }
  public GateStage stage() { return stage; }
  public List<GateEvent> events() { return Collections.unmodifiableList(events); }
  public boolean hasManualWeight() { return manualWeight; }
  public String godown() { return godown; }
  public String billNo() { return billNo; }
  public BigDecimal grossMt() { return grossMt; }
  public BigDecimal tareMt() { return tareMt; }
  public BigDecimal netWeightMt() { return grossMt == null || tareMt == null ? null : grossMt.subtract(tareMt); }

  public void sendToQuality(Actor a, Instant at) { advance(a, GateStage.QUALITY, "token.sent_to_quality", null, at); }

  public void acceptQuality(Actor a, BigDecimal moisturePct, BigDecimal fmPct, BigDecimal rejectLimitPct, Instant at) {
    guard(a, GateStage.QUALITY);
    if (moisturePct.compareTo(rejectLimitPct) > 0)
      throw new GateRuleViolation("Moisture " + moisturePct + "% is above the " + rejectLimitPct + "% limit; reject or re-test");
    advance(a, GateStage.GROSS_WEIGHT, "quality.accepted", "moisture " + moisturePct + "% · FM " + fmPct + "%", at);
  }

  /** A load is turned away at the gate or by the lab; once weighed in, its paddy is in stock and must go through billing. */
  public void reject(Actor a, String reason, Instant at) {
    if (!stage.terminal() && stage != GateStage.GATE_ENTRY && stage != GateStage.QUALITY)
      throw new GateRuleViolation("Only a load at the gate or quality desk can be rejected");
    guard(a, stage);
    if (reason == null || reason.isBlank()) throw new GateRuleViolation("A rejection needs a reason");
    record("token.rejected", a, reason, at);
    stage = GateStage.REJECTED;
  }

  public void captureGross(Actor a, Weighment w, Instant at) {
    guard(a, GateStage.GROSS_WEIGHT);
    validate(w);
    grossMt = w.mt();
    advance(a, GateStage.UNLOADING, "weighment.gross", describe(w), at);
  }

  public void unload(Actor a, String godown, String stack, int bags, Instant at) {
    guard(a, GateStage.UNLOADING);
    if (godown == null || godown.isBlank()) throw new GateRuleViolation("Choose the godown or silo the paddy was unloaded into");
    if (bags <= 0) throw new GateRuleViolation("Bags unloaded must be positive");
    this.godown = godown;
    advance(a, GateStage.TARE_WEIGHT, "token.unloaded", godown + " " + stack + " · " + bags + " bags", at);
  }

  public void captureTare(Actor a, Weighment w, Instant at) {
    guard(a, GateStage.TARE_WEIGHT);
    validate(w);
    if (w.mt().compareTo(grossMt) >= 0) throw new GateRuleViolation("Tare " + w.mt() + " MT must be lower than gross " + grossMt + " MT");
    tareMt = w.mt();
    advance(a, GateStage.BILLING, "weighment.tare", describe(w), at);
  }

  public void markBilled(Actor a, String billNo, Instant at) {
    guard(a, GateStage.BILLING);
    if (billNo == null || billNo.isBlank()) throw new GateRuleViolation("Bill number is required");
    this.billNo = billNo;
    advance(a, GateStage.GATE_PASS, "token.billed", billNo, at);
  }

  public void exit(Actor a, Instant at) { advance(a, GateStage.EXITED, "token.exited", null, at); }

  private void validate(Weighment w) {
    if (w.mt() == null || w.mt().signum() <= 0) throw new GateRuleViolation("Weight must be positive");
    if (w.manual()) {
      if (w.reason() == null || w.reason().isBlank()) throw new GateRuleViolation("A manual weight needs a reason");
      manualWeight = true;
    } else if (!w.stable()) {
      throw new GateRuleViolation("Wait for a stable reading before capturing");
    }
  }

  private static String describe(Weighment w) { return w.mt() + " MT · " + w.deviceId() + (w.manual() ? " · manual: " + w.reason() : " · stable"); }

  private void guard(Actor a, GateStage expected) {
    if (stage.terminal()) throw new GateRuleViolation("Token " + number + " is closed (" + stage + ")");
    if (stage != expected) throw new GateRuleViolation("Token " + number + " is at " + stage + ", not " + expected);
    if (!a.worksAt(stage.desk())) throw new GateRuleViolation(a.name() + " does not work at the " + stage.desk() + " desk");
  }

  private void advance(Actor a, GateStage next, String type, String detail, Instant at) {
    guard(a, stage);
    record(type, a, detail, at);
    stage = next;
  }

  private void record(String type, Actor a, String detail, Instant at) { events.add(new GateEvent(number, type, a.name(), detail, at)); }
}
