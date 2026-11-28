package in.millos.domain.access;

import java.util.Set;

public record Principal(String userId, String tenantId, Set<String> roles, ConsentGrant consent) {
  public Principal(String userId, String tenantId, Set<String> roles) { this(userId, tenantId, roles, null); }
  public Principal withConsent(ConsentGrant g) { return new Principal(userId, tenantId, roles, g); }
}
