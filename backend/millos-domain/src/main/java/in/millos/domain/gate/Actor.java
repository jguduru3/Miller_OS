package in.millos.domain.gate;

import java.util.EnumSet;
import java.util.Set;

/**
 * Someone acting at one or more desks. The owner and mill manager may act at every desk and are approvers:
 * they sign off manual weights and cancellations made by someone else (maker-checker).
 */
public record Actor(String name, Set<Desk> desks, boolean approver) {
  public Actor(String name, Set<Desk> desks) { this(name, desks, false); }
  public static Actor owner(String name) { return new Actor(name, EnumSet.allOf(Desk.class), true); }
  public boolean worksAt(Desk d) { return desks.contains(d); }
}
