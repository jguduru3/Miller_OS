package in.millos.domain.cmr;

/** A CMR rule refused the action; the message is shown as-is. */
public class CmrRuleViolation extends RuntimeException {
  private static final long serialVersionUID = 1L;
  public CmrRuleViolation(String message) { super(message); }
}
