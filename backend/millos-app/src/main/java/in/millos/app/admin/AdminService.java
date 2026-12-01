package in.millos.app.admin;

import in.millos.app.audit.AuditService;
import in.millos.domain.admin.AdminRuleViolation;
import in.millos.domain.admin.PartyRules;
import in.millos.domain.admin.SettingsCatalog;
import in.millos.domain.admin.UserAdmin;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The owner's controls: the mill's users and their roles, the mill settings every module reads (typed, bounded, with a
 * reason for loosening a control), and the party master that cash and broker rules depend on. Every change is audited.
 */
@Service
public class AdminService {
  private final JdbcClient jdbc;
  private final AuditService audit;

  public AdminService(JdbcClient jdbc, AuditService audit) { this.jdbc = jdbc; this.audit = audit; }

  public record InviteRequest(String email, String displayName, String phone, Set<String> roles) {}
  public record SettingRequest(String value, String reason) {}
  public record PartyRequest(UUID id, String kind, String name, String phone, String pan, String gstin, String address, Boolean active) {}

  // ---------------------------------------------------------------- users

  @Transactional(readOnly = true)
  public List<Map<String, Object>> users() {
    List<Map<String, Object>> out = new ArrayList<>();
    for (Map<String, Object> u : jdbc.sql("""
        select u.id, u.display_name as "displayName", u.email, u.phone, u.active, u.idp_subject as subject, u.invited_by as "invitedBy",
               u.created_at as "createdAt", u.last_seen_at as "lastSeenAt",
               coalesce((select string_agg(r.role, ',' order by r.role) from user_role r where r.user_id = u.id), '') as roles
        from app_user u order by u.active desc, u.display_name""").query().listOfRows()) {
      Map<String, Object> m = new LinkedHashMap<>(u);
      String roles = (String) m.remove("roles");
      m.put("roles", roles.isEmpty() ? List.of() : List.of(roles.split(",")));
      String subject = (String) m.remove("subject");
      m.put("status", !Boolean.TRUE.equals(u.get("active")) ? "DISABLED" : subject.startsWith("invite:") ? "INVITED" : "ACTIVE");
      out.add(m);
    }
    return out;
  }

  /**
   * Invites someone by email. They become a user the first time they sign in with that email. The first user a mill adds
   * must include an owner, because from then on roles come from this list and not from sign-in tokens.
   */
  @Transactional
  public Map<String, Object> invite(InviteRequest r, Authentication who) {
    String email = UserAdmin.requireEmail(r.email());
    if (email == null) throw new AdminRuleViolation("Give the email the person signs in with");
    if (r.displayName() == null || r.displayName().isBlank()) throw new AdminRuleViolation("Give the person's name");
    Set<String> roles = new TreeSet<>(r.roles() == null ? Set.of() : r.roles());
    UserAdmin.requireRoles(roles);
    String phone = UserAdmin.requireMobile(r.phone());
    if (jdbc.sql("select count(*) from app_user where email = ?").param(email).query(Long.class).single() > 0) throw new AdminRuleViolation(email + " is already a user of this mill");
    boolean first = jdbc.sql("select count(*) from app_user").query(Long.class).single() == 0;
    if (first) {
      // The owner making the first invitation is added too, so the mill does not lock its owner out.
      jdbc.sql("insert into app_user(tenant_id, idp_subject, display_name, invited_by) values (current_tenant(), ?, ?, ?)").params(who.getName(), who.getName(), who.getName()).update();
      jdbc.sql("insert into user_role(tenant_id, user_id, role) select current_tenant(), id, 'OWNER' from app_user where idp_subject = ?").param(who.getName()).update();
    }
    UUID id = UUID.randomUUID();
    jdbc.sql("insert into app_user(id, tenant_id, idp_subject, email, phone, display_name, invited_by) values (?, current_tenant(), ?, ?, ?, ?, ?)")
        .params(id, "invite:" + email, email, phone, r.displayName().trim(), who.getName()).update();
    for (String role : roles) jdbc.sql("insert into user_role(tenant_id, user_id, role) values (current_tenant(), ?, ?)").params(id, role).update();
    audit.record(who.getName(), "admin.user.invite", email, null, String.join(",", roles), null);
    return Map.of("id", id, "email", email, "status", "INVITED", "roles", List.copyOf(roles));
  }

