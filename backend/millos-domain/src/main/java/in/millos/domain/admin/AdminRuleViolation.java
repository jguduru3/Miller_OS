package in.millos.domain.admin;

/** A user, settings or party-master rule refused the change; the message is shown as-is. */
public class AdminRuleViolation extends RuntimeException {
  private static final long serialVersionUID = 1L;
  public AdminRuleViolation(String message) { super(message); }
}
