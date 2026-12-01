package in.millos.domain.labour;

/** A labour rule refused the action; the message is shown as-is. */
public class LabourRuleViolation extends RuntimeException {
  private static final long serialVersionUID = 1L;
  public LabourRuleViolation(String message) { super(message); }
}