  @Transactional
  public Map<String, Object> setRoles(UUID userId, Set<String> roles, Authentication who) {
    Set<String> next = new TreeSet<>(roles == null ? Set.of() : roles);
    UserAdmin.requireRoles(next);
    Map<String, Object> u = user(userId);
    Set<String> before = new TreeSet<>(jdbc.sql("select role from user_role where user_id = ?").param(userId).query(String.class).list());
    boolean active = Boolean.TRUE.equals(u.get("active"));
    UserAdmin.requireOwnersKept(who.getName().equals(u.get("idp_subject")), active && before.contains("OWNER"), active && next.contains("OWNER"), otherActiveOwners(userId));
    jdbc.sql("delete from user_role where user_id = ?").param(userId).update();
    for (String role : next) jdbc.sql("insert into user_role(tenant_id, user_id, role) values (current_tenant(), ?, ?)").params(userId, role).update();
    audit.record(who.getName(), "admin.user.roles", (String) u.get("display_name"), String.join(",", before), String.join(",", next), null);
    return Map.of("id", userId, "roles", List.copyOf(next));
  }

  /** Switching a user off takes effect on their next request; it never deletes them (their history stays theirs). */
  @Transactional
  public Map<String, Object> setActive(UUID userId, boolean active, String reason, Authentication who) {
    Map<String, Object> u = user(userId);
    if (!active && (reason == null || reason.trim().length() < 5)) throw new AdminRuleViolation("Give the reason for switching the user off");
    boolean owner = jdbc.sql("select count(*) from user_role where user_id = ? and role = 'OWNER'").param(userId).query(Long.class).single() > 0;
    boolean wasActive = Boolean.TRUE.equals(u.get("active"));
    UserAdmin.requireOwnersKept(who.getName().equals(u.get("idp_subject")), wasActive && owner, active && owner, otherActiveOwners(userId));
    jdbc.sql("update app_user set active = ? where id = ?").params(active, userId).update();
    audit.record(who.getName(), active ? "admin.user.enable" : "admin.user.disable", (String) u.get("display_name"), String.valueOf(wasActive), String.valueOf(active),
        reason == null || reason.isBlank() ? null : reason.trim());
    return Map.of("id", userId, "active", active);
  }

  private Map<String, Object> user(UUID id) {
    return jdbc.sql("select id, display_name, active, idp_subject from app_user where id = ?").param(id).query().listOfRows().stream().findFirst()
        .orElseThrow(() -> new AdminNotFound("User " + id + " not found"));
  }

  private long otherActiveOwners(UUID userId) {
    return jdbc.sql("select count(distinct u.id) from app_user u join user_role r on r.user_id = u.id where r.role = 'OWNER' and u.active and u.id <> ?")
        .param(userId).query(Long.class).single();
  }

  // ---------------------------------------------------------------- settings

  /** Every setting with its current value (or default), limits and whether changing it needs a reason. */
  @Transactional(readOnly = true)
  public List<Map<String, Object>> settings() {
    Map<String, Map<String, Object>> stored = new HashMap<>();
    for (Map<String, Object> row : jdbc.sql("select key, value::text as v, updated_by, updated_at from tenant_setting").query().listOfRows())
      stored.put((String) row.get("key"), row);
    List<Map<String, Object>> out = new ArrayList<>();
    for (SettingsCatalog.Setting s : SettingsCatalog.all()) {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("group", s.group()); m.put("key", s.key()); m.put("label", s.label()); m.put("type", s.type().name()); m.put("sensitive", s.sensitive());
      m.put("min", s.min()); m.put("max", s.max()); m.put("choices", s.choices()); m.put("default", s.defaultValue());
      Object current = s.defaultValue();
      Map<String, Object> row = stored.get(s.group());
      if (row != null) {
        String v = jdbc.sql("select ?::jsonb ->> ?").params(row.get("v"), s.key()).query(String.class).optional().orElse(null);
        if (v != null) current = s.type() == SettingsCatalog.Type.NUMBER ? new BigDecimal(v) : s.type() == SettingsCatalog.Type.BOOLEAN ? (Object) Boolean.valueOf(v) : v;
        m.put("updatedBy", row.get("updated_by")); m.put("updatedAt", row.get("updated_at"));
      }
      m.put("value", current);
      out.add(m);
    }
    return out;
  }

