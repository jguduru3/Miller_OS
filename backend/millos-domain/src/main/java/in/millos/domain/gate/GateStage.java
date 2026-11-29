package in.millos.domain.gate;

public enum GateStage {
  GATE_ENTRY(Desk.GATE), QUALITY(Desk.QUALITY), GROSS_WEIGHT(Desk.WEIGHBRIDGE), UNLOADING(Desk.YARD),
  TARE_WEIGHT(Desk.WEIGHBRIDGE), BILLING(Desk.OFFICE), GATE_PASS(Desk.GATE), EXITED(null), REJECTED(null), CANCELLED(null);
  private final Desk desk;
  GateStage(Desk desk) { this.desk = desk; }
  public Desk desk() { return desk; }
  public boolean terminal() { return desk == null; }
}
