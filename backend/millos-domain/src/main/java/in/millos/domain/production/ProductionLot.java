package in.millos.domain.production;

import in.millos.domain.yield.Fraction;
import in.millos.domain.yield.MassBalance;
import in.millos.domain.yield.MassBalanceResult;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * One production lot (milling, parboiling, sortex or packing). Material is issued in and fractions recorded out;
 * outputs can never exceed what went in, government (custody) paddy is never mixed with the mill's own, and a lot
 * whose mass balance is outside tolerance closes only with an approver's reason.
 */
public final class ProductionLot {
  private final String lotNo;
  private final LotKind kind;
  private LotStatus status;
  private Boolean custody;          // decided by the first input; null until then
  private BigDecimal inputKg;
  private final Map<Fraction, BigDecimal> outputsKg = new EnumMap<>(Fraction.class);
  private final List<String> events = new ArrayList<>();
  private final long version;

  private ProductionLot(String lotNo, LotKind kind, LotStatus status, Boolean custody, BigDecimal inputKg, Map<Fraction, BigDecimal> outputs, long version) {
    this.lotNo = lotNo; this.kind = kind; this.status = status; this.custody = custody; this.inputKg = inputKg; this.version = version;
    outputs.forEach((f, kg) -> { if (kg != null && kg.signum() != 0) outputsKg.put(f, kg); });
  }

  public static ProductionLot open(String lotNo, LotKind kind, Operator by) {
    if (lotNo == null || lotNo.isBlank()) throw new ProductionRuleViolation("Lot number is required");
    if (kind == null) throw new ProductionRuleViolation("Choose the production step for the lot");
    ProductionLot l = new ProductionLot(lotNo, kind, LotStatus.OPEN, null, BigDecimal.ZERO, Map.of(), 0);
    l.events.add("lot.opened by " + by.name());
    return l;
  }

  /** Rebuilds a lot from stored totals so the same rules apply to the next action. */
  public static ProductionLot restore(String lotNo, LotKind kind, LotStatus status, Boolean custody, BigDecimal inputKg, Map<Fraction, BigDecimal> outputs, long version) {
    return new ProductionLot(lotNo, kind, status, custody, inputKg == null ? BigDecimal.ZERO : inputKg, outputs, version);
  }

