package in.millos.domain.cmr;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Set;

/**
 * Custom milling for the government. The agency's paddy is received against an agreement; the mill owes rice at the agreed
 * outturn on what it received; rice goes to the depot under an acknowledgement note, blended with fortified kernels (FRK)
 * at the scheme's ratio; the depot accepts or rejects each note once, and a rejected lot goes again as a re-delivery.
 */
public final class CmrRules {
  public static final Set<String> RICE_TYPES = Set.of("RAW", "BOILED");
  public static final BigDecimal DEFAULT_FRK_TOLERANCE_PCT = new BigDecimal("5");
  private CmrRules() {}

  public record Agreement(String season, String agency, String riceType, BigDecimal paddyAllottedMt, BigDecimal outturnPct,
                          BigDecimal frkRiceKgPerKernelKg, LocalDate deadline) {
    public Agreement {
      if (season == null || season.isBlank()) throw new CmrRuleViolation("Give the season, for example Kharif 2025-26");
      if (agency == null || agency.isBlank()) throw new CmrRuleViolation("Give the agency (FCI or the state civil supplies corporation)");
      if (riceType == null || !RICE_TYPES.contains(riceType)) throw new CmrRuleViolation("Rice type must be RAW or BOILED");
      if (paddyAllottedMt == null || paddyAllottedMt.signum() <= 0) throw new CmrRuleViolation("Paddy allotted must be positive");
      if (outturnPct == null || outturnPct.compareTo(new BigDecimal("50")) < 0 || outturnPct.compareTo(new BigDecimal("75")) > 0)
        throw new CmrRuleViolation("Outturn must be between 50% and 75% (usually 67% for raw rice, 68% for boiled)");
      if (frkRiceKgPerKernelKg != null && frkRiceKgPerKernelKg.compareTo(BigDecimal.TEN) < 0) throw new CmrRuleViolation("FRK ratio is rice kg per kernel kg, for example 100 (1 kg kernels in 100 kg rice)");
      if (deadline == null) throw new CmrRuleViolation("Give the delivery deadline");
    }
  }

  /** Paddy can be received only on an open agreement with allotment left. */
  public static void requireCanReceive(String status, BigDecimal allottedMt, BigDecimal receivedMt) {
    if (!"OPEN".equals(status)) throw new CmrRuleViolation("This CMR agreement is closed; choose an open agreement");
    if (receivedMt.compareTo(allottedMt) >= 0)
      throw new CmrRuleViolation("The agreement's paddy allotment (" + allottedMt.stripTrailingZeros().toPlainString() + " MT) is fully received");
  }

  /** Rice owed: paddy received × outturn. */
  public static BigDecimal riceDue(BigDecimal receivedMt, BigDecimal outturnPct) {
    return receivedMt.multiply(outturnPct).divide(BigDecimal.valueOf(100), 3, RoundingMode.HALF_UP);
  }

  /** Never deliver more than is still owed (rice due less what is accepted or still at the depot). */
  public static void requireWithinDue(BigDecimal riceMt, BigDecimal dueMt, BigDecimal acceptedOrPendingMt) {
    if (riceMt == null || riceMt.signum() <= 0) throw new CmrRuleViolation("Rice delivered must be positive");
    BigDecimal left = dueMt.subtract(acceptedOrPendingMt);
    if (riceMt.compareTo(left) > 0)
      throw new CmrRuleViolation("Only " + left.max(BigDecimal.ZERO).stripTrailingZeros().toPlainString() + " MT is still owed on this agreement (rice due less delivered and pending at the depot)");
  }

  /** FRK kernels for the rice in the lorry, at the scheme ratio, within tolerance. No ratio: no kernels expected. */
  public static void requireFrkBlend(BigDecimal riceMt, BigDecimal frkKg, BigDecimal riceKgPerKernelKg, BigDecimal tolerancePct) {
    if (riceKgPerKernelKg == null) {
      if (frkKg != null && frkKg.signum() > 0) throw new CmrRuleViolation("This agreement has no FRK blending; record no kernels");
      return;
    }
    FrkBlendCheck check = new FrkBlendCheck(riceKgPerKernelKg, tolerancePct);
    BigDecimal riceKg = riceMt.multiply(BigDecimal.valueOf(1000));
    if (frkKg == null || !check.isWithinSpec(riceKg, frkKg))
      throw new CmrRuleViolation("FRK for " + riceMt.stripTrailingZeros().toPlainString() + " MT rice should be " + check.requiredKernelsKg(riceKg).stripTrailingZeros().toPlainString()
          + " kg (within " + tolerancePct.stripTrailingZeros().toPlainString() + "%); " + (frkKg == null ? "none" : frkKg.stripTrailingZeros().toPlainString() + " kg") + " recorded");
  }

  /** The depot's result is recorded once. A rejection needs its reason. */
  public static void requireResult(String current, String result, String reason) {
    if (!"PENDING".equals(current)) throw new CmrRuleViolation("The depot result for this note is already recorded");
    if (!Set.of("ACCEPTED", "REJECTED").contains(result)) throw new CmrRuleViolation("The depot result is ACCEPTED or REJECTED");
    if ("REJECTED".equals(result) && (reason == null || reason.trim().length() < 5)) throw new CmrRuleViolation("Give the depot's reason for rejecting");
  }

  /** A re-delivery replaces a rejected note, once. */
  public static void requireRedeliveryOf(String rejectedResult, boolean alreadyRedelivered) {
    if (!"REJECTED".equals(rejectedResult)) throw new CmrRuleViolation("Only a rejected note can be re-delivered");
    if (alreadyRedelivered) throw new CmrRuleViolation("This rejected note has already been re-delivered");
  }
}
