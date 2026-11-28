package in.millos.app.tenancy;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Takes the tenant only from the verified identity token (claim millos_tenant, set by the Identity Platform
 * blocking function at sign-in). Never from a header or URL, so a user cannot ask for another mill's data.
 */
public class TenantResolutionFilter extends OncePerRequestFilter {
  public static final String TENANT_CLAIM = "millos_tenant";

  @Override
  protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
    try {
      if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken jwt) {
        String t = jwt.getToken().getClaimAsString(TENANT_CLAIM);
        if (t != null && !t.isBlank()) TenantContext.set(UUID.fromString(t));
      }
      chain.doFilter(req, res);
    } finally {
      TenantContext.clear();
    }
  }
}
