package in.millos.domain.production;

/** A production rule refused the action; the message is shown to the operator as-is. */
public class ProductionRuleViolation extends RuntimeException {
  private static final long serialVersionUID = 1L;
  public ProductionRuleViolation(String message) { super(message); }
}
