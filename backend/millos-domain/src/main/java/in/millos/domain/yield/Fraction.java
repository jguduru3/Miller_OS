package in.millos.domain.yield;

public enum Fraction {
  HEAD_RICE(true), BROKEN(true), REJECTION(true), BRAN(false), HUSK(false), MOISTURE_LOSS(false), OTHER(false);
  private final boolean rice;
  Fraction(boolean rice) { this.rice = rice; }
  public boolean isRice() { return rice; }
}
