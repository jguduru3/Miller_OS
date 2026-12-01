package in.millos.domain.maintenance;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Set;

/**
 * Machines, their upkeep and their breakdowns. A task falls due by calendar days, by running hours on the machine's hour
 * meter, or (statutory work such as the boiler certificate under the Indian Boiler Regulations or the weighbridge's Legal
 * Metrology stamping) by the expiry of the certificate last issued. Hour meters only go forward. A breakdown is closed
 * once, with what was done.
 */
public final class MaintenanceRules {
  private MaintenanceRules() {}

  public static final Set<String> KINDS = Set.of("PRECLEANER", "DESTONER", "HUSKER", "SEPARATOR", "WHITENER", "POLISHER", "GRADER", "SORTER",
      "DRYER", "BOILER", "PARBOILING", "ELEVATOR", "CONVEYOR", "GENERATOR", "WEIGHBRIDGE", "COMPRESSOR", "OTHER");
  public static final int DUE_SOON_DAYS = 7;

  public enum Due { OK, DUE_SOON, OVERDUE }

  /** How a task falls due: exactly one of interval days, interval hours, or (statutory) certificate expiry. */
  public record Task(String title, Integer intervalDays, Integer intervalHours, boolean statutory) {
    public Task {
      if (title == null || title.isBlank()) throw new MaintenanceRuleViolation("Give the task, for example 'Change husker rubber rolls'");
      int ways = (intervalDays != null ? 1 : 0) + (intervalHours != null ? 1 : 0);
      if (statutory && ways != 0) throw new MaintenanceRuleViolation("A statutory task falls due when its certificate expires; give no interval");
      if (!statutory && ways != 1) throw new MaintenanceRuleViolation("Give the interval in days or in running hours (one of them)");
      if (intervalDays != null && (intervalDays < 1 || intervalDays > 1825)) throw new MaintenanceRuleViolation("Interval must be 1 to 1825 days");
      if (intervalHours != null && (intervalHours < 1 || intervalHours > 100000)) throw new MaintenanceRuleViolation("Interval must be 1 to 100000 running hours");
    }
  }

  /** Where a task stands: when it is next due (date or hours) and whether it is due soon or overdue. Never done: due now. */
  public record Position(LocalDate dueOn, BigDecimal dueAtHours, Due status) {}

  public static Position position(Task t, LocalDate lastDoneOn, BigDecimal lastDoneHours, LocalDate certificateValidTo, BigDecimal meterHours, LocalDate today) {
    if (t.statutory()) {
      if (certificateValidTo == null) return new Position(today, null, Due.OVERDUE);
      return new Position(certificateValidTo, null, byDate(certificateValidTo, today));
    }
    if (t.intervalDays() != null) {
      if (lastDoneOn == null) return new Position(today, null, Due.OVERDUE);
      LocalDate due = lastDoneOn.plusDays(t.intervalDays());
      return new Position(due, null, byDate(due, today));
    }
    if (lastDoneHours == null) return new Position(null, meterHours, Due.OVERDUE);
    BigDecimal due = lastDoneHours.add(BigDecimal.valueOf(t.intervalHours()));
    BigDecimal soon = due.subtract(BigDecimal.valueOf(t.intervalHours()).divide(BigDecimal.TEN, 2, RoundingMode.HALF_UP));
    Due s = meterHours == null ? Due.OK : meterHours.compareTo(due) >= 0 ? Due.OVERDUE : meterHours.compareTo(soon) >= 0 ? Due.DUE_SOON : Due.OK;
    return new Position(null, due, s);
  }

  private static Due byDate(LocalDate due, LocalDate today) {
    if (!due.isAfter(today)) return Due.OVERDUE;
    return ChronoUnit.DAYS.between(today, due) <= DUE_SOON_DAYS ? Due.DUE_SOON : Due.OK;
  }

  /** An hour meter only goes forward (a replaced meter is a new machine record, or an owner correction with a reason). */
  public static void requireMeterForward(BigDecimal previous, BigDecimal reading) {
    if (reading == null || reading.signum() < 0) throw new MaintenanceRuleViolation("The hour meter reading must be zero or more");
    if (previous != null && reading.compareTo(previous) < 0)
      throw new MaintenanceRuleViolation("The hour meter cannot go back: last reading " + previous.stripTrailingZeros().toPlainString() + " h, now " + reading.stripTrailingZeros().toPlainString() + " h");
  }

  /** Statutory work is done when the new certificate is recorded, valid into the future. */
  public static void requireCertificate(boolean statutory, String certificateNo, LocalDate validTo, LocalDate doneOn) {
    if (!statutory) return;
    if (certificateNo == null || certificateNo.isBlank()) throw new MaintenanceRuleViolation("Statutory work needs the certificate number (boiler inspection, Legal Metrology stamping)");
    if (validTo == null || !validTo.isAfter(doneOn)) throw new MaintenanceRuleViolation("Give the date the new certificate is valid to, after the date of the work");
  }

  /** Closing a breakdown: once, after it started, with what was done. Returns the downtime in minutes. */
  public static long close(boolean alreadyClosed, Instant startedAt, Instant endedAt, String action) {
    if (alreadyClosed) throw new MaintenanceRuleViolation("This breakdown is already closed");
    if (endedAt == null || endedAt.isBefore(startedAt)) throw new MaintenanceRuleViolation("The machine cannot be running again before it stopped");
    if (action == null || action.trim().length() < 10) throw new MaintenanceRuleViolation("Say what was done to fix it (at least 10 characters)");
    return Duration.between(startedAt, endedAt).toMinutes();
  }

  /** Reliability over a period: mean time between failures and mean time to repair, in hours. No failures: no figures. */
  public record Reliability(int failures, BigDecimal downtimeHours, BigDecimal mtbfHours, BigDecimal mttrHours, BigDecimal availabilityPct) {}

  public static Reliability reliability(BigDecimal periodHours, int failures, long downtimeMinutes) {
    BigDecimal down = BigDecimal.valueOf(downtimeMinutes).divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP);
    BigDecimal up = periodHours.subtract(down).max(BigDecimal.ZERO);
    BigDecimal avail = periodHours.signum() > 0 ? up.multiply(BigDecimal.valueOf(100)).divide(periodHours, 2, RoundingMode.HALF_UP) : null;
    if (failures == 0) return new Reliability(0, down, null, null, avail);
    return new Reliability(failures, down, up.divide(BigDecimal.valueOf(failures), 2, RoundingMode.HALF_UP),
        down.divide(BigDecimal.valueOf(failures), 2, RoundingMode.HALF_UP), avail);
  }
}
