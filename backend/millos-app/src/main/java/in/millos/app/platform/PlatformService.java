package in.millos.app.platform;

import in.millos.domain.admin.AdminRuleViolation;
import in.millos.domain.admin.PartyRules;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The platform team's console: the mills on MillOS with their use, onboarding a mill (its owner invited by email and
 * linked at first sign-in, a 14-day trial, optionally demo data), and changing a mill's plan or status.
 */
@Service
public class PlatformService {
  public static final List<String> PLANS = List.of("START", "CONTROL", "ENTERPRISE");
  static final java.time.ZoneId INDIA = java.time.ZoneId.of("Asia/Kolkata");
  public static final List<String> STATUSES = List.of("TRIAL", "ACTIVE", "PAST_DUE", "SUSPENDED", "CLOSED");
  private final JdbcClient db;

  public PlatformService(@Qualifier("platformJdbc") JdbcClient db) { this.db = db; }

  public record OnboardRequest(String code, String name, String gstin, String stateCode, String plan, String plantName,
                               String ownerName, String ownerEmail, Boolean demo) {}
  public record ChangeRequest(String plan, String status) {}

  @Transactional(transactionManager = "platformTransactionManager", readOnly = true)
  public List<Map<String, Object>> mills() {
    return db.sql("""
        select t.id, t.code, t.name, t.gstin, t.state_code, t.plan_code, t.status, t.demo, t.created_at,
               (select count(*) from plant p where p.tenant_id = t.id) as plants,
               (select count(*) from app_user u where u.tenant_id = t.id and u.active) as users,
               (select min(u.email) from app_user u join user_role r on r.user_id = u.id where u.tenant_id = t.id and r.role = 'OWNER') as owner_email,
               (select bool_or(u.idp_subject not like 'invite:%') from app_user u join user_role r on r.user_id = u.id where u.tenant_id = t.id and r.role = 'OWNER') as owner_signed_in,
               (select max(a.created_at) from audit_log a where a.tenant_id = t.id) as last_activity,
               (select count(*) from gate_token g where g.tenant_id = t.id and g.opened_at > now() - interval '30 days') as gate_entries_30d,
               (select count(*) from dispatch d where d.tenant_id = t.id and d.invoice_date > current_date - 30) as invoices_30d,
               (select max(s.ends_on) from subscription s where s.tenant_id = t.id and s.status = 'TRIAL') as trial_ends
        from tenant t order by t.created_at desc""").query().listOfRows();
  }

  @Transactional(transactionManager = "platformTransactionManager")
  public Map<String, Object> onboard(OnboardRequest r, String by) {
    String code = r.code() == null ? "" : r.code().trim().toUpperCase(Locale.ROOT);
    if (!code.matches("[A-Z0-9]{3,12}")) throw new AdminRuleViolation("Mill code: 3 to 12 letters or digits, for example VEERRM");
    if (r.name() == null || r.name().isBlank()) throw new AdminRuleViolation("Give the mill's name");
    String gstin = PartyRules.requireGstin(r.gstin());
    String state = r.stateCode() != null && !r.stateCode().isBlank() ? r.stateCode().trim() : gstin == null ? null : gstin.substring(0, 2);
    if (state == null || !state.matches("\\d{2}")) throw new AdminRuleViolation("Give the two-digit GST state code (for example 36 for Telangana)");
    if (gstin != null && !gstin.startsWith(state)) throw new AdminRuleViolation("The GSTIN belongs to state " + gstin.substring(0, 2) + ", not " + state);
    String plan = r.plan() == null ? "START" : r.plan().trim().toUpperCase(Locale.ROOT);
    if (!PLANS.contains(plan)) throw new AdminRuleViolation("Plan is START, CONTROL or ENTERPRISE");
    String email = r.ownerEmail() == null ? "" : r.ownerEmail().trim().toLowerCase(Locale.ROOT);
    if (!email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) throw new AdminRuleViolation("Give the owner's email; they sign in with it");
    if (r.ownerName() == null || r.ownerName().isBlank()) throw new AdminRuleViolation("Give the owner's name");
    if (db.sql("select count(*) from tenant where code = ?").param(code).query(Long.class).single() > 0) throw new AdminRuleViolation("Mill code " + code + " is taken");
    UUID tenant = db.sql("insert into tenant(code, name, gstin, state_code, status, plan_code) values (?, ?, ?, ?, 'TRIAL', ?) returning id")
        .params(code, r.name().trim(), gstin, state, plan).query(UUID.class).single();
    db.sql("insert into plant(tenant_id, code, name) values (?, 'U1', ?)").params(tenant, r.plantName() == null || r.plantName().isBlank() ? "Unit 1" : r.plantName().trim()).update();
    UUID owner = db.sql("insert into app_user(tenant_id, idp_subject, email, display_name, invited_by) values (?, ?, ?, ?, ?) returning id")
        .params(tenant, "invite:" + email, email, r.ownerName().trim(), by).query(UUID.class).single();
    db.sql("insert into user_role(tenant_id, user_id, role) values (?, ?, 'OWNER')").params(tenant, owner).update();
    db.sql("insert into subscription(tenant_id, plan_code, starts_on, ends_on, amount_inr, status) select ?, code, ?, ?, 0, 'TRIAL' from plan where code = ?")
        .params(tenant, LocalDate.now(INDIA), LocalDate.now(INDIA).plusDays(14), plan).update();
    if (Boolean.TRUE.equals(r.demo())) db.sql("select seed_demo_mill(?, ?)").params(tenant, by).query().listOfRows();
    return Map.of("tenantId", tenant, "code", code, "status", "TRIAL", "trialEnds", LocalDate.now(INDIA).plusDays(14).toString(), "demo", Boolean.TRUE.equals(r.demo()));
  }

  @Transactional(transactionManager = "platformTransactionManager")
  public Map<String, Object> change(UUID id, ChangeRequest r) {
    String plan = r.plan() == null ? null : r.plan().toUpperCase(Locale.ROOT), status = r.status() == null ? null : r.status().toUpperCase(Locale.ROOT);
    if (plan != null && !PLANS.contains(plan)) throw new AdminRuleViolation("Plan is START, CONTROL or ENTERPRISE");
    if (status != null && !STATUSES.contains(status)) throw new AdminRuleViolation("Status is TRIAL, ACTIVE, PAST_DUE, SUSPENDED or CLOSED");
    int n = db.sql("update tenant set plan_code = coalesce(?, plan_code), status = coalesce(?, status) where id = ?").params(plan, status, id).update();
    if (n == 0) throw new IllegalArgumentException("No mill " + id);
    return db.sql("select id, code, name, plan_code, status from tenant where id = ?").param(id).query().singleRow();
  }
}
