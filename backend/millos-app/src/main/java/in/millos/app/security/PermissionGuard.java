package in.millos.app.security;

import in.millos.app.tenancy.TenantContext;
import in.millos.domain.access.AccessPolicy;
import in.millos.domain.access.Action;
import in.millos.domain.access.ConsentGrant;
import in.millos.domain.access.Module;
import in.millos.domain.access.Principal;
import java.time.Clock;
import java.time.Instant;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/** Used in @PreAuthorize("@perm.can('GATE','CREATE')"). Delegates to the tested domain AccessPolicy. */
@Component("perm")
public class PermissionGuard {
  private final AccessPolicy policy = AccessPolicy.defaults();
  private final Clock clock;

  public PermissionGuard(Clock clock) { this.clock = clock; }

  public boolean can(String module, String action) {
    Authentication a = SecurityContextHolder.getContext().getAuthentication();
    if (a == null || TenantContext.current().isEmpty()) return false;
    Set<String> roles = a.getAuthorities().stream().map(g -> g.getAuthority().replaceFirst("^ROLE_", "")).collect(Collectors.toSet());
    String tenant = TenantContext.require().toString();
    Principal p = new Principal(a.getName(), tenant, roles);
    if (a instanceof JwtAuthenticationToken jwt && jwt.getToken().getClaimAsInstant("millos_consent_expires") != null) {
      p = p.withConsent(new ConsentGrant(tenant, jwt.getToken().getClaimAsInstant("millos_consent_expires")));
    }
    return policy.allows(p, Module.valueOf(module), Action.valueOf(action), Instant.now(clock));
  }
}
