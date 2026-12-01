package in.millos.domain.accounts;

/** An accounts rule refused the action; the message is shown as-is. */
public class AccountsRuleViolation extends RuntimeException {
  private static final long serialVersionUID = 1L;
  public AccountsRuleViolation(String message) { super(message); }
}
