package in.millos.app.tenancy;

import java.util.Optional;
import java.util.UUID;

/** The mill (tenant) the current request acts for. Set by {@link TenantResolutionFilter}, cleared after every request. */
public final class TenantContext {
  private static final ThreadLocal<UUID> CURRENT = new ThreadLocal<>();
  private TenantContext() {}
  public static void set(UUID tenantId) { CURRENT.set(tenantId); }
  public static Optional<UUID> current() { return Optional.ofNullable(CURRENT.get()); }
  public static UUID require() { return current().orElseThrow(() -> new IllegalStateException("No tenant in context")); }
  public static void clear() { CURRENT.remove(); }
}