  public String lotNo() { return lotNo; }
  public LotKind kind() { return kind; }
  public LotStatus status() { return status; }
  public Boolean custody() { return custody; }
  public BigDecimal inputKg() { return inputKg; }
  public Map<Fraction, BigDecimal> outputsKg() { return Collections.unmodifiableMap(outputsKg); }
  public BigDecimal totalOutputKg() { return outputsKg.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add); }
  public List<String> events() { return Collections.unmodifiableList(events); }
  public long version() { return version; }

  /** Issues material into the lot. Custody (government) and own material cannot share a lot. */
  public void issueInput(BigDecimal kg, boolean custodyMaterial, Operator by) {
    requireOpen();
    positive(kg, "Input quantity");
    if (custody != null && custody != custodyMaterial)
      throw new ProductionRuleViolation("Lot " + lotNo + " holds " + (custody ? "government (custody)" : "the mill's own") + " material; "
          + (custodyMaterial ? "custody" : "own") + " material must go into a separate lot");
    custody = custodyMaterial;
    inputKg = inputKg.add(kg);
    events.add("lot.input " + kg.toPlainString() + " kg by " + by.name());
  }

  /** Records a produced fraction. Everything recorded out can never exceed what was issued in. */
  public void recordOutput(Fraction f, BigDecimal kg, Operator by) {
    requireOpen();
    if (f == null) throw new ProductionRuleViolation("Choose the fraction produced");
    positive(kg, "Output quantity");
    if (inputKg.signum() <= 0) throw new ProductionRuleViolation("Issue material into lot " + lotNo + " before recording output");
    BigDecimal after = totalOutputKg().add(kg);
    if (after.compareTo(inputKg) > 0)
      throw new ProductionRuleViolation("Outputs of lot " + lotNo + " would be " + after.stripTrailingZeros().toPlainString() + " kg, more than the "
          + inputKg.stripTrailingZeros().toPlainString() + " kg issued in; check the entry or issue more material");
    outputsKg.merge(f, kg, BigDecimal::add);
    events.add("lot.output " + f + " " + kg.toPlainString() + " kg by " + by.name());
  }

  /** Reverses a wrong entry (input or output). Needs an approver and a reason; totals can never go below zero. */
  public void reverse(Fraction outputFraction, BigDecimal kg, Operator by, String reason) {
    requireOpen();
    if (!by.approver()) throw new ProductionRuleViolation("Only the owner, mill manager or production manager can reverse an entry");
    if (reason == null || reason.isBlank()) throw new ProductionRuleViolation("A reversal needs a reason");
    positive(kg, "Reversal quantity");
    if (outputFraction == null) {
      BigDecimal after = inputKg.subtract(kg);
      if (after.signum() < 0) throw new ProductionRuleViolation("Cannot reverse more input than lot " + lotNo + " received");
      if (totalOutputKg().compareTo(after) > 0) throw new ProductionRuleViolation("Reverse the outputs first: they would exceed the remaining input");
      inputKg = after;
    } else {
      BigDecimal have = outputsKg.getOrDefault(outputFraction, BigDecimal.ZERO);
      if (have.compareTo(kg) < 0) throw new ProductionRuleViolation("Lot " + lotNo + " has only " + have.stripTrailingZeros().toPlainString() + " kg of " + outputFraction);
      BigDecimal left = have.subtract(kg);
      if (left.signum() == 0) outputsKg.remove(outputFraction); else outputsKg.put(outputFraction, left);
    }
    events.add("lot.reversed " + (outputFraction == null ? "INPUT" : outputFraction) + " " + kg.toPlainString() + " kg by " + by.name() + ": " + reason);
  }

  /** Mass balance as it stands now (for display while the lot runs). */
  public MassBalanceResult balance(MassBalance rule) {
    if (inputKg.signum() <= 0) throw new ProductionRuleViolation("Lot " + lotNo + " has no input yet");
    return rule.evaluate(inputKg, outputsKg);
  }

  /**
   * Closes the lot. A milling or parboiling lot needs a rice output; outside the tolerance the lot closes only with an
   * approver's reason, so losses are explained, not buried.
   */
  public MassBalanceResult close(MassBalance rule, Operator by, String reason) {
    requireOpen();
    if (inputKg.signum() <= 0) throw new ProductionRuleViolation("Lot " + lotNo + " has no input; cancel it instead of closing");
    if (outputsKg.keySet().stream().noneMatch(Fraction::isRice))
      throw new ProductionRuleViolation("Record the rice produced by lot " + lotNo + " before closing it");
    MassBalanceResult r = rule.evaluate(inputKg, outputsKg);
    if (r.exception()) {
      if (!by.approver())
        throw new ProductionRuleViolation("Lot " + lotNo + " has " + r.unaccountedPct().toPlainString() + "% unaccounted; the owner, mill manager or production manager must close it with a reason");
      if (reason == null || reason.isBlank())
        throw new ProductionRuleViolation("Lot " + lotNo + " has " + r.unaccountedPct().toPlainString() + "% unaccounted; give the reason for the loss");
    }
    status = LotStatus.CLOSED;
    events.add("lot.closed by " + by.name() + (r.exception() ? " with exception: " + reason : ""));
    return r;
  }

  /** Reopens a closed lot for a correction. Approver and reason required. */
  public void reopen(Operator by, String reason) {
    if (status != LotStatus.CLOSED) throw new ProductionRuleViolation("Lot " + lotNo + " is not closed");
    if (!by.approver()) throw new ProductionRuleViolation("Only the owner, mill manager or production manager can reopen a lot");
    if (reason == null || reason.isBlank()) throw new ProductionRuleViolation("Reopening a lot needs a reason");
    status = LotStatus.OPEN;
    events.add("lot.reopened by " + by.name() + ": " + reason);
  }

  private void requireOpen() { if (status != LotStatus.OPEN) throw new ProductionRuleViolation("Lot " + lotNo + " is closed; reopen it to make a correction"); }

  private static void positive(BigDecimal v, String what) {
    if (v == null || v.signum() <= 0) throw new ProductionRuleViolation(what + " must be positive");
  }
}
