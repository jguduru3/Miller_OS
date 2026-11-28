package in.millos.app.tenancy;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * A suspended or closed mill keeps valid sign-in tokens until they expire; this stops them at the API.
 * Runs inside {@link TenantResolutionFilter}. Status is cached briefly so the gate path does not pay a query per call.
 */
public class TenantStatusFilter extends OncePerRequestFilter {
  static final Set<String> BLOCKED = Set.of("SUSPENDED", "CLOSED");
  private static final long TTL_NANOS = Duration.ofSeconds(30).toNanos();
  private record Cached(String status, long at) {}

  private final JdbcClient platform;
  private final Map<UUID, Cached> cache = new ConcurrentHashMap<>();

  public TenantStatusFilter(JdbcClient platform) { this.platform = platform; }

  @Override
  protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
    var tenant = TenantContext.current();
    if (tenant.isPresent() && BLOCKED.contains(status(tenant.get()))) {
      res.setStatus(HttpServletResponse.SC_FORBIDDEN);
      res.setContentType("application/problem+json");
      res.getWriter().write("{\"status\":403,\"title\":\"Mill not active\",\"detail\":\"This mill's account is suspended or closed. Contact MillOS support.\"}");
      return;
    }
    chain.doFilter(req, res);
  }

  private String status(UUID tenant) {
    long now = System.nanoTime();
    Cached c = cache.get(tenant);
    if (c == null || now - c.at() > TTL_NANOS) {
      String s = platform.sql("select status from tenant where id = ?").param(tenant).query(String.class).optional().orElse("CLOSED");
      c = new Cached(s, now);
      cache.put(tenant, c);
    }
    return c.status();
  }
}
