package in.millos.domain.cmr;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * Turns a custom-milling agreement into a deadline risk: rice owed at the agreed outturn, what is left,
 * the pace needed, and the shortfall at current milling capacity.
 */
public final class CmrControlTower {
  private static final BigDecimal MEDIUM_LOAD = new BigDecimal("0.85");

  public CmrPosition assess(CmrObligation o, LocalDate today) {
    BigDecimal due = o.paddyReceivedMt().multiply(o.outturnPct()).divide(BigDecimal.valueOf(100), 3, RoundingMode.HALF_UP);
    BigDecimal balance = due.subtract(o.deliveredAcceptedMt()).max(BigDecimal.ZERO).setScale(3, RoundingMode.HALF_UP);
    long days = ChronoUnit.DAYS.between(today, o.deadline());
    if (days <= 0) {
      return new CmrPosition(due, balance, days, balance, balance, balance.signum() > 0 ? CmrRisk.HIGH : CmrRisk.LOW);
    }
    BigDecimal pace = balance.divide(BigDecimal.valueOf(days), 3, RoundingMode.HALF_UP);
    BigDecimal deliverable = o.riceCapacityMtPerDay().multiply(BigDecimal.valueOf(days));
    BigDecimal shortfall = balance.subtract(deliverable).max(BigDecimal.ZERO).setScale(3, RoundingMode.HALF_UP);
    CmrRisk risk = shortfall.signum() > 0 ? CmrRisk.HIGH
        : pace.compareTo(o.riceCapacityMtPerDay().multiply(MEDIUM_LOAD)) > 0 ? CmrRisk.MEDIUM : CmrRisk.LOW;
    return new CmrPosition(due, balance, days, pace, shortfall, risk);
  }
}
