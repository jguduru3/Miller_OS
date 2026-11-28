package in.millos.domain.gate;

import java.util.EnumSet;
import java.util.Set;

/** Someone acting at one or more desks. The owner may act at every desk. */
public record Actor(String name, Set<Desk> desks) {
  public static Actor owner(String name) { return new Actor(name, EnumSet.allOf(Desk.class)); }
  public boolean worksAt(Desk d) { return desks.contains(d); }
}
