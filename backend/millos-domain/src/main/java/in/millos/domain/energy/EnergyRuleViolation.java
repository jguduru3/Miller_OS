package in.millos.domain.energy;

/** An energy rule refused the action; the message is shown as-is. */
public class EnergyRuleViolation extends RuntimeException {
  private static final long serialVersionUID = 1L;
  public EnergyRuleViolation(String message) { super(message); }
}
