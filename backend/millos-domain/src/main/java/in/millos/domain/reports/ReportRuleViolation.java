package in.millos.domain.reports;

/** A report request that cannot be answered as asked; the message is shown as-is. */
public class ReportRuleViolation extends RuntimeException {
  private static final long serialVersionUID = 1L;
  public ReportRuleViolation(String message) { super(message); }
}
