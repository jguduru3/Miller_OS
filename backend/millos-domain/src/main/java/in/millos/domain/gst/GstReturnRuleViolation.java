package in.millos.domain.gst;

/** A GST return rule refused the action; the message is shown as-is. */
public class GstReturnRuleViolation extends RuntimeException {
  private static final long serialVersionUID = 1L;
  public GstReturnRuleViolation(String message) { super(message); }
}
