package in.millos.app.platform;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Platform operator API (PLATFORM_ADMIN only, enforced in SecurityConfig). Uses the platform role that may cross tenants. */
@RestController
@RequestMapping("/platform/tenants")
public class PlatformTenantController {
  private final JdbcClient db;

  public PlatformTenantController(@Qualifier("platformJdbc") JdbcClient db) { this.db = db; }

  public record OnboardRequest(@NotBlank @Pattern(regexp = "^[A-Z0-9]{3,12}$") String code, @NotBlank String name,
                               @Pattern(regexp = "^[0-9]{2}[A-Z0-9]{13}$") String gstin, @NotBlank String stateCode,
                               @Pattern(regexp = "START|CONTROL|ENTERPRISE") String plan, @NotBlank String plantName,
                               @NotBlank String adminSubject, @NotBlank String adminName) {}

  @PostMapping @ResponseStatus(HttpStatus.CREATED)
  @Transactional(transactionManager = "platformTransactionManager")
  public Map<String, Object> onboard(@Valid @RequestBody OnboardRequest r, Authentication who) {
    UUID tenant = db.sql("insert into tenant(code, name, gstin, state_code, status, plan_code) values (?,?,?,?, 'TRIAL', ?) returning id")
        .params(r.code(), r.name(), r.gstin(), r.stateCode(), r.plan()).query(UUID.class).single();
    db.sql("insert into plant(tenant_id, code, name) values (?, 'U1', ?)").params(tenant, r.plantName()).update();
    UUID user = db.sql("insert into app_user(tenant_id, idp_subject, display_name) values (?,?,?) returning id").params(tenant, r.adminSubject(), r.adminName()).query(UUID.class).single();
    db.sql("insert into user_role(tenant_id, user_id, role) values (?, ?, 'OWNER')").params(tenant, user).update();
    db.sql("insert into subscription(tenant_id, plan_code, starts_on, ends_on, amount_inr, status) select ?, code, ?, ?, 0, 'TRIAL' from plan where code = ?")
        .params(tenant, LocalDate.now(), LocalDate.now().plusDays(14), r.plan()).update();
    return Map.of("tenantId", tenant, "status", "TRIAL", "onboardedBy", who.getName());
  }

  public record ChangeRequest(@Pattern(regexp = "START|CONTROL|ENTERPRISE") String plan, @Pattern(regexp = "ACTIVE|PAST_DUE|SUSPENDED|CLOSED") String status) {}

  @PatchMapping("/{id}") @Transactional(transactionManager = "platformTransactionManager")
  public Map<String, Object> change(@PathVariable UUID id, @Valid @RequestBody ChangeRequest r) {
    int n = db.sql("update tenant set plan_code = coalesce(?, plan_code), status = coalesce(?, status) where id = ?").params(r.plan(), r.status(), id).update();
    if (n == 0) throw new IllegalArgumentException("No tenant " + id);
    return db.sql("select id, code, name, plan_code, status from tenant where id = ?").param(id).query().singleRow();
  }

  @GetMapping @Transactional(transactionManager = "platformTransactionManager", readOnly = true)
  public List<Map<String, Object>> list() {
    return db.sql("""
        select t.id, t.code, t.name, t.plan_code, t.status, (select count(*) from plant p where p.tenant_id = t.id) plants,
               (select count(*) from app_user u where u.tenant_id = t.id and u.active) users from tenant t order by t.created_at""").query().listOfRows();
  }
}
