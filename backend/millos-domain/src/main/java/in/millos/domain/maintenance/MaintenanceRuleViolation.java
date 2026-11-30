package in.millos.domain.maintenance;

/** A maintenance rule refused the action; the message is shown as-is. */
public class MaintenanceRuleViolation extends RuntimeException {
  private static final long serialVersionUID = 1L;
  public MaintenanceRuleViolation(String message) { super(message); }
}
