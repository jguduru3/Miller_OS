package in.millos.domain.access;

import java.time.Instant;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Role + permission model. A role grants actions per module; a principal holds several roles.
 * Platform support gets read-only access only under an unexpired consent grant for that tenant.
 */
public final class AccessPolicy {
  private final Map<String, Map<Module, Set<Action>>> roles = new HashMap<>();

  public static AccessPolicy defaults() {
    AccessPolicy p = new AccessPolicy();
    Set<Action> all = EnumSet.allOf(Action.class);
    Set<Action> read = EnumSet.of(Action.VIEW, Action.EXPORT);
    Set<Action> work = EnumSet.of(Action.VIEW, Action.CREATE, Action.EDIT, Action.EXPORT);
    for (Module m : Module.values()) if (m != Module.PLATFORM) p.grant("OWNER", m, all);
    for (Module m : EnumSet.of(Module.GATE, Module.PURCHASE, Module.INVENTORY, Module.PRODUCTION, Module.QC, Module.SALES, Module.CMR,
        Module.MAINTENANCE, Module.ENERGY, Module.LABOUR, Module.REPORTS)) p.grant("MILL_MANAGER", m, all);
    p.grant("MILL_MANAGER", Module.ACCOUNTS, read);
    p.grant("PURCHASE_MANAGER", Module.PURCHASE, all); p.grant("PURCHASE_MANAGER", Module.GATE, read); p.grant("PURCHASE_MANAGER", Module.REPORTS, read);
    p.grant("PRODUCTION_MANAGER", Module.PRODUCTION, all); p.grant("PRODUCTION_MANAGER", Module.INVENTORY, work); p.grant("PRODUCTION_MANAGER", Module.QC, read);
    p.grant("QC_MANAGER", Module.QC, all); p.grant("QC_MANAGER", Module.PRODUCTION, read); p.grant("QC_MANAGER", Module.GATE, EnumSet.of(Action.VIEW));
    p.grant("STORE_MANAGER", Module.INVENTORY, all); p.grant("STORE_MANAGER", Module.GATE, read); p.grant("STORE_MANAGER", Module.LABOUR, work);
    p.grant("WEIGHBRIDGE_OPERATOR", Module.GATE, EnumSet.of(Action.VIEW, Action.CREATE));
    p.grant("GATE_WATCHMAN", Module.GATE, EnumSet.of(Action.VIEW, Action.CREATE));
    p.grant("ACCOUNTANT", Module.ACCOUNTS, work); p.grant("ACCOUNTANT", Module.PURCHASE, read); p.grant("ACCOUNTANT", Module.SALES, read); p.grant("ACCOUNTANT", Module.REPORTS, read); p.grant("ACCOUNTANT", Module.LABOUR, work);
    p.grant("CA", Module.ACCOUNTS, read); p.grant("CA", Module.REPORTS, read); p.grant("CA", Module.AUDIT, read);
    p.grant("MAINTENANCE", Module.MAINTENANCE, work); p.grant("MAINTENANCE", Module.ENERGY, work);
    p.grant("SALES", Module.SALES, work); p.grant("SALES", Module.INVENTORY, read);
    p.grant("PLATFORM_ADMIN", Module.PLATFORM, all);
    return p;
  }

  public AccessPolicy grant(String role, Module m, Set<Action> actions) {
    roles.computeIfAbsent(role, r -> new EnumMap<>(Module.class)).computeIfAbsent(m, x -> EnumSet.noneOf(Action.class)).addAll(actions);
    return this;
  }

  public boolean allows(Principal p, Module m, Action a, Instant now) {
    for (String role : p.roles()) {
      if ("PLATFORM_SUPPORT".equals(role)) {
        ConsentGrant g = p.consent();
        if (g != null && g.tenantId().equals(p.tenantId()) && now.isBefore(g.expiresAt()) && m != Module.PLATFORM && a == Action.VIEW) return true;
        continue;
      }
      Set<Action> granted = roles.getOrDefault(role, Map.of()).get(m);
      if (granted != null && granted.contains(a)) return true;
    }
    return false;
  }
}
