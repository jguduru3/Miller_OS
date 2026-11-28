package in.millos.app.me;

import in.millos.app.tenancy.TenantContext;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Who am I, which mill, which roles, which plants: drives the frontend shell and navigation. */
@RestController
@RequestMapping("/api/v1/me")
public class MeController {
  private final JdbcClient jdbc;
  public MeController(JdbcClient jdbc) { this.jdbc = jdbc; }

  public record Plant(UUID id, String code, String name) {}
  public record Me(String user, List<String> roles, UUID tenantId, String tenantCode, String tenantName, String plan, List<Plant> plants) {}

  @GetMapping @Transactional(readOnly = true)
  public Me me(Authentication who) {
    UUID tenant = TenantContext.require();
    Map<String, Object> t = jdbc.sql("select code, name, plan_code from tenant where id = ?").param(tenant).query().singleRow();
    List<Plant> plants = jdbc.sql("select id, code, name from plant order by code").query((rs, n) -> new Plant(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3))).list();
    List<String> roles = who.getAuthorities().stream().map(a -> a.getAuthority().replaceFirst("^ROLE_", "")).sorted().toList();
    return new Me(who.getName(), roles, tenant, (String) t.get("code"), (String) t.get("name"), (String) t.get("plan_code"), plants);
  }
}
