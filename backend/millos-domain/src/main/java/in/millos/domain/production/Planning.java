package in.millos.domain.production;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

/**
 * Production plans by day and shift. Shifts follow the common three-shift mill day in India: A 06:00-14:00,
 * B 14:00-22:00, C 22:00-06:00 (ending the next morning). A plan is met at 95% of the planned paddy; a yield more than
 * 2 points under target is flagged.
 */
public final class Planning {
  private Planning() {}
  public static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
  public static final List<String> SHIFTS = List.of("A", "B", "C");

  public static class PlanRuleViolation extends RuntimeException {
    private static final long serialVersionUID = 1L;
    public PlanRuleViolation(String m) { super(m); }
  }

  public static ZonedDateTime shiftStart(LocalDate day, String shift) {
    return switch (shift) {
      case "A" -> day.atTime(6, 0).atZone(INDIA);
      case "B" -> day.atTime(14, 0).atZone(INDIA);
      case "C" -> day.atTime(22, 0).atZone(INDIA);
      default -> throw new PlanRuleViolation("Shift is A (06-14), B (14-22) or C (22-06)");
    };
  }
  public static ZonedDateTime shiftEnd(LocalDate day, String shift) { return shiftStart(day, shift).plusHours(8); }

  public static void requirePlan(String shift, String variety, BigDecimal paddyMt, BigDecimal targetYieldPct) {
    if (!SHIFTS.contains(shift)) throw new PlanRuleViolation("Shift is A (06-14), B (14-22) or C (22-06)");
    if (variety == null || variety.isBlank()) throw new PlanRuleViolation("Give the variety to mill");
    if (paddyMt == null || paddyMt.signum() <= 0 || paddyMt.compareTo(BigDecimal.valueOf(1000)) > 0)
      throw new PlanRuleViolation("Planned paddy is more than 0 and at most 1,000 MT a shift");
    if (targetYieldPct == null || targetYieldPct.compareTo(BigDecimal.valueOf(40)) < 0 || targetYieldPct.compareTo(BigDecimal.valueOf(80)) > 0)
      throw new PlanRuleViolation("Target head rice yield is 40% to 80%");
  }

  public enum Status { UPCOMING, RUNNING, MET, SHORT, NOT_RUN }

  /** How a shift went against its plan; actual paddy in MT, head rice yield in % (null when nothing milled). */
  public record Result(Status status, BigDecimal adherencePct, BigDecimal yieldPct, boolean yieldLow) {}

  public static Result assess(LocalDate day, String shift, ZonedDateTime now, BigDecimal plannedMt, BigDecimal targetYieldPct,
                              BigDecimal actualPaddyMt, BigDecimal actualHeadRiceMt) {
    BigDecimal actual = actualPaddyMt == null ? BigDecimal.ZERO : actualPaddyMt;
    BigDecimal adherence = actual.multiply(BigDecimal.valueOf(100)).divide(plannedMt, 1, RoundingMode.HALF_UP);
    BigDecimal yield = actual.signum() > 0 && actualHeadRiceMt != null
        ? actualHeadRiceMt.multiply(BigDecimal.valueOf(100)).divide(actual, 1, RoundingMode.HALF_UP) : null;
    boolean low = yield != null && yield.compareTo(targetYieldPct.subtract(BigDecimal.valueOf(2))) < 0;
    Status s;
    if (now.isBefore(shiftStart(day, shift))) s = Status.UPCOMING;
    else if (now.isBefore(shiftEnd(day, shift))) s = Status.RUNNING;
    else if (actual.signum() == 0) s = Status.NOT_RUN;
    else s = adherence.compareTo(BigDecimal.valueOf(95)) >= 0 ? Status.MET : Status.SHORT;
    return new Result(s, adherence, yield, low);
  }
}
