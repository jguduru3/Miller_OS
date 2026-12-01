package in.millos.app.security;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Where a signed-in person's roles come from. Once a mill keeps its own users, their roles are read here on every request,
 * so switching someone off or changing their role works at once instead of when their token expires. An invited user
 * (waiting as 'invite:<email>') is linked to their sign-in the first time they arrive with that email. A mill that has
 * not set up users yet keeps the roles in the sign-in token, as before.
 */
@Component
public class UserDirectory {
  public enum Source { DIRECTORY, TOKEN, DISABLED, NOT_A_USER }
  public record Resolution(List<String> roles, Source source) {}

  private final JdbcClient platform;
  public UserDirectory(@Qualifier("platformJdbc") JdbcClient platform) { this.platform = platform; }

  /**
   * The platform team's role comes from the identity provider and is never on a mill's user list (it cannot be assigned
   * in a mill), so it is kept from the token in every case; without this the platform team would lose its console as soon
   * as the mill it signs in through keeps a user list.
   */
  public Resolution resolve(UUID tenant, String subject, String email, List<String> tokenRoles) {
    boolean platformAdmin = tokenRoles != null && tokenRoles.contains("PLATFORM_ADMIN");
    Resolution r = resolveInMill(tenant, subject, email, tokenRoles);
    if (!platformAdmin || r.roles().contains("PLATFORM_ADMIN")) return r;
    List<String> roles = new java.util.ArrayList<>(r.roles());
    roles.add("PLATFORM_ADMIN");
    return new Resolution(List.copyOf(roles), r.source() == Source.DIRECTORY ? Source.DIRECTORY : Source.TOKEN);
  }

  private Resolution resolveInMill(UUID tenant, String subject, String email, List<String> tokenRoles) {
    if (tenant == null || subject == null) return new Resolution(List.of(), Source.NOT_A_USER);
    Optional<Map<String, Object>> user = platform.sql("select id, active from app_user where tenant_id = ? and idp_subject = ?").params(tenant, subject).query().listOfRows().stream().findFirst();
    if (user.isEmpty() && email != null && !email.isBlank()) {
      int linked = platform.sql("update app_user set idp_subject = ? where tenant_id = ? and idp_subject = ?").params(subject, tenant, "invite:" + email.trim().toLowerCase()).update();
      if (linked > 0) user = platform.sql("select id, active from app_user where tenant_id = ? and idp_subject = ?").params(tenant, subject).query().listOfRows().stream().findFirst();
    }
    if (user.isEmpty()) {
      boolean millKeepsUsers = platform.sql("select count(*) from app_user where tenant_id = ?").param(tenant).query(Long.class).single() > 0;
      return millKeepsUsers ? new Resolution(List.of(), Source.NOT_A_USER) : new Resolution(tokenRoles == null ? List.of() : List.copyOf(tokenRoles), Source.TOKEN);
    }
    UUID id = (UUID) user.get().get("id");
    if (!Boolean.TRUE.equals(user.get().get("active"))) return new Resolution(List.of(), Source.DISABLED);
    platform.sql("update app_user set last_seen_at = now() where id = ? and (last_seen_at is null or last_seen_at < now() - interval '5 minutes')").param(id).update();
    List<String> roles = platform.sql("select role from user_role where user_id = ? order by role").param(id).query(String.class).list();
    return new Resolution(roles, Source.DIRECTORY);
  }
}
