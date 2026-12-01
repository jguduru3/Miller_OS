package in.millos.domain.labour;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Mill labour: permanent and casual workers paid by the day, hamali gangs paid by the bag. Piece work for a gang is shared
 * among the members present that day (a half day counts half). Hamali bags claimed are checked against the bags the gate
 * and dispatch actually recorded. Wages for a period: days x daily rate plus piece shares; PF and ESI when the mill has
 * switched them on (rates and limits are mill settings to confirm with the accountant); advances recovered without taking
 * pay below zero; and a flag where a day's pay falls under the minimum wage the mill has set.
 */
public final class LabourRules {
  private LabourRules() {}

  public static final Set<String> KINDS = Set.of("PERMANENT", "CASUAL", "HAMALI");
  public static final Set<String> ACTIVITIES = Set.of("UNLOAD", "LOAD", "STACK", "OTHER");
  static final BigDecimal HUNDRED = BigDecimal.valueOf(100), CLAIM_TOLERANCE = new BigDecimal("1.05");

  public record Worker(String name, String kind, BigDecimal dailyRate, String uan, String esiNo, String mobile) {
    public Worker {
      if (name == null || name.isBlank()) throw new LabourRuleViolation("Give the worker's name");
      if (kind == null || !KINDS.contains(kind)) throw new LabourRuleViolation("A worker is PERMANENT, CASUAL or HAMALI");
      if (!"HAMALI".equals(kind) && (dailyRate == null || dailyRate.signum() <= 0)) throw new LabourRuleViolation("Give the daily rate for a permanent or casual worker");
      if (dailyRate != null && (dailyRate.signum() < 0 || dailyRate.compareTo(BigDecimal.valueOf(10000)) > 0)) throw new LabourRuleViolation("Daily rate must be between ₹0 and ₹10,000");
      if (uan != null && !uan.matches("\\d{12}")) throw new LabourRuleViolation("UAN (PF number) is 12 digits");
      if (esiNo != null && !esiNo.matches("\\d{10}|\\d{17}")) throw new LabourRuleViolation("ESI insurance number is 10 or 17 digits");
      if (mobile != null && !mobile.matches("[6-9]\\d{9}")) throw new LabourRuleViolation("Mobile number is 10 digits starting 6 to 9");
    }
  }

  /** P counts a full day, H half, A nothing. */
  public static BigDecimal dayWeight(String status) {
    return switch (status == null ? "" : status) {
      case "P" -> BigDecimal.ONE;
      case "H" -> new BigDecimal("0.5");
      case "A" -> BigDecimal.ZERO;
      default -> throw new LabourRuleViolation("Attendance is P (present), H (half day) or A (absent)");
    };
  }

  /** A gang's piece work for the day: bags x rate, shared by weight among members present; paise left over go to the first (the leader). */
  public static Map<String, BigDecimal> shares(BigDecimal amount, Map<String, BigDecimal> presentWeights) {
    BigDecimal total = presentWeights.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    if (total.signum() == 0) throw new LabourRuleViolation("No one in the gang is marked present that day; mark attendance first");
    Map<String, BigDecimal> out = new LinkedHashMap<>();
    BigDecimal given = BigDecimal.ZERO;
    for (Map.Entry<String, BigDecimal> e : presentWeights.entrySet()) {
      BigDecimal s = amount.multiply(e.getValue()).divide(total, 2, RoundingMode.DOWN);
      out.put(e.getKey(), s); given = given.add(s);
    }
    BigDecimal rest = amount.subtract(given);
    String first = presentWeights.entrySet().stream().filter(e -> e.getValue().signum() > 0).findFirst().orElseThrow().getKey();
    out.put(first, out.get(first).add(rest));
    return out;
  }

  public static BigDecimal pieceAmount(int bags, BigDecimal ratePerBag) {
    if (bags <= 0) throw new LabourRuleViolation("Bags must be more than zero");
    if (ratePerBag == null || ratePerBag.signum() <= 0 || ratePerBag.compareTo(BigDecimal.valueOf(100)) > 0) throw new LabourRuleViolation("Rate per bag must be between ₹0 and ₹100");
    return ratePerBag.multiply(BigDecimal.valueOf(bags)).setScale(2, RoundingMode.HALF_UP);
  }

  /** Claimed bags more than 5% above what the gate or dispatch recorded that day are refused (and need a reason to override). */
  public static boolean claimExceedsRecord(int claimedBags, int recordedBags) {
    return BigDecimal.valueOf(claimedBags).compareTo(BigDecimal.valueOf(recordedBags).multiply(CLAIM_TOLERANCE)) > 0;
  }

