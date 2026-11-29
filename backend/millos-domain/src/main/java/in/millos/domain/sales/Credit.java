package in.millos.domain.sales;

import java.math.BigDecimal;

/**
 * Credit check on confirming an order. A customer without a limit is a cash customer: any amount still owed holds the
 * order. Over the limit, the owner or mill manager (not the person who took the order) approves with a reason.
 */
public final class Credit {
  private Credit() {}

  /** Whole rupees with Indian grouping: 1239000 -> "₹12,39,000". */
  public static String rupees(BigDecimal amount) {
    String digits = amount.setScale(0, java.math.RoundingMode.HALF_UP).abs().toPlainString();
    StringBuilder out = new StringBuilder();
    int n = digits.length();
    if (n <= 3) out.append(digits);
    else {
      String head = digits.substring(0, n - 3);
      for (int i = 0; i < head.length(); i++) {
        if (i > 0 && (head.length() - i) % 2 == 0) out.append(',');
        out.append(head.charAt(i));
      }
      out.append(',').append(digits.substring(n - 3));
    }
    return (amount.signum() < 0 ? "-₹" : "₹") + out;
  }

  public record Check(boolean withinLimit, BigDecimal exposure, BigDecimal limit) {}

  public static Check check(BigDecimal limit, BigDecimal outstanding, BigDecimal orderValue) {
    BigDecimal exposure = (outstanding == null ? BigDecimal.ZERO : outstanding).add(orderValue);
    boolean ok = limit == null ? (outstanding == null || outstanding.signum() <= 0) : exposure.compareTo(limit) <= 0;
    return new Check(ok, exposure, limit);
  }

  public static void requireOverride(boolean approver, String orderedBy, String approvedBy, String reason) {
    if (!approver) throw new SalesRuleViolation("The order is over the customer's credit limit; the owner or mill manager must approve it");
    if (approvedBy != null && approvedBy.equals(orderedBy)) throw new SalesRuleViolation("The person who took the order cannot also approve the credit");
    if (reason == null || reason.trim().length() < 10) throw new SalesRuleViolation("Give the reason for allowing credit above the limit (at least 10 characters)");
  }
}
