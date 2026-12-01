package in.millos.domain.stock;

/** A stock rule refused the action; the message is shown as-is. */
public class StockRuleViolation extends RuntimeException {
  private static final long serialVersionUID = 1L;
  public StockRuleViolation(String message) { super(message); }
}