  public record Statutory(boolean pf, BigDecimal pfEmployeePct, BigDecimal pfEmployerPct, BigDecimal pfCeilingMonthly,
                          boolean esi, BigDecimal esiEmployeePct, BigDecimal esiEmployerPct, BigDecimal esiLimitMonthly, BigDecimal minimumWagePerDay) {}

  public record Line(BigDecimal days, BigDecimal timeWages, BigDecimal pieceWages, BigDecimal gross, BigDecimal pfEmployee, BigDecimal pfEmployer,
                     BigDecimal esiEmployee, BigDecimal esiEmployer, BigDecimal advanceRecovered, BigDecimal net, boolean belowMinimumWage, List<String> notes) {}

  /**
   * One worker's line for a period of periodDays. PF on gross up to the monthly ceiling scaled to the period; ESI when the
   * pay, scaled to a month, is within the limit (the employee share rounded up to the rupee, as ESIC does). Advance recovery
   * never takes net pay below zero. Figures are an estimate for the wage sheet; the PF and ESI returns are the authority.
   */
  public static Line line(BigDecimal days, BigDecimal dailyRate, BigDecimal pieceWages, int periodDays, Statutory s, BigDecimal advanceOutstanding) {
    if (periodDays < 1 || periodDays > 31) throw new LabourRuleViolation("A wage period is 1 to 31 days");
    List<String> notes = new ArrayList<>();
    BigDecimal time = dailyRate == null ? BigDecimal.ZERO : days.multiply(dailyRate).setScale(2, RoundingMode.HALF_UP);
    BigDecimal gross = time.add(pieceWages).setScale(2, RoundingMode.HALF_UP);
    BigDecimal scale = BigDecimal.valueOf(periodDays).divide(BigDecimal.valueOf(30), 6, RoundingMode.HALF_UP);
    BigDecimal pfE = BigDecimal.ZERO, pfR = BigDecimal.ZERO, esiE = BigDecimal.ZERO, esiR = BigDecimal.ZERO;
    if (s.pf() && gross.signum() > 0) {
      BigDecimal base = gross.min(s.pfCeilingMonthly().multiply(scale).setScale(2, RoundingMode.HALF_UP));
      pfE = base.multiply(s.pfEmployeePct()).divide(HUNDRED, 0, RoundingMode.HALF_UP);
      pfR = base.multiply(s.pfEmployerPct()).divide(HUNDRED, 0, RoundingMode.HALF_UP);
      if (base.compareTo(gross) < 0) notes.add("PF on wages up to the ceiling only");
    }
    if (s.esi() && gross.signum() > 0) {
      BigDecimal monthly = gross.divide(scale, 2, RoundingMode.HALF_UP);
      if (monthly.compareTo(s.esiLimitMonthly()) <= 0) {
        esiE = gross.multiply(s.esiEmployeePct()).divide(HUNDRED, 0, RoundingMode.CEILING);
        esiR = gross.multiply(s.esiEmployerPct()).divide(HUNDRED, 0, RoundingMode.CEILING);
      } else notes.add("Above the ESI wage limit");
    }
    BigDecimal afterDeductions = gross.subtract(pfE).subtract(esiE);
    BigDecimal adv = advanceOutstanding == null ? BigDecimal.ZERO : advanceOutstanding.min(afterDeductions.max(BigDecimal.ZERO)).setScale(2, RoundingMode.HALF_UP);
    if (advanceOutstanding != null && adv.compareTo(advanceOutstanding) < 0) notes.add("Advance partly recovered; the rest carries over");
    boolean below = s.minimumWagePerDay() != null && s.minimumWagePerDay().signum() > 0 && days.signum() > 0
        && gross.divide(days, 2, RoundingMode.HALF_UP).compareTo(s.minimumWagePerDay()) < 0;
    if (below) notes.add("Pay per day below the minimum wage set for the mill");
    return new Line(days, time, pieceWages.setScale(2, RoundingMode.HALF_UP), gross, pfE, pfR, esiE, esiR, adv, afterDeductions.subtract(adv), below, notes);
  }

  /** The person who prepared a wage sheet cannot approve it. */
  public static void requireApprover(String preparedBy, String approver) {
    if (preparedBy != null && preparedBy.equals(approver)) throw new LabourRuleViolation("The wage sheet must be approved by someone other than who prepared it");
  }

  /** Income Tax Act s.40A(3): cash paid to one person in a day above ₹10,000 is not allowed as an expense. */
  public static void requireCashWithinLimit(String mode, BigDecimal net) {
    if ("CASH".equals(mode) && net.compareTo(BigDecimal.valueOf(10000)) > 0)
      throw new LabourRuleViolation("Cash above ₹10,000 to one person in a day is refused (Income Tax Act s.40A(3)); pay by bank");
  }
}