  @Transactional
  public Map<String, Object> setSetting(String group, String key, SettingRequest r, Authentication who) {
    SettingsCatalog.Setting s = SettingsCatalog.find(group, key).orElseThrow(() -> new AdminNotFound("There is no setting " + group + "." + key));
    Object value = SettingsCatalog.validate(s, r.value());
    SettingsCatalog.requireReason(s, r.reason());
    String json = value instanceof String str ? "\"" + str + "\"" : value.toString();
    String before = jdbc.sql("select value ->> ? from tenant_setting where key = ?").params(key, group).query(String.class).optional().orElse(null);
    if ("purchase".equals(group)) {
      Map<String, Object> merged = new HashMap<>();
      jdbc.sql("select value ->> 'moistureStandardPct' as s, value ->> 'moistureRejectPct' as r from tenant_setting where key = 'purchase'").query().listOfRows().stream().findFirst()
          .ifPresent(row -> { if (row.get("s") != null) merged.put("moistureStandardPct", row.get("s")); if (row.get("r") != null) merged.put("moistureRejectPct", row.get("r")); });
      merged.put(key, value);
      SettingsCatalog.requireConsistent(merged);
    }
    jdbc.sql("""
        insert into tenant_setting(tenant_id, key, value, updated_by) values (current_tenant(), ?, jsonb_build_object(?::text, ?::jsonb), ?)
        on conflict (tenant_id, key) do update set value = tenant_setting.value || excluded.value, updated_by = excluded.updated_by, updated_at = now()""")
        .params(group, key, json, who.getName()).update();
    audit.record(who.getName(), "admin.setting." + group + "." + key, s.label(), before == null ? String.valueOf(s.defaultValue()) + " (default)" : before, value.toString(),
        r.reason() == null || r.reason().isBlank() ? null : r.reason().trim());
    return Map.of("group", group, "key", key, "value", value);
  }

  // ---------------------------------------------------------------- party master

  @Transactional(readOnly = true)
  public List<Map<String, Object>> parties(String kind) {
    return jdbc.sql("""
        select id, kind, name, phone, pan, gstin, address, active, created_at as "createdAt" from party
        where kind <> 'CUSTOMER' and (?::text is null or kind = ?::text) order by active desc, kind, name""").params(kind, kind).query().listOfRows();
  }

  @Transactional
  public Map<String, Object> saveParty(PartyRequest r, Authentication who) {
    PartyRules.require(r.kind(), r.name());
    String name = r.name().trim().replaceAll("\\s+", " ");
    String phone = UserAdmin.requireMobile(r.phone()), pan = PartyRules.requirePan(r.pan()), gstin = PartyRules.requireGstin(r.gstin());
    jdbc.sql("select pg_advisory_xact_lock(hashtextextended('party:' || current_tenant()::text || ? || lower(?), 0))").params(r.kind(), name).query().singleRow();
    long same = jdbc.sql("select count(*) from party where kind = ? and lower(name) = lower(?) and (?::uuid is null or id <> ?::uuid)").params(r.kind(), name, r.id(), r.id()).query(Long.class).single();
    if (same > 0) throw new AdminRuleViolation("There is already a " + r.kind().toLowerCase() + " named " + name + "; edit that one instead");
    UUID id = r.id() == null ? UUID.randomUUID() : r.id();
    if (r.id() == null) {
      jdbc.sql("insert into party(id, tenant_id, kind, name, phone, pan, gstin, address, active) values (?, current_tenant(), ?, ?, ?, ?, ?, ?, coalesce(?, true))")
          .params(id, r.kind(), name, phone, pan, gstin, r.address(), r.active()).update();
    } else if (jdbc.sql("update party set kind = ?, name = ?, phone = ?, pan = ?, gstin = ?, address = ?, active = coalesce(?, active) where id = ? and kind <> 'CUSTOMER'")
        .params(r.kind(), name, phone, pan, gstin, r.address(), r.active(), id).update() == 0) {
      throw new AdminNotFound("Party " + id + " not found");
    }
    audit.record(who.getName(), "admin.party.save", name, null, r.kind(), null);
    return Map.of("id", id, "name", name, "kind", r.kind());
  }

  public static class AdminNotFound extends RuntimeException {
    private static final long serialVersionUID = 1L;
    public AdminNotFound(String message) { super(message); }
  }
}
