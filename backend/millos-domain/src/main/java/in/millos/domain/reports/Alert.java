package in.millos.domain.reports;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;

/**
 * Something the owner should act on. The code says what it is (the screen words it); count, amount (₹) and quantity (MT) size it; page is
 * where it is dealt with. Severity comes from how far past a limit it is, by the rules below, so it is the same everywhere.
 */
public record Alert(String code, Severity severity, long count, BigDecimal amount, BigDecimal quantityMt, String page) {
  /** An alert about money (amount in ₹) or about a count of things. */
  public Alert(String code, Severity severity, long count, BigDecimal amount, String page) { this(code, severity, count, amount, null, page); }
  public enum Severity { HIGH, MEDIUM, LOW }

  /** Money due: over 90 days high, 61–90 medium. */
  public static Severity receivable(long days) { return days > 90 ? Severity.HIGH : days > 60 ? Severity.MEDIUM : Severity.LOW; }

  /** Waiting for a decision: a day or more is high, otherwise medium. */
  public static Severity waiting(double oldestHours) { return oldestHours >= 24 ? Severity.HIGH : Severity.MEDIUM; }

  /** Highest severity first, then the largest amount, then the most items. */
  public static List<Alert> ordered(List<Alert> alerts) {
    return alerts.stream().filter(a -> a.count() > 0)
        .sorted(Comparator.comparing(Alert::severity)
            .thenComparing((Alert a) -> a.amount() == null ? BigDecimal.ZERO : a.amount(), Comparator.reverseOrder())
            .thenComparing(Alert::count, Comparator.reverseOrder()))
        .toList();
  }
}
