package in.millos.domain.sales;

/** A sales or dispatch rule refused the action; the message is shown as-is. */
public class SalesRuleViolation extends RuntimeException {
  private static final long serialVersionUID = 1L;
  public SalesRuleViolation(String message) { super(message); }
}
