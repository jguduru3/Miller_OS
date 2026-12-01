package in.millos.domain.qc;

/** A quality rule refused the action; the message is shown as-is. */
public class QcRuleViolation extends RuntimeException {
  private static final long serialVersionUID = 1L;
  public QcRuleViolation(String message) { super(message); }
}
