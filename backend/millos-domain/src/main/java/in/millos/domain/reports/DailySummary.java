package in.millos.domain.reports;

import in.millos.domain.sales.Credit;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** The owner's day on one screen and in one message (for WhatsApp or email): material, money, and what needs a decision. */
public record DailySummary(LocalDate day, String mill, long trucksIn, BigDecimal paddyReceivedMt, BigDecimal purchaseValue,
                           BigDecimal paddyMilledMt, BigDecimal riceProducedMt, BigDecimal headRiceYieldPct, BigDecimal dispatchedMt,
                           BigDecimal invoiced, BigDecimal received, BigDecimal paid, BigDecimal cashIn, BigDecimal cashOut,
                           List<Alert> alerts) {

  /** Plain text, short lines, Indian number grouping: readable on a phone. */
  public String text() {
    StringBuilder b = new StringBuilder();
    b.append(mill).append(" — ").append(day.format(DateTimeFormatter.ofPattern("d MMM yyyy"))).append('\n');
    b.append("Paddy in: ").append(mt(paddyReceivedMt)).append(" from ").append(trucksIn).append(trucksIn == 1 ? " truck" : " trucks")
        .append(" (").append(Credit.rupees(purchaseValue)).append(")\n");
    b.append("Milled: ").append(mt(paddyMilledMt)).append(" · rice ").append(mt(riceProducedMt));
    if (headRiceYieldPct != null) b.append(" · head rice ").append(headRiceYieldPct.setScale(1, RoundingMode.HALF_UP).toPlainString()).append('%');
    b.append('\n');
    b.append("Dispatched: ").append(mt(dispatchedMt)).append(" · invoiced ").append(Credit.rupees(invoiced)).append('\n');
    b.append("Received ").append(Credit.rupees(received)).append(" · paid ").append(Credit.rupees(paid)).append('\n');
    b.append("Cash in ").append(Credit.rupees(cashIn)).append(" · cash out ").append(Credit.rupees(cashOut)).append('\n');
    long high = alerts.stream().filter(a -> a.severity() == Alert.Severity.HIGH).count();
    b.append(alerts.isEmpty() ? "Nothing waiting for you." : alerts.size() + (alerts.size() == 1 ? " item needs" : " items need") + " attention"
        + (high > 0 ? " (" + high + " urgent)" : "") + ".");
    return b.toString();
  }

  private static String mt(BigDecimal v) { return (v == null ? BigDecimal.ZERO : v).setScale(1, RoundingMode.HALF_UP).toPlainString() + " MT"; }
}
