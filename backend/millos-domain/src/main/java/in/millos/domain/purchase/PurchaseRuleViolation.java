package in.millos.domain.purchase;

public class PurchaseRuleViolation extends RuntimeException {
  private static final long serialVersionUID = 1L;
  public PurchaseRuleViolation(String message) { super(message); }
}
