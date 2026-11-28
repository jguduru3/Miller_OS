package in.millos.edge;

/** What the weighbridge desk polls from the edge gateway. */
public record WeightState(Long kg, boolean stable, boolean connected) {
  public String toJson() { return "{\"kg\":" + (kg == null ? "null" : kg) + ",\"stable\":" + stable + ",\"connected\":" + connected + "}"; }
}
