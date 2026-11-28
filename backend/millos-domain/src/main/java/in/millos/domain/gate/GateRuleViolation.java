package in.millos.domain.gate;

public class GateRuleViolation extends RuntimeException {
  private static final long serialVersionUID = 1L;
  public GateRuleViolation(String message) { super(message); }
}
