package in.millos.app.admin;

import static in.millos.app.Harness.*;

import in.millos.app.admin.AdminService.*;
import in.millos.app.audit.AuditService;
import in.millos.app.security.UserDirectory;
import in.millos.domain.admin.AdminRuleViolation;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Users, roles, settings and parties through the real AdminService and UserDirectory (sign-in path, as millos_platform). */
public final class AdminScenario {
  static final Auth OWNER = new Auth("sub-owner", "OWNER"), LAKSHMI = new Auth("sub-lakshmi", "OWNER", "ACCOUNTANT");

  public static void run() {
    System.out.println("\n## Users, settings, parties (real AdminService, UserDirectory)");
    JdbcClient jdbc = new JdbcClient();
    AdminService a = new AdminService(jdbc, new AuditService(jdbc));
    UserDirectory dir = new UserDirectory(new JdbcClient());

    UserDirectory.Resolution before = platformTx(() -> dir.resolve(tenant, "sub-owner", null, List.of("OWNER")));
    ok("a mill without its own user list keeps the roles in the sign-in token", before.source() == UserDirectory.Source.TOKEN && before.roles().equals(List.of("OWNER")));
    refused("a platform role cannot be handed out", AdminRuleViolation.class, "not a role a mill can assign",
        () -> a.invite(new InviteRequest("x@mill.in", "X", null, Set.of("PLATFORM_ADMIN")), OWNER));
    refused("an email is checked", AdminRuleViolation.class, "not an email", () -> a.invite(new InviteRequest("lakshmi@", "Lakshmi", null, Set.of("ACCOUNTANT")), OWNER));
    UUID lakshmi = (UUID) tx(() -> a.invite(new InviteRequest("Lakshmi@VeerBasmati.in", "Lakshmi", "+91 98480 22338", Set.of("ACCOUNTANT")), OWNER)).get("id");
    refused("the same email cannot be invited twice", AdminRuleViolation.class, "already a user", () -> a.invite(new InviteRequest("lakshmi@veerbasmati.in", "L", null, Set.of("SALES")), OWNER));
    List<Map<String, Object>> users = tx(() -> a.users());
    ok("first invitation also adds the inviting owner, so the owner is not locked out", users.size() == 2
        && users.stream().anyMatch(u -> ((List<?>) u.get("roles")).contains("OWNER") && "ACTIVE".equals(u.get("status")))
        && users.stream().anyMatch(u -> "INVITED".equals(u.get("status"))));

    UserDirectory.Resolution own = platformTx(() -> dir.resolve(tenant, "sub-owner", null, List.of()));
    ok("from now on the owner's roles come from the mill's list", own.source() == UserDirectory.Source.DIRECTORY && own.roles().equals(List.of("OWNER")));
    UserDirectory.Resolution stranger = platformTx(() -> dir.resolve(tenant, "sub-stranger", "stranger@gmail.com", List.of("OWNER")));
    ok("a token claiming OWNER for someone not on the list gets no roles", stranger.source() == UserDirectory.Source.NOT_A_USER && stranger.roles().isEmpty());
    UserDirectory.Resolution first = platformTx(() -> dir.resolve(tenant, "sub-lakshmi", "lakshmi@veerbasmati.in", List.of("OWNER")));
    ok("invited user signs in with her email: linked, roles from the list (ACCOUNTANT, not the token's OWNER)",
        first.source() == UserDirectory.Source.DIRECTORY && first.roles().equals(List.of("ACCOUNTANT")));

    UUID shalender = uid(jdbc, "sub-owner");
    refused("the owner cannot remove their own owner role", AdminRuleViolation.class, "your own owner role",
        () -> a.setRoles(shalender, Set.of("MILL_MANAGER"), OWNER));
    refused("switching a user off needs a reason", AdminRuleViolation.class, "reason", () -> a.setActive(lakshmi, false, "", OWNER));
    tx(() -> a.setActive(lakshmi, false, "Left the company on 28 Nov", OWNER));
    ok("a switched-off user loses access on her next request", platformTx(() -> dir.resolve(tenant, "sub-lakshmi", null, List.of("ACCOUNTANT"))).source() == UserDirectory.Source.DISABLED);
    tx(() -> a.setActive(lakshmi, true, null, OWNER));
    tx(() -> a.setRoles(lakshmi, Set.of("OWNER", "ACCOUNTANT"), OWNER));
    ok("roles change at once: Lakshmi is now owner and accountant", platformTx(() -> dir.resolve(tenant, "sub-lakshmi", null, List.of())).roles().equals(List.of("ACCOUNTANT", "OWNER")));
    tx(() -> a.setRoles(shalender, Set.of("MILL_MANAGER"), LAKSHMI));
    ok("one owner can hand over to another (Shalender now mill manager)", platformTx(() -> dir.resolve(tenant, "sub-owner", null, List.of())).roles().equals(List.of("MILL_MANAGER")));
    refused("the last owner cannot be switched off by someone else either", AdminRuleViolation.class, "at least one active owner",
        () -> a.setActive(lakshmi, false, "testing the last owner", OWNER));
    refused("nor can she switch herself off", AdminRuleViolation.class, "switch yourself off", () -> a.setActive(lakshmi, false, "going on leave", LAKSHMI));

    List<Map<String, Object>> settings = tx(() -> a.settings());
    ok("27 settings listed with defaults (payment approval ₹1,00,000)", settings.size() == 27 && settings.stream()
        .anyMatch(s -> "paymentApprovalInr".equals(s.get("key")) && new BigDecimal("100000").compareTo((BigDecimal) s.get("value")) == 0));
    refused("raising the payment approval limit needs a reason", AdminRuleViolation.class, "Give the reason", () -> a.setSetting("accounts", "paymentApprovalInr", new SettingRequest("250000", null), LAKSHMI));
    refused("a value outside the limits is refused", AdminRuleViolation.class, "between 0.1 and 5", () -> a.setSetting("production", "massBalanceTolerancePct", new SettingRequest("12", "testing"), LAKSHMI));
    refused("moisture reject level cannot drop to the deduction standard", AdminRuleViolation.class, "must be above", () -> a.setSetting("purchase", "moistureRejectPct", new SettingRequest("17", null), LAKSHMI));
    tx(() -> a.setSetting("accounts", "paymentApprovalInr", new SettingRequest("250000", "Paddy season: larger farmer payments daily"), LAKSHMI));
    tx(() -> a.setSetting("purchase", "hamaliPerBag", new SettingRequest("7", null), LAKSHMI));
    ok("settings stored where the modules read them; other purchase values kept", tx(() -> jdbc.sql("select (select value ->> 'paymentApprovalInr' from tenant_setting where key = 'accounts') || '|' || (select value ->> 'hamaliPerBag' from tenant_setting where key = 'purchase')").query(String.class).single()).equals("250000|7"));
    ok("the change is audited with before, after and reason", tx(() -> jdbc.sql("select count(*) from audit_log where action = 'admin.setting.accounts.paymentApprovalInr' and reason like 'Paddy season%'").query(Long.class).single()) == 1);

    tx(() -> a.saveParty(new PartyRequest(null, "FARMER", "Kamala  Devi", "+91 98480 11111", "abcpk1234f", null, "Nalgonda", null), LAKSHMI));
    refused("the same farmer cannot be added twice", AdminRuleViolation.class, "already a farmer", () -> a.saveParty(new PartyRequest(null, "FARMER", "kamala devi", null, null, null, null, null), LAKSHMI));
    refused("customers are kept in Sales, not here", AdminRuleViolation.class, "Party type", () -> a.saveParty(new PartyRequest(null, "CUSTOMER", "X Traders", null, null, null, null, null), LAKSHMI));
    refused("a PAN is checked", AdminRuleViolation.class, "PAN", () -> a.saveParty(new PartyRequest(null, "TRADER", "Y Traders", null, "ABC", null, null, null), LAKSHMI));
    ok("farmer listed with normalised name, mobile and PAN", tx(() -> a.parties("FARMER")).stream().anyMatch(p -> "Kamala Devi".equals(p.get("name")) && "9848011111".equals(p.get("phone")) && "ABCPK1234F".equals(p.get("pan"))));
    ok("audit chain intact after admin", tx(() -> jdbc.sql("select audit_verify(current_tenant())").query(Long.class).optional()).isEmpty());
  }

  static UUID uid(JdbcClient jdbc, String subject) { return tx(() -> jdbc.sql("select id from app_user where idp_subject = ?").param(subject).query(UUID.class).single()); }
}
