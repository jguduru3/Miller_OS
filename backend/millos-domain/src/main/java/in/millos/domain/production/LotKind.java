package in.millos.domain.production;

/** Production steps of a rice mill. The prefix starts the lot number (MILL-U1-0007). */
public enum LotKind {
  PARBOIL("PARB"), MILLING("MILL"), SORTEX("SRTX"), PACKING("PACK");
  private final String prefix;
  LotKind(String prefix) { this.prefix = prefix; }
  public String prefix() { return prefix; }
}
